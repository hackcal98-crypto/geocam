package com.indar.geocam

import android.content.Context
import android.graphics.*
import android.util.LruCache
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.*

class Layer(
    val id: String, val label: String, val attr: String, val maxZt: Int, val off: Int, val cap: Int, val ext: String,
    val urls: (Int, Int, Int) -> List<String>,
    val fallback: ((Int, Int, Int) -> String)? = null
)

/** Peta offline buatan sendiri: ubin disimpan di HP. */
object TileMap {
    private const val WIN = 640
    private val subs = arrayOf("a", "b", "c", "d")

    val STREET = Layer("osm", "Default", "© OpenStreetMap contributors", 19, 1, 2000, "png",
        { z, x, y -> listOf("https://tile.openstreetmap.org/$z/$x/$y.png") },
        { z, x, y -> "https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/$z/$y/$x" })
    val SAT = Layer("sat", "Satelit", "Imagery © Esri, Maxar, Earthstar Geographics", 17, 0, 6000, "jpg",
        { z, x, y -> listOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/$z/$y/$x") })

    fun layer(id: String) = if (id == "sat") SAT else STREET

    /** Hapus cache lama yang berisi ubin rusak ("API KEY REQUIRED"). */
    fun cleanOld(ctx: Context) {
        File(ctx.getExternalFilesDir(null), "tiles/voy").deleteRecursively()
        File(ctx.getExternalFilesDir(null), "tiles/str").deleteRecursively()
        File(ctx.getExternalFilesDir(null), "tiles17").deleteRecursively()
    }

    fun wx(lon: Double) = (lon + 180.0) / 360.0
    fun wy(lat: Double): Double {
        val r = Math.toRadians(lat)
        return (1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0
    }

    private fun target(ctx: Context, L: Layer, z: Int, x: Int, y: Int) =
        File(ctx.getExternalFilesDir(null), "tiles/${L.id}/$z/$x/$y.${L.ext}")

    private fun file(ctx: Context, L: Layer, z: Int, x: Int, y: Int) = target(ctx, L, z, x, y)

    @Volatile var lastError: String = ""

    fun fetch(ctx: Context, L: Layer, z: Int, x: Int, y: Int, bulk: Boolean): Boolean {
        val have = file(ctx, L, z, x, y)
        if (have.exists() && have.length() > 0) return true
        val f = target(ctx, L, z, x, y)
        val urls = L.urls(z, x, y).toMutableList()
        L.fallback?.let { urls += it(z, x, y) }
        val errs = mutableListOf<String>()
        for (u in urls) {
            val host = URL(u).host
            try {
                val c = URL(u).openConnection() as HttpURLConnection
                c.connectTimeout = 5000
                c.readTimeout = 5000
                c.setRequestProperty("User-Agent", "GeoCam/1.0 (Android field photo app)")
                val code = c.responseCode
                if (code == 200) {
                    f.parentFile?.mkdirs()
                    val tmp = File(f.path + ".tmp")
                    c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(tmp.path, o)
                    if (o.outWidth > 0 && tmp.renameTo(f)) { lastError = ""; return true }
                    tmp.delete()
                    errs += "$host: gambar tidak valid"
                } else errs += "$host: HTTP $code"
                c.disconnect()
            } catch (e: Exception) { errs += "$host: ${e.javaClass.simpleName}" }
        }
        lastError = errs.joinToString("; ")
        return false
    }

    // ---- cache memori + pemuatan latar belakang (untuk peta layar penuh)
    private val mem = LruCache<String, Bitmap>(48)
    private val pool = Executors.newFixedThreadPool(4)
    private val busy = ConcurrentHashMap.newKeySet<String>()
    private val failed = ConcurrentHashMap<String, Long>()
    private fun key(L: Layer, z: Int, x: Int, y: Int) = "${L.id}/$z/$x/$y"

    fun peek(L: Layer, z: Int, x: Int, y: Int): Bitmap? = mem.get(key(L, z, x, y))

    fun loadSync(ctx: Context, L: Layer, z: Int, x: Int, y: Int, download: Boolean): Bitmap? {
        val k = key(L, z, x, y)
        mem.get(k)?.let { return it }
        if (!file(ctx, L, z, x, y).exists() && download) fetch(ctx, L, z, x, y, false)
        val f = file(ctx, L, z, x, y)
        if (!f.exists()) return null
        val b = BitmapFactory.decodeFile(f.path)
        if (b == null) { f.delete(); return null }
        mem.put(k, b)
        return b
    }

    fun request(ctx: Context, L: Layer, z: Int, x: Int, y: Int, done: () -> Unit) {
        val k = key(L, z, x, y)
        val ft = failed[k]
        if (ft != null && System.currentTimeMillis() - ft < 20000) return
        if (!busy.add(k)) return
        pool.execute {
            try {
                if (loadSync(ctx, L, z, x, y, true) == null) failed[k] = System.currentTimeMillis()
            } catch (_: Throwable) {
                failed[k] = System.currentTimeMillis()
            } finally { busy.remove(k) }
            done()
        }
    }

    // ---- unduh area
    val cancel = AtomicBoolean(false)

    fun download(ctx: Context, L: Layer, ranges: List<Triple<Int, IntRange, IntRange>>, onProgress: (Int, Int) -> Unit): Int {
        cancel.set(false)
        val jobs = ranges.flatMap { (z, xr, yr) -> yr.flatMap { y -> xr.map { x -> Triple(z, x, y) } } }
        val total = jobs.size
        val done = AtomicInteger(0)
        val ok = AtomicInteger(0)
        val ex = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(total)
        for (j in jobs) ex.execute {
            try {
                if (!cancel.get() && fetch(ctx, L, j.first, j.second, j.third, true)) ok.incrementAndGet()
            } catch (_: Throwable) {
            } finally {
                val d = done.incrementAndGet()
                if (d % 10 == 0) onProgress(d, total)
                if (d >= 16 && ok.get() == 0) cancel.set(true)   // tidak ada internet
                latch.countDown()
            }
        }
        latch.await()
        ex.shutdown()
        return ok.get()
    }

    // ---- peta mini untuk layar kamera dan foto
    fun render(ctx: Context, L: Layer, clat: Double, clon: Double, plat: Double, plon: Double, size: Int, download: Boolean): Bitmap {
        val zt = min(17 + L.off, L.maxZt)
        val n = (1 shl zt).toDouble()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFFE8EAED.toInt())
        val ts = 512.0 * size / WIN * 2.0.pow((17 - zt).toDouble())
        val left = wx(clon) * n * ts - size / 2.0
        val top = wy(clat) * n * ts - size / 2.0
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        for (ty in floor(top / ts).toInt()..floor((top + size) / ts).toInt()) {
            for (tx in floor(left / ts).toInt()..floor((left + size) / ts).toInt()) {
                val b = loadSync(ctx, L, zt, tx, ty, download) ?: continue
                val dx = (tx * ts - left).toFloat()
                val dy = (ty * ts - top).toFloat()
                c.drawBitmap(b, null, RectF(dx, dy, dx + ts.toFloat(), dy + ts.toFloat()), p)
            }
        }
        drawPin(c, (wx(plon) * n * ts - left).toFloat(), (wy(plat) * n * ts - top).toFloat(), size * 0.09f)
        val ap = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size * 0.035f; color = 0xFF333333.toInt(); textAlign = Paint.Align.RIGHT }
        while (ap.measureText(L.attr) > size * 0.95f) ap.textSize *= 0.95f
        val bw = ap.measureText(L.attr) + size * 0.03f
        c.drawRect(size - bw, size - ap.textSize * 1.6f, size.toFloat(), size.toFloat(), Paint().apply { color = 0xB3FFFFFF.toInt() })
        c.drawText(L.attr, size - size * 0.012f, size - ap.textSize * 0.4f, ap)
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
