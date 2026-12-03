package com.indar.geocam

import android.graphics.*
import android.hardware.*
import android.location.*
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as C
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.roundToInt

private val DIRS = arrayOf("U", "TL", "T", "TG", "S", "BD", "B", "BL")
private fun dir(h: Float) = DIRS[((h + 22.5f) / 45f).toInt() % 8]

@Composable
fun CameraScreen(onGallery: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var loc by remember { mutableStateOf<Location?>(null) }
    var heading by remember { mutableFloatStateOf(0f) }
    var addr by remember { mutableStateOf(listOf<String>()) }
    var map by remember { mutableStateOf<MapView?>(null) }
    var busy by remember { mutableStateOf(false) }
    val exec = remember { Executors.newSingleThreadExecutor() }
    val main = remember { Handler(Looper.getMainLooper()) }
    val capture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setResolutionSelector(
                ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(android.util.Size(2560, 1920), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                ).build()
            ).build()
    }
    val pv = remember { PreviewView(ctx) }

    LaunchedEffect(Unit) {
        val p = ProcessCameraProvider.getInstance(ctx).get()
        val prev = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
        p.unbindAll()
        p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, prev, capture)
    }

    DisposableEffect(Unit) {
        val lm = ctx.getSystemService(LocationManager::class.java)
        var lastGeo = 0L
        val ll = LocationListener { l ->
            loc = l
            if (System.currentTimeMillis() - lastGeo > 60000 && Geocoder.isPresent()) {
                lastGeo = System.currentTimeMillis()
                thread {
                    try {
                        @Suppress("DEPRECATION")
                        val a = Geocoder(ctx, Locale("id", "ID")).getFromLocation(l.latitude, l.longitude, 1)
                        addr = a?.firstOrNull()?.getAddressLine(0)?.split(", ")?.take(4) ?: emptyList()
                    } catch (_: Exception) { }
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

    fun shoot() {
        if (busy) return
        busy = true
        val l = loc; val h = heading; val a = addr; val t = System.currentTimeMillis()
        val snap = map?.let { v ->
            if (v.width > 0) Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) } else null
        }
        capture.takePicture(exec, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(img: ImageProxy) {
                try {
                    val src = img.toBitmap()
                    var bmp = Bitmap.createBitmap(src, 0, 0, src.width, src.height,
                        Matrix().apply { postRotate(img.imageInfo.rotationDegrees.toFloat()) }, true)
                    if (!bmp.isMutable) bmp = bmp.copy(Bitmap.Config.ARGB_8888, true)
                    stamp(Canvas(bmp), bmp.width, bmp.height, l, h, a, t, snap)
                    val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
                    val f = File(dir, "GEO_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(t)) + ".jpg")
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    Store.save(ctx, Store.load(ctx) + Shot(f.path, t, "", ""))
                    main.post { Toast.makeText(ctx, "Tersimpan", Toast.LENGTH_SHORT).show() }
                } catch (e: Exception) {
                    main.post { Toast.makeText(ctx, "Gagal: ${e.message}", Toast.LENGTH_LONG).show() }
                } finally {
                    img.close()
                    main.post { busy = false }
                }
            }
            override fun onError(e: ImageCaptureException) {
                main.post { busy = false; Toast.makeText(ctx, "Gagal mengambil foto", Toast.LENGTH_SHORT).show() }
            }
        })
    }

    fun downloadMap() {
        val l = loc; val v = map
        if (l == null || v == null) {
            Toast.makeText(ctx, "Tunggu GPS terkunci dulu", Toast.LENGTH_SHORT).show(); return
        }
        val bb = BoundingBox(l.latitude + 0.03, l.longitude + 0.03, l.latitude - 0.03, l.longitude - 0.03)
        CacheManager(v).downloadAreaAsync(ctx, bb, 13, 17)
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView({ pv }, Modifier.fillMaxSize())

        Column(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp)
            .background(C(0x66000000)).padding(6.dp)) {
            Text("${heading.roundToInt()}° ${dir(heading)}", color = C.White)
            val l = loc
            if (l == null) Text("Mencari GPS…", color = C.White)
            else {
                Text("%.6f, %.6f".format(Locale.US, l.latitude, l.longitude), color = C.White)
                Text("Alt %.0f m  •  %.1f km/h".format(Locale.US, l.altitude, l.speed * 3.6f), color = C.White)
            }
        }

        AndroidView(
            factory = { c ->
                MapView(c).apply {
                    setTileSource(TileSourceFactory.MAPNIK)
                    setMultiTouchControls(false)
                    zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                    controller.setZoom(17.0)
                }.also { map = it }
            },
            update = { v ->
                loc?.let {
                    val gp = GeoPoint(it.latitude, it.longitude)
                    v.controller.setCenter(gp)
                    v.overlays.clear()
                    v.overlays.add(Marker(v).apply { position = gp; setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM) })
                    v.invalidate()
                }
            },
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 120.dp)
                .size(120.dp).border(2.dp, C.White)
        )

        Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp).fillMaxWidth(),
            Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Button(onClick = onGallery) { Text("Galeri") }
            Box(Modifier.size(76.dp).border(4.dp, C.White, CircleShape).padding(8.dp)
                .background(if (busy) C.Gray else C.White, CircleShape).clickable { shoot() })
            OutlinedButton(onClick = { downloadMap() }) { Text("Unduh peta") }
        }
    }
}

private fun stamp(c: Canvas, w: Int, h: Int, l: Location?, hd: Float, addr: List<String>, t: Long, map: Bitmap?) {
    val ts = w * 0.035f
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = ts; textAlign = Paint.Align.RIGHT
        setShadowLayer(ts / 6, 0f, 0f, Color.BLACK)
    }
    val lines = mutableListOf(
        SimpleDateFormat("d MMM yyyy HH.mm.ss", Locale("id")).format(Date(t)),
        "${hd.roundToInt()}° ${dir(hd)}"
    )
    if (l != null) {
        lines += "%.6f, %.6f".format(Locale.US, l.latitude, l.longitude)
        lines += addr
        lines += "Altitude: %.1f msnm".format(Locale.US, l.altitude)
        lines += "Speed: %.1f km/h".format(Locale.US, l.speed * 3.6f)
    } else lines += "GPS belum terkunci"
    var y = h - ts * 0.8f
    for (s in lines.reversed()) { c.drawText(s, w - ts * 0.6f, y, p); y -= ts * 1.25f }
    map?.let { val s = w * 0.3f; c.drawBitmap(it, null, RectF(0f, h - s, s, h.toFloat()), null) }
}
