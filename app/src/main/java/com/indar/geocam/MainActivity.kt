package com.indar.geocam

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import org.osmdroid.config.Configuration
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().apply {
            load(this@MainActivity, getSharedPreferences("osm", 0))
            userAgentValue = packageName
            val base = File(getExternalFilesDir(null), "osm")
            osmdroidBasePath = base
            osmdroidTileCache = File(base, "tiles")
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { App() }
            }
        }
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val perms = arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    var ok by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, perms[0]) == PackageManager.PERMISSION_GRANTED) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        ok = r[Manifest.permission.CAMERA] == true
    }
    LaunchedEffect(Unit) { if (!ok) launcher.launch(perms) }
    var page by remember { mutableStateOf("cam") }
    BackHandler(page == "gallery") { page = "cam" }
    when {
        !ok -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Izin kamera dan lokasi diperlukan.")
            Spacer(Modifier.height(12.dp))
            Button(onClick = { launcher.launch(perms) }) { Text("Beri izin") }
        }
        page == "cam" -> CameraScreen { page = "gallery" }
        else -> GalleryScreen { page = "cam" }
    }
}
