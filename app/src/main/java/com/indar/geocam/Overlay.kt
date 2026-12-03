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

/** Alamat: Jalan, Kecamatan, Kabupaten, Provinsi. Butuh internet. */
fun lookupAddress(ctx: Context, lat: Double, lon: Double): List<String>? {
    try {
        if (Geocoder.isPresent()) {
            @Suppress("DEPRECATION")
            val a = Geocoder(ctx, Locale("id", "ID")).getFromLocation(lat, lon, 1)?.firstOrNull()
            if (a != null && (a.subAdminArea != null || a.adminArea != null)) {
                val road = a.thoroughfare?.takeIf { it.isNotBlank() && !it.contains("unnamed", true) } ?: "Jalan Tanpa Nama"
                return listOfNotNull(road, a.locality ?: a.subLocality, a.subAdminArea, a.adminArea)
            }
        }
    } catch (_: Exception) { }
    try {
        val u = URL("https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&addressdetails=1&accept-language=id&lat=$lat&lon=$lon")
        val c = u.openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 5000
        c.setRequestProperty("User-Agent", "GeoCam/1.0 (Android field photo app)")
        if (c.responseCode != 200) return null
        val ad = JSONObject(c.inputStream.bufferedReader().readText()).getJSONObject("address")
        fun g(vararg k: String): String? = k.firstNotNullOfOrNull { key -> ad.optString(key).takeIf { s -> s.isNotBlank() } }
        val road = g("road")?.let { if (it.startsWith("Jalan", true) || it.startsWith("Jl", true)) it else "Jalan $it" } ?: "Jalan Tanpa Nama"
        return listOfNotNull(road, g("municipality", "city_district", "suburb"), g("county", "city"), g("state"))
    } catch (_: Exception) { return null }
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
    val ts = w * 0.021f   // tinggi blok teks sekitar 70% tinggi peta
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = ts; textAlign = Paint.Align.RIGHT
        setShadowLayer(ts / 7, 1f, 1f, Color.BLACK)
    }
    val lines = mutableListOf(
        SimpleDateFormat("d MMM yyyy HH.mm.ss", Locale("id")).format(Date(t)),
        "${hd.roundToInt() % 360}° ${dirOf(hd)}"
    )
    if (l == null) lines += "GPS belum terkunci" else {
        if (ad.isNotEmpty()) lines += ad else lines += "%.6f, %.6f".format(Locale.US, l.latitude, l.longitude)
        lines += "Altitude:%.1fmsnm".format(Locale.US, l.altitude)
        lines += "Speed:%.1fkm/h".format(Locale.US, l.speed * 3.6f)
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
