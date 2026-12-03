package com.indar.geocam

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

private val dateFmt = SimpleDateFormat("EEEE, d MMMM yyyy", Locale("id"))

@Composable
fun GalleryScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var shots by remember { mutableStateOf(Store.load(ctx)) }
    var q by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<Shot?>(null) }
    val shown = shots.filter { q.isBlank() || it.name.contains(q, true) || it.kase.contains(q, true) }
        .sortedByDescending { it.time }
    val groups = shown.groupBy { dateFmt.format(Date(it.time)) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
            OutlinedTextField(q, { q = it }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("Cari nama atau kasus") })
        }
        if (shown.isEmpty()) Text("Belum ada foto.", Modifier.padding(16.dp))
        LazyVerticalGrid(GridCells.Fixed(3), contentPadding = PaddingValues(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            groups.forEach { (day, list) ->
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(day, Modifier.padding(top = 8.dp, start = 4.dp), fontWeight = FontWeight.Bold)
                }
                items(list, key = { it.path }) { s ->
                    Column(Modifier.clickable { open = s }) {
                        AsyncImage(File(s.path), null, Modifier.fillMaxWidth().aspectRatio(1f).clipToBounds(),
                            contentScale = ContentScale.Crop)
                        Text(s.name.ifBlank { "-" }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.kase.ifBlank { "-" }, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    open?.let { s ->
        Detail(s,
            onSave = { n ->
                shots = shots.map { if (it.path == n.path) n else it }
                Store.save(ctx, shots); open = null
            },
            onDelete = {
                File(s.path).delete()
                shots = shots.filter { it.path != s.path }
                Store.save(ctx, shots); open = null
            },
            onClose = { open = null })
    }
}

@Composable
private fun Detail(s: Shot, onSave: (Shot) -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var n by remember { mutableStateOf(s.name) }
    var k by remember { mutableStateOf(s.kase) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.statusBarsPadding().imePadding().padding(12.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AsyncImage(File(s.path), null, Modifier.fillMaxWidth().heightIn(max = 460.dp), contentScale = ContentScale.Fit)
                OutlinedTextField(n, { n = it }, Modifier.fillMaxWidth(), label = { Text("Nama") }, singleLine = true)
                OutlinedTextField(k, { k = it }, Modifier.fillMaxWidth(), label = { Text("Kasus") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onClose) { Text("Batal") }
                    TextButton(onClick = onDelete) { Text("Hapus") }
                    Button(onClick = { onSave(s.copy(name = n.trim(), kase = k.trim())) }) { Text("Simpan") }
                }
                OutlinedButton(onClick = {
                    val ok = Store.saveToGallery(ctx, s.path)
                    Toast.makeText(ctx, if (ok) "Tersimpan di galeri HP (Pictures/GeoCam)" else "Gagal menyimpan ke galeri", Toast.LENGTH_SHORT).show()
                }, Modifier.fillMaxWidth()) { Text("Simpan foto ke galeri HP") }
            }
        }
    }
}
