package com.indar.geocam

import android.content.Context
import android.graphics.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.*

/** Peta offline buatan sendiri: ubin disimpan di HP, tanpa pustaka peta. */
object TileMap {
    private const val Z = 17
    private const val T = 512      // ukuran ubin @2x
    private const val WIN = 640    // lebar jendela peta (px nominal)
    private val subs = arrayOf("a", "b", "c", "d")

    private fun dir(ctx: Context) = File(ctx.getExternalFilesDir(null), "tiles17")
    private fun file(ctx: Context, x: Int, y: Int) = File(dir(ctx), "$x/$y.png")

    private fun px(lat: Double, lon: Double): DoubleArray {
        val n = (1 shl Z).toDouble()
        val r = Math.toRadians(lat)
        return doubleArrayOf((lon + 180.0) / 360.0 * n, (1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0 * n)
    }

    fun fetch(ctx: Context, x: Int, y: Int, bulk: Boolean): Boolean {
        val f = file(ctx, x, y)
        if (f.exists() && f.length() > 0) return true
        val urls = mutableListOf("https://${subs[(x + y) % 4]}.basemaps.cartocdn.com/rastertiles/voyager/$Z/$x/$y@2x.png")
        if (!bulk) urls += "https://tile.openstreetmap.org/$Z/$x/$y.png"
        for (u in urls) {
            try {
                val c = URL(u).openConnection() as HttpURLConnection
                c.connectTimeout = 4000
                c.readTimeout = 4000
                c.setRequestProperty("User-Agent", "GeoCam/1.0 (Android field photo app)")
                if (c.responseCode == 200) {
                    f.parentFile?.mkdirs()
                    val tmp = File(f.path + ".tmp")
                    c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                    if (tmp.length() > 0 && tmp.renameTo(f)) return true
                }
                c.disconnect()
            } catch (_: Exception) { }
        }
        return false
    }

    /** Unduh ubin radius ~3 km dari titik. Mengembalikan jumlah ubin yang berhasil. */
    fun prefetch(ctx: Context, lat: Double, lon: Double, onProgress: (Int, Int) -> Unit): Int {
        val c = px(lat, lon)
        val cx = c[0].toInt()
        val cy = c[1].toInt()
        val r = 10
        val offs = (-r..r).flatMap { dy -> (-r..r).map { dx -> dx to dy } }.sortedBy { it.first * it.first + it.second * it.second }
        var ok = 0
        var done = 0
        for ((dx, dy) in offs) {
            if (fetch(ctx, cx + dx, cy + dy, true)) ok++
            done++
            if (done % 5 == 0) onProgress(done, offs.size)
            if (done >= 8 && ok == 0) break   // tidak ada internet
        }
        return ok
    }

    fun render(ctx: Context, clat: Double, clon: Double, plat: Double, plon: Double, size: Int, download: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFFE8EAED.toInt())
        val ts = T * size / WIN.toDouble()
        val ctr = px(clat, clon)
        val left = ctr[0] * ts - size / 2.0
        val top = ctr[1] * ts - size / 2.0
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        for (ty in floor(top / ts).toInt()..floor((top + size) / ts).toInt()) {
            for (tx in floor(left / ts).toInt()..floor((left + size) / ts).toInt()) {
                val f = file(ctx, tx, ty)
                if (!f.exists() && download) fetch(ctx, tx, ty, false)
                if (f.exists()) {
                    val b = BitmapFactory.decodeFile(f.path)
                    if (b == null) { f.delete(); continue }
                    val dx = (tx * ts - left).toFloat()
                    val dy = (ty * ts - top).toFloat()
                    c.drawBitmap(b, null, RectF(dx, dy, dx + ts.toFloat(), dy + ts.toFloat()), p)
                    b.recycle()
                }
            }
        }
        val pp = px(plat, plon)
        drawPin(c, (pp[0] * ts - left).toFloat(), (pp[1] * ts - top).toFloat(), size * 0.09f)
        val ap = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size * 0.035f; color = 0xFF333333.toInt(); textAlign = Paint.Align.RIGHT }
        val txt = "© OpenStreetMap © CARTO"
        val bw = ap.measureText(txt) + size * 0.03f
        c.drawRect(size - bw, size - size * 0.055f, size.toFloat(), size.toFloat(), Paint().apply { color = 0xB3FFFFFF.toInt() })
        c.drawText(txt, size - size * 0.012f, size - size * 0.016f, ap)
        return bmp
    }

    private fun drawPin(c: Canvas, x: Float, y: Float, s: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = s * 0.5f
        val hy = y - s * 1.5f
        p.color = 0xFFEA4335.toInt()
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x - r * 0.85f, hy + r * 0.55f)
            lineTo(x + r * 0.85f, hy + r * 0.55f)
            close()
        }
        c.drawPath(path, p)
        c.drawCircle(x, hy, r, p)
        p.color = 0xFF7A1A12.toInt()
        c.drawCircle(x, hy, r * 0.38f, p)
    }
}
