package com.indar.geocam

import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.*
import android.location.*
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color as C
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.roundToInt

private fun makeCapture(highRes: Boolean): ImageCapture {
    val b = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
    if (highRes) {
        b.setResolutionSelector(
            ResolutionSelector.Builder()
                .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                .setAllowedResolutionMode(ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE)
                .build()
        )
    }
    return b.build()
}

@Composable
fun CameraScreen(onGallery: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var loc by remember { mutableStateOf<Location?>(null) }
    var heading by remember { mutableFloatStateOf(0f) }
    var addrInfo by remember { mutableStateOf<Pair<List<String>, Location>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var dl by remember { mutableStateOf("") }
    val camExec = remember { Executors.newSingleThreadExecutor() }
    val work = remember { Executors.newSingleThreadExecutor() }
    val main = remember { Handler(Looper.getMainLooper()) }
    var capture by remember { mutableStateOf(makeCapture(true)) }
    val pv = remember { PreviewView(ctx) }

    LaunchedEffect(Unit) {
        val p = ProcessCameraProvider.getInstance(ctx).get()
        p.unbindAll()
        try {
            val prev = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
            p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, prev, capture)
        } catch (e: Exception) {
            p.unbindAll()
            val c2 = makeCapture(false)
            val prev = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
            p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, prev, c2)
            capture = c2
        }
    }

    DisposableEffect(Unit) {
        val lm = ctx.getSystemService(LocationManager::class.java)
        var lastGeo = 0L
        val ll = LocationListener { l ->
            loc = l
            if (System.currentTimeMillis() - lastGeo > 60000) {
                lastGeo = System.currentTimeMillis()
                thread {
                    val a = lookupAddress(ctx, l.latitude, l.longitude)
                    if (a != null) addrInfo = a to l else lastGeo = System.currentTimeMillis() - 45000
                }
            }
        }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, ll, Looper.getMainLooper())
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { loc = it }
        } catch (_: SecurityException) { }

        val sm = ctx.getSystemService(SensorManager::class.java)
        val sl = object : SensorEventListener {
            val r = FloatArray(9); val r2 = FloatArray(9); val o = FloatArray(3)
            override fun onSensorChanged(e: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(r, e.values)
                SensorManager.remapCoordinateSystem(r, SensorManager.AXIS_X, SensorManager.AXIS_Z, r2)
                SensorManager.getOrientation(r2, o)
                val d = (Math.toDegrees(o[0].toDouble()).toFloat() + 360f) % 360f
                val delta = ((d - heading + 540f) % 360f) - 180f
                heading = (heading + delta * 0.25f + 360f) % 360f
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        sm.registerListener(sl, sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR), SensorManager.SENSOR_DELAY_UI)
        onDispose { lm.removeUpdates(ll); sm.unregisterListener(sl) }
    }

    val mapBmp by produceState<Bitmap?>(
        null,
        loc?.let { (it.latitude * 20000).roundToInt() },
        loc?.let { (it.longitude * 20000).roundToInt() }
    ) {
        val l = loc
        if (l != null) value = withContext(Dispatchers.IO) {
            TileMap.render(ctx, l.latitude, l.longitude, l.latitude, l.longitude, 400, true)
        }
    }

    fun shoot() {
        if (busy) return
        busy = true
        val l = loc
        val h = heading
        val t = System.currentTimeMillis()
        val ad = addrInfo?.takeIf { l != null && l.distanceTo(it.second) < 1000f }?.first ?: emptyList()
        val idx = Store.nextIndex(ctx)
        capture.takePicture(camExec, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(img: ImageProxy) {
                val rot = img.imageInfo.rotationDegrees
                val bytes = try {
                    val b = img.planes[0].buffer
                    ByteArray(b.remaining()).also { b.get(it) }
                } finally { img.close() }
                main.post { busy = false }
                work.execute {
                    val ok = savePhoto(ctx, bytes, rot, l, h, ad, t, idx)
                    main.post { Toast.makeText(ctx, if (ok) "Tersimpan" else "Gagal menyimpan foto", Toast.LENGTH_SHORT).show() }
                }
            }
            override fun onError(e: ImageCaptureException) {
                main.post { busy = false; Toast.makeText(ctx, "Gagal mengambil foto", Toast.LENGTH_SHORT).show() }
            }
        })
    }

    fun downloadMap() {
        val l = loc
        if (l == null) { Toast.makeText(ctx, "Tunggu GPS terkunci dulu", Toast.LENGTH_SHORT).show(); return }
        if (dl.isNotEmpty()) return
        dl = "Mengunduh peta 0%"
        thread {
            val ok = try {
                TileMap.prefetch(ctx, l.latitude, l.longitude) { d, t -> dl = "Mengunduh peta ${d * 100 / t}%" }
            } catch (e: Throwable) { 0 }
            main.post {
                dl = ""
                Toast.makeText(ctx, if (ok > 0) "Peta tersimpan ($ok petak)" else "Gagal. Periksa internet.", Toast.LENGTH_LONG).show()
            }
        }
    }

    val hd = heading.roundToInt() % 360
    val dial = remember(hd) {
        Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888).also { drawCompass(Canvas(it), 120f, 120f, 112f, hd.toFloat()) }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView({ pv }, Modifier.fillMaxSize())

        Column(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp)
            .background(C(0x66000000)).padding(6.dp)) {
            Text("$hd° ${dirOf(heading)}", color = C.White)
            val l = loc
            if (l == null) Text("Mencari GPS…", color = C.White)
            else {
                Text("%.6f, %.6f".format(Locale.US, l.latitude, l.longitude), color = C.White)
                Text("Alt %.0f m  •  %.1f km/h".format(Locale.US, l.altitude, l.speed * 3.6f), color = C.White)
            }
        }

        Image(dial.asImageBitmap(), null, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp).size(84.dp))

        if (dl.isNotEmpty()) Text(dl, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 70.dp)
            .background(C(0xCC000000)).padding(8.dp), color = C.White)

        mapBmp?.let {
            Image(it.asImageBitmap(), null, Modifier.align(Alignment.BottomStart).padding(bottom = 110.dp)
                .size(130.dp).alpha(0.85f))
        }

        Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp).fillMaxWidth(),
            Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Button(onClick = onGallery) { Text("Galeri") }
            Box(Modifier.size(76.dp).border(4.dp, C.White, CircleShape).padding(8.dp)
                .background(if (busy) C.Gray else C.White, CircleShape).clickable { shoot() })
            OutlinedButton(onClick = { downloadMap() }) { Text("Unduh peta") }
        }
    }
}
