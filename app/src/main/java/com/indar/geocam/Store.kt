package com.indar.geocam

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import androidx.exifinterface.media.ExifInterface
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Shot(val path: String, val time: Long, val name: String, val kase: String)

object Store {
    private fun file(c: Context) = File(c.filesDir, "shots.json")

    fun load(c: Context): List<Shot> = try {
        val a = JSONArray(file(c).readText())
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Shot(o.getString("p"), o.getLong("t"), o.optString("n"), o.optString("k"))
        }.filter { File(it.path).exists() }
    } catch (e: Exception) { emptyList() }

    fun save(c: Context, list: List<Shot>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("p", it.path).put("t", it.time).put("n", it.name).put("k", it.kase)) }
        file(c).writeText(a.toString())
    }

    private const val MAGIC = "GEOCAM1"

    /** Simpan nama dan kasus di dalam file foto (EXIF), supaya ikut terbawa saat foto dibackup. */
    fun writeMeta(path: String, name: String, kase: String) {
        try {
            val ex = ExifInterface(path)
            ex.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION,
                "$MAGIC|${URLEncoder.encode(name, "UTF-8")}|${URLEncoder.encode(kase, "UTF-8")}")
            ex.saveAttributes()
        } catch (_: Exception) { }
    }

    fun readMeta(path: String): Pair<String, String> = try {
        val p = (ExifInterface(path).getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION) ?: "").split("|")
        if (p.size >= 3 && p[0] == MAGIC) Pair(URLDecoder.decode(p[1], "UTF-8"), URLDecoder.decode(p[2], "UTF-8"))
        else Pair("", "")
    } catch (e: Exception) { Pair("", "") }

    /** Muat daftar foto dan tambahkan foto yang ada di folder Pictures tetapi belum tercatat (misalnya hasil backup). */
    fun sync(c: Context): List<Shot> {
        val cur = load(c).toMutableList()
        val dir = c.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: return cur
        val known = cur.map { it.path }.toHashSet()
        val fmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        var changed = false
        dir.walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in listOf("jpg", "jpeg") && it.path !in known }
            .forEach { f ->
                val m = Regex("GEO_(\\d{8}_\\d{6})").find(f.name)
                val t = m?.let { try { fmt.parse(it.groupValues[1])?.time } catch (_: Exception) { null } } ?: f.lastModified()
                val meta = readMeta(f.path)
                cur += Shot(f.path, t, meta.first, meta.second)
                changed = true
            }
        if (changed) save(c, cur)
        return cur
    }

    fun nextIndex(c: Context): Int {
        val sp = c.getSharedPreferences("geocam", 0)
        val n = sp.getInt("idx", 0) + 1
        sp.edit().putInt("idx", n).apply()
        return n
    }

    /** Salin foto ke galeri HP (Pictures/GeoCam). */
    fun saveToGallery(c: Context, path: String): Boolean = try {
        val src = File(path)
        val v = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, src.name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/GeoCam")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = c.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
        c.contentResolver.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
        v.clear()
        v.put(MediaStore.Images.Media.IS_PENDING, 0)
        c.contentResolver.update(uri, v, null, null)
        true
    } catch (e: Exception) { false }
}
