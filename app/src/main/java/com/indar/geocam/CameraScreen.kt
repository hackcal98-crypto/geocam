package com.indar.geocam

import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.Color as C
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val prefs = remember { ctx.getSharedPreferences("geocam", 0) }
    var loc by remember { mutableStateOf<Location?>(null) }
    var heading by remember { mutableFloatStateOf(0f) }
    var addrInfo by remember { mutableStateOf<Pair<List<String>, Location>?>(null) }
    var addrStatus by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var front by remember { mutableStateOf(false) }
    var flash by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var showMap by remember { mutableStateOf(false) }
    var layerId by remember { mutableStateOf(prefs.getString("layer", "voy") ?: "voy") }
    var lastGeo by remember { mutableLongStateOf(0L) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var camRef by remember { mutableStateOf<Camera?>(null) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var focusPt by remember { mutableStateOf<Offset?>(null) }
    val camExec = remember { Executors.newSingleThreadExecutor() }
    val work = remember { Executors.newSingleThreadExecutor() }
    val main = remember { Handler(Looper.getMainLooper()) }
    val pv = remember { PreviewView(ctx) }
    val lm = remember { ctx.getSystemService(LocationManager::class.java) }

    val ll = remember {
        LocationListener { l ->
            loc = l
            if (System.currentTimeMillis() - lastGeo > 60000) {
                lastGeo = System.currentTimeMillis()
                thread {
                    val (a, err) = lookupAddress(ctx, l.latitude, l.longitude)
                    if (a != null) { addrInfo = a to l; addrStatus = "" }
                    else { addrStatus = err; lastGeo = System.currentTimeMillis() - 45000 }
                }
            }
        }
    }

    fun startGps() {
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, ll, Looper.getMainLooper()) }
        catch (_: SecurityException) { }
    }

    fun syncGps() {
        try {
            lm.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_xtra_injection", null)
            lm.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", null)
        } catch (_: Exception) { }
        lm.removeUpdates(ll)
        startGps()
        lastGeo = 0L
        Toast.makeText(ctx, "Menyinkronkan GPS. Tunggu 10 sampai 30 detik di tempat terbuka.", Toast.LENGTH_LONG).show()
    }

    fun setLayer(id: String) {
        layerId = id
        prefs.edit().putString("layer", id).apply()
    }

    fun setZoom(r: Float) {
        val c = camRef ?: return
        val zs = c.cameraInfo.zoomState.value
        val mn = zs?.minZoomRatio ?: 1f
        val mx = zs?.maxZoomRatio ?: 1f
        zoomRatio = r.coerceIn(mn, mx)
        c.cameraControl.setZoomRatio(zoomRatio)
    }

    fun focusAt(o: Offset) {
        val c = camRef ?: return
        val pt = pv.meteringPointFactory.createPoint(o.x, o.y)
        c.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(pt).build())
        focusPt = o
        main.postDelayed({ focusPt = null }, 1200)
    }

    LaunchedEffect(front) {
        val p = ProcessCameraProvider.getInstance(ctx).get()
        val sel = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        fun prev() = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
        p.unbindAll()
        var cap = makeCapture(true)
        val cam = try {
            p.bindToLifecycle(owner, sel, prev(), cap)
        } catch (e: Exception) {
            p.unbindAll()
            cap = makeCapture(false)
            p.bindToLifecycle(owner, sel, prev(), cap)
        }
        capture = cap
        hasFlash = cam.cameraInfo.hasFlashUnit()
        camRef = cam
        zoomRatio = 1f
        if (!hasFlash) flash = false
    }

    DisposableEffect(Unit) {
        startGps()
        try { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { loc = it } } catch (_: SecurityException) { }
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
        loc?.let { (it.longitude * 20000).roundToInt() },
        layerId
    ) {
        val l = loc
        if (l != null) value = withContext(Dispatchers.IO) {
            TileMap.render(ctx, TileMap.layer(layerId), l.latitude, l.longitude, l.latitude, l.longitude, 400, true)
        }
    }

    val hdView = if (front) (heading + 180f) % 360f else heading

    fun shoot() {
        val cap = capture ?: return
        if (busy) return
        busy = true
        cap.flashMode = if (flash && hasFlash && !front) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
        val l = loc
        val h = hdView
        val t = System.currentTimeMillis()
        val ly = layerId
        val ad = addrInfo?.takeIf { l != null && l.distanceTo(it.second) < 1000f }?.first ?: emptyList()
        val idx = Store.nextIndex(ctx)
        cap.takePicture(camExec, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(img: ImageProxy) {
                val rot = img.imageInfo.rotationDegrees
                val bytes = try {
                    val b = img.planes[0].buffer
                    ByteArray(b.remaining()).also { b.get(it) }
                } finally { img.close() }
                main.post { busy = false }
                work.execute {
                    val ok = savePhoto(ctx, bytes, rot, l, h, ad, t, idx, ly)
                    main.post { Toast.makeText(ctx, if (ok) "Tersimpan" else "Gagal menyimpan foto", Toast.LENGTH_SHORT).show() }
                }
            }
            override fun onError(e: ImageCaptureException) {
                main.post { busy = false; Toast.makeText(ctx, "Gagal mengambil foto", Toast.LENGTH_SHORT).show() }
            }
        })
    }

    val hd = hdView.roundToInt() % 360
    val dial = remember(hd) {
        Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888).also { drawCompass(Canvas(it), 120f, 120f, 112f, hd.toFloat()) }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView({ pv }, Modifier.fillMaxSize())

        Box(Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTransformGestures { _, _, gz, _ -> if (gz != 1f) setZoom(zoomRatio * gz) } }
            .pointerInput(Unit) { detectTapGestures(onTap = { focusAt(it) }) })
        focusPt?.let { p ->
            val half = with(LocalDensity.current) { 32.dp.toPx() }
            Box(Modifier.offset { IntOffset((p.x - half).roundToInt(), (p.y - half).roundToInt()) }
                .size(64.dp).border(2.dp, C(0xFFFFEB3B), CircleShape))
        }

        Column(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.widthIn(max = 240.dp).background(C(0x66000000)).padding(6.dp)) {
                Text("$hd° ${dirOf(hdView)}", color = C.White)
                val l = loc
                if (l == null) Text("Mencari GPS…", color = C.White)
                else {
                    Text("%.6f, %.6f".format(Locale.US, l.latitude, l.longitude), color = C.White)
                    Text("Alt %.0f m  •  %.1f km/h".format(Locale.US, l.altitude, l.speed * 3.6f), color = C.White)
                    if (l.hasAccuracy()) {
                        val col = if (l.accuracy <= 10f) C(0xFF66BB6A) else if (l.accuracy <= 30f) C(0xFFFFCA28) else C(0xFFEF5350)
                        Text("Akurasi ±%.0f m".format(Locale.US, l.accuracy), color = col)
                    }
                }
                val ai = addrInfo
                if (ai != null) Text(ai.first.joinToString(", "), color = C.White, fontSize = 11.sp, maxLines = 4)
                else Text(
                    if (addrStatus.isBlank()) "Alamat: mencari… (butuh internet)" else "Alamat belum ada. $addrStatus",
                    color = C(0xFFFFCA28), fontSize = 11.sp, maxLines = 4
                )
            }
            Button(onClick = { syncGps() }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) { Text("Sinkron GPS") }
        }

        Image(dial.asImageBitmap(), null, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp).size(84.dp))

        if (hasFlash && !front) Button(
            onClick = { flash = !flash },
            Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 100.dp, end = 8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = if (flash) C(0xFFFFC107) else C(0xAA000000),
                contentColor = if (flash) C.Black else C.White),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
        ) { Text(if (flash) "Blitz ON" else "Blitz OFF") }

        mapBmp?.let {
            Image(it.asImageBitmap(), null, Modifier.align(Alignment.BottomStart).padding(bottom = 110.dp)
                .size(130.dp).alpha(0.85f).clickable { showMap = true })
        }

        Row(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 8.dp, bottom = 120.dp)
            .background(C(0x66000000)).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("%.1fx".format(Locale.US, zoomRatio), color = C.White)
            for (z in listOf(1f, 2f, 5f)) TextButton(onClick = { setZoom(z) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("${z.toInt()}x", color = if (zoomRatio.roundToInt() == z.toInt()) C(0xFFFFC107) else C.White)
            }
        }

        Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp).fillMaxWidth(),
            Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Button(onClick = onGallery) { Text("Galeri") }
            Box(Modifier.size(76.dp).border(4.dp, C.White, CircleShape).padding(8.dp)
                .background(if (busy) C.Gray else C.White, CircleShape).clickable { shoot() })
            OutlinedButton(onClick = { front = !front }) { Text(if (front) "Kamera belakang" else "Kamera depan") }
        }

        if (showMap) {
            BackHandler { showMap = false }
            MapScreen(loc, layerId, { setLayer(it) }, { syncGps() }, { showMap = false })
        }
    }
}
