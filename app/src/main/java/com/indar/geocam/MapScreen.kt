package com.indar.geocam

import android.location.Location
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color as C
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.concurrent.thread
import kotlin.math.*

private typealias Area = List<Triple<Int, IntRange, IntRange>>

private fun len(r: IntRange) = (r.last - r.first + 1).coerceAtLeast(0)
private fun Area.tiles(): Int { var s = 0; for (a in this) s += len(a.second) * len(a.third); return s }

@Composable
fun MapScreen(loc: Location?, layerId: String, onLayer: (String) -> Unit, onSync: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val L = TileMap.layer(layerId)
    var zoom by remember { mutableFloatStateOf(17f) }
    var cwx by remember { mutableDoubleStateOf(loc?.let { TileMap.wx(it.longitude) } ?: 0.5) }
    var cwy by remember { mutableDoubleStateOf(loc?.let { TileMap.wy(it.latitude) } ?: 0.5) }
    var vs by remember { mutableStateOf(IntSize(1080, 1920)) }
    var tick by remember { mutableIntStateOf(0) }
    var dlText by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Area?>(null) }
    val main = remember { Handler(Looper.getMainLooper()) }

    fun area(): Area {
        val w = 512.0 * 2.0.pow(zoom.toDouble())
        val x0 = cwx - vs.width / 2.0 / w
        val x1 = cwx + vs.width / 2.0 / w
        val y0 = cwy - vs.height / 2.0 / w
        val y1 = cwy + vs.height / 2.0 / w
        val zi = floor(zoom).toInt()
        return (zi..max(zi, 17)).map { min(it + L.off, L.maxZt) }.distinct().map { zt ->
            val n = 1 shl zt
            Triple(zt,
                max(0, floor(x0 * n).toInt())..min(n - 1, floor(x1 * n).toInt()),
                max(0, floor(y0 * n).toInt())..min(n - 1, floor(y1 * n).toInt()))
        }
    }

    fun askDownload() {
        val a = area()
        if (a.tiles() > L.cap) {
            Toast.makeText(ctx, "Area terlalu luas (${a.tiles()} petak). Perbesar (zoom in) dulu, maksimal ${L.cap} petak.", Toast.LENGTH_LONG).show()
        } else pending = a
    }

    fun startDownload(a: Area) {
        dlText = "Mengunduh peta 0%"
        thread {
            val ok = try {
                TileMap.download(ctx, L, a) { d, t -> dlText = "Mengunduh peta ${d * 100 / t}%" }
            } catch (e: Throwable) { 0 }
            main.post {
                dlText = ""
                tick++
                Toast.makeText(ctx, if (ok > 0) "Selesai: $ok petak tersimpan" else "Gagal atau dibatalkan. Periksa internet.", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun toMe() {
        val l = loc
        if (l == null) { Toast.makeText(ctx, "GPS belum terkunci", Toast.LENGTH_SHORT).show(); return }
        cwx = TileMap.wx(l.longitude); cwy = TileMap.wy(l.latitude); zoom = 17f
    }

    Box(Modifier.fillMaxSize().background(C(0xFFE8EAED)).pointerInput(Unit) { }) {
        Canvas(Modifier.fillMaxSize().onSizeChanged { vs = it }.pointerInput(Unit) {
            detectTransformGestures { centroid, pan, gz, _ ->
                val oldW = 512.0 * 2.0.pow(zoom.toDouble())
                val px = cwx + (centroid.x - vs.width / 2.0) / oldW
                val py = cwy + (centroid.y - vs.height / 2.0) / oldW
                zoom = (zoom + (ln(gz.toDouble()) / ln(2.0)).toFloat()).coerceIn(3f, 19.9f)
                val nw = 512.0 * 2.0.pow(zoom.toDouble())
                cwx = (px - (centroid.x + pan.x - vs.width / 2.0) / nw).coerceIn(0.0, 1.0)
                cwy = (py - (centroid.y + pan.y - vs.height / 2.0) / nw).coerceIn(0.0, 1.0)
            }
        }) {
            if (tick < 0) return@Canvas
            val zt = min(floor(zoom).toInt() + L.off, L.maxZt)
            val w = 512.0 * 2.0.pow(zoom.toDouble())
            val ts = 512.0 * 2.0.pow((zoom - zt).toDouble())
            val left = cwx * w - vs.width / 2.0
            val top = cwy * w - vs.height / 2.0
            val n = 1 shl zt
            drawIntoCanvas { cv ->
                val c = cv.nativeCanvas
                val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                for (ty in max(0, floor(top / ts).toInt())..min(n - 1, floor((top + vs.height) / ts).toInt())) {
                    for (tx in max(0, floor(left / ts).toInt())..min(n - 1, floor((left + vs.width) / ts).toInt())) {
                        val b = TileMap.peek(L, zt, tx, ty)
                        if (b != null) {
                            val dx = (tx * ts - left).toFloat()
                            val dy = (ty * ts - top).toFloat()
                            c.drawBitmap(b, null, android.graphics.RectF(dx, dy, dx + ts.toFloat(), dy + ts.toFloat()), p)
                        } else TileMap.request(ctx, L, zt, tx, ty) { tick++ }
                    }
                }
            }
            loc?.let { l ->
                val sx = ((TileMap.wx(l.longitude) - cwx) * w + vs.width / 2.0).toFloat()
                val sy = ((TileMap.wy(l.latitude) - cwy) * w + vs.height / 2.0).toFloat()
                if (l.hasAccuracy()) {
                    val mpp = 40075016.686 * cos(Math.toRadians(l.latitude)) / w
                    val r = (l.accuracy / mpp).toFloat()
                    if (r > 16f) drawCircle(C(0x332196F3), r, Offset(sx, sy))
                }
                drawCircle(C.White, 16f, Offset(sx, sy))
                drawCircle(C(0xFF1A73E8), 11f, Offset(sx, sy))
            }
        }

        Column(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = onClose) { Text("← Kembali") }
            val l = loc
            if (l != null && l.hasAccuracy()) {
                val col = if (l.accuracy <= 10f) C(0xFF66BB6A) else if (l.accuracy <= 30f) C(0xFFFFCA28) else C(0xFFEF5350)
                Text("Akurasi ±%.0f m".format(java.util.Locale.US, l.accuracy), Modifier.background(C(0xCC000000)).padding(6.dp), color = col)
            }
        }

        Column(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (ly in listOf(TileMap.STREET, TileMap.SAT)) {
                if (ly.id == L.id) Button(onClick = { }) { Text(ly.label) }
                else Button(onClick = { onLayer(ly.id) }, colors = ButtonDefaults.buttonColors(containerColor = C(0xCC000000))) { Text(ly.label) }
            }
        }

        Column(Modifier.align(Alignment.CenterEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { zoom = (zoom + 1f).coerceAtMost(19.9f) }) { Text("+") }
            Button(onClick = { zoom = (zoom - 1f).coerceAtLeast(3f) }) { Text("−") }
        }

        Column(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { toMe() }) { Text("Posisiku") }
            Button(onClick = onSync) { Text("Sinkron GPS") }
        }
        Button(onClick = { askDownload() }, Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(8.dp)) { Text("Unduh area ini") }

        val err = remember(tick) { TileMap.lastError }
        if (err.isNotEmpty()) Text(
            if (err.contains("UnknownHost") || err.contains("Unable to resolve")) "Tidak ada internet. Unduh area peta dulu di tempat yang ada sinyal."
            else "Peta gagal dimuat: $err",
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 190.dp)
                .background(C(0xDD000000)).padding(8.dp),
            color = C(0xFFFFCA28), fontSize = 12.sp
        )

        if (dlText.isNotEmpty()) Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 130.dp).background(C(0xDD000000)).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(dlText, color = C.White)
            TextButton(onClick = { TileMap.cancel.set(true) }) { Text("Batal") }
        }
    }

    pending?.let { a ->
        val n = a.tiles()
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Unduh area ini?") },
            text = { Text("Peta ${L.label}, $n petak, sekitar ${max(1, n * 25 / 1024)} MB. Yang sudah tersimpan dilewati.") },
            confirmButton = { TextButton(onClick = { pending = null; startDownload(a) }) { Text("Unduh") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Batal") } }
        )
    }
}
