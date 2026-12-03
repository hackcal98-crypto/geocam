package com.indar.geocam

import android.content.ContentValues
import android.content.Context
import android.os.Environment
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
