package com.indar.geocam

import android.content.Context
import android.graphics.*
import android.location.Geocoder
import android.location.Location
import androidx.exifinterface.media.ExifInterface
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

private val DIRS = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
fun dirOf(h: Float) = DIRS[((h + 22.5f) / 45f).toInt() % 8]

private fun norm(s: String): String = when {
    s.startsWith("Kec. ") -> "Kecamatan " + s.removePrefix("Kec. ")
    s.startsWith("Kab. ") -> "Kabupaten " + s.removePrefix("Kab. ")
    else -> s
}

private fun httpGet(u: String): String {
    val c = URL(u).openConnection() as HttpURLConnection
    c.connectTimeout = 6000
    c.readTimeout = 6000
    c.setRequestProperty("User-Agent", "GeoCam/1.0 (Android field photo app)")
    c.setRequestProperty("Accept-Language", "id")
    if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
    return c.inputStream.bufferedReader().use { it.readText() }
}

/** Alamat lengkap: Jalan, Desa/Kelurahan, Kecamatan, Kabupaten, Provinsi. Butuh internet. Hasil: (daftar baris atau null, pesan error). */
fun lookupAddress(ctx: Context, lat: Double, lon: Double): Pair<List<String>?, String> {
    val errs = mutableListOf<String>()
    var road: String? = null
    var desa: String? = null
    var kec: String? = null
    var kab: String? = null
    var prov: String? = null

    // 1. Geocoder bawaan HP
    try {
        if (Geocoder.isPresent()) {
            @Suppress("DEPRECATION")
            val a = Geocoder(ctx, Locale("id", "ID")).getFromLocation(lat, lon, 1)?.firstOrNull()
            if (a != null) {
                val parts = (a.getAddressLine(0) ?: "").split(", ").map { norm(it.trim()) }
                road = a.thoroughfare?.takeIf { it.isNotBlank() && !it.contains("unnamed", true) }
                desa = a.subLocality
                kec = parts.firstOrNull { it.startsWith("Kecamatan", true) }
                kab = a.subAdminArea ?: parts.firstOrNull { it.startsWith("Kabupaten") || it.startsWith("Kota ") }
                prov = a.adminArea
            } else errs += "Geocoder kosong"
        } else errs += "Geocoder tidak tersedia"
    } catch (e: Exception) { errs += "Geocoder: ${e.javaClass.simpleName}" }

    // 2. OpenStreetMap Nominatim (mengisi yang masih kosong)
    if (road == null || kec == null || kab == null || prov == null) {
        try {
            val j = JSONObject(httpGet("https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&addressdetails=1&accept-language=id&lat=$lat&lon=$lon"))
            val ad = j.getJSONObject("address")
            val vals = ad.keys().asSequence().map { ad.optString(it) }.filter { it.isNotBlank() }.toList()
            fun g(vararg k: String): String? = k.firstNotNullOfOrNull { key -> ad.optString(key).takeIf { s -> s.isNotBlank() } }
            road = road ?: g("road")?.let { if (it.startsWith("Jalan", true) || it.startsWith("Jl", true)) it else "Jalan $it" }
            desa = desa ?: g("village", "suburb", "neighbourhood", "hamlet")
            kec = kec ?: vals.firstOrNull { it.startsWith("Kecamatan", true) } ?: g("municipality", "city_district")
            kab = kab ?: vals.firstOrNull { it.startsWith("Kabupaten", true) || it.startsWith("Kota ", true) } ?: g("county", "city")
            prov = prov ?: g("state")
        } catch (e: Exception) { errs += "OSM: ${e.message ?: e.javaClass.simpleName}" }
    }

    // 3. BigDataCloud (cadangan untuk kabupaten dan provinsi)
    if (kab == null || prov == null) {
        try {
            val j = JSONObject(httpGet("https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=$lat&longitude=$lon&localityLanguage=id"))
            val adm = j.optJSONObject("localityInfo")?.optJSONArray("administrative")
            if (adm != null) {
                for (i in 0 until adm.length()) {
                    val n = adm.getJSONObject(i).optString("name")
                    if (kec == null && n.startsWith("Kecamatan", true)) kec = n
                    if (kab == null && (n.startsWith("Kabupaten", true) || n.startsWith("Kota ", true))) kab = n
                }
            }
            prov = prov ?: j.optString("principalSubdivision").takeIf { it.isNotBlank() }
            desa = desa ?: j.optString("locality").takeIf { it.isNotBlank() }
        } catch (e: Exception) { errs += "BDC: ${e.message ?: e.javaClass.simpleName}" }
    }

    val lines = listOfNotNull(road ?: "Jalan Tanpa Nama", desa, kec, kab, prov)
    return if (kab != null || prov != null) Pair(lines, "") else Pair(null, errs.joinToString("; "))
}

/** Kompas fisik: cincin berputar mengikuti arah, jarum biru tetap menghadap atas. */
fun drawCompass(c: Canvas, cx: Float, cy: Float, r: Float, hd: Float) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.style = Paint.Style.FILL
    p.color = 0x55FFFFFF
    c.drawCircle(cx, cy, r, p)
    p.style = Paint.Style.STROKE
    p.strokeWidth = r * 0.16f
    p.color = 0xFF555555.toInt()
    c.drawCircle(cx, cy, r * 0.92f, p)
    val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = r * 0.24f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = r * 0.035f }
    val letters = arrayOf("N", "E", "S", "W")
    c.save()
    c.rotate(-hd, cx, cy)
    for (i in 0 until 8) {
        c.save()
        c.rotate(i * 45f, cx, cy)
        if (i % 2 == 0) c.drawText(letters[i / 2], cx, cy - r * 0.92f + tp.textSize * 0.35f, tp)
        else c.drawLine(cx, cy - r * 0.99f, cx, cy - r * 0.85f, lp)
        c.restore()
    }
    c.restore()
    val needle = Path().apply {
        moveTo(cx, cy - r * 0.72f)
        lineTo(cx - r * 0.12f, cy + r * 0.55f)
        lineTo(cx + r * 0.12f, cy + r * 0.55f)
        close()
    }
    p.style = Paint.Style.FILL
    p.color = 0xFF1AA7EC.toInt()
    c.drawPath(needle, p)
}

/** Gambar semua keterangan pada kanvas tegak (lebar w, tinggi h). */
fun stamp(ctx: Context, c: Canvas, w: Int, h: Int, l: Location?, hd: Float, ad: List<String>, t: Long, idx: Int, layer: String) {
    val ts = w * 0.019f
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = ts; textAlign = Paint.Align.RIGHT
        setShadowLayer(ts / 7, 1f, 1f, Color.BLACK)
    }
    val lines = mutableListOf(
        SimpleDateFormat("d MMM yyyy HH.mm.ss", Locale("id")).format(Date(t)),
        "${hd.roundToInt() % 360}° ${dirOf(hd)}"
    )
    if (l == null) lines += "GPS belum terkunci" else {
        lines += ad
        lines += "%.6f, %.6f".format(Locale.US, l.latitude, l.longitude)
        lines += "Altitude:%.1fmsnm".format(Locale.US, l.altitude)
        lines += "Speed:%.1fkm/h".format(Locale.US, l.speed * 3.6f)
        if (l.hasAccuracy()) lines += "Akurasi:±%.0fm".format(Locale.US, l.accuracy)
    }
    lines += "Index number: $idx"
    var y = h - ts * 0.35f
    for (s in lines.reversed()) { c.drawText(s, w - ts * 0.4f, y, p); y -= ts * 1.12f }
    drawCompass(c, w * 0.1f, w * 0.1f, w * 0.095f, hd)
    if (l != null) {
        val s = (w * 0.3f).toInt()
        val m = TileMap.render(ctx, TileMap.layer(layer), l.latitude, l.longitude, l.latitude, l.longitude, s, true)
        c.drawBitmap(m, 0f, (h - s).toFloat(), Paint().apply { alpha = 215 })
        m.recycle()
    }
}

/** Dekode JPEG asli (resolusi penuh), gambar keterangan, simpan. Orientasi lewat EXIF. */
fun savePhoto(ctx: Context, bytes: ByteArray, rot: Int, l: Location?, hd: Float, ad: List<String>, t: Long, idx: Int, layer: String): Boolean {
    try {
        var bmp: Bitmap? = null
        for (ss in intArrayOf(1, 2, 4)) {
            try {
                bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inMutable = true; inSampleSize = ss })
                break
            } catch (_: OutOfMemoryError) { }
        }
        val b = bmp ?: return false
        val sw = b.width.toFloat()
        val sh = b.height.toFloat()
        val swap = rot == 90 || rot == 270
        val uw = if (swap) sh else sw
        val uh = if (swap) sw else sh
        val c = Canvas(b)
        c.save()
        when (rot) {
            90 -> { c.translate(0f, uw); c.rotate(-90f) }
            180 -> { c.translate(sw, sh); c.rotate(180f) }
            270 -> { c.translate(uh, 0f); c.rotate(90f) }
        }
        stamp(ctx, c, uw.toInt(), uh.toInt(), l, hd, ad, t, idx, layer)
        c.restore()
        val dir = ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES)
        val f = File(dir, "GEO_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(t)) + "_$idx.jpg")
        f.outputStream().buffered().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        b.recycle()
        val tag = when (rot) {
            90 -> ExifInterface.ORIENTATION_ROTATE_90
            180 -> ExifInterface.ORIENTATION_ROTATE_180
            270 -> ExifInterface.ORIENTATION_ROTATE_270
            else -> ExifInterface.ORIENTATION_NORMAL
        }
        val ex = ExifInterface(f.path)
        ex.setAttribute(ExifInterface.TAG_ORIENTATION, tag.toString())
        if (l != null) ex.setGpsInfo(l)
        ex.saveAttributes()
        Store.save(ctx, Store.load(ctx) + Shot(f.path, t, "", ""))
        return true
    } catch (e: Throwable) { return false }
}
