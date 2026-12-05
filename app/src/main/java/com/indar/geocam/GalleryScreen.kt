package com.indar.geocam

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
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
import kotlin.concurrent.thread

private val dateFmt = SimpleDateFormat("EEEE, d MMMM yyyy", Locale("id"))
private fun Set<String>.toggle(p: String) = if (p in this) this - p else this + p

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }
    var shots by remember { mutableStateOf(Store.sync(ctx)) }
    LaunchedEffect(Unit) {
        val named = shots.filter { it.name.isNotBlank() || it.kase.isNotBlank() }
        thread { named.forEach { if (Store.readMeta(it.path) != Pair(it.name, it.kase)) Store.writeMeta(it.path, it.name, it.kase) } }
    }
    var q by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<Shot?>(null) }
    var sel by remember { mutableStateOf(setOf<String>()) }
    var confirmDel by remember { mutableStateOf(false) }
    val shown = shots.filter { q.isBlank() || it.name.contains(q, true) || it.kase.contains(q, true) }
        .sortedByDescending { it.time }
    val groups = shown.groupBy { dateFmt.format(Date(it.time)) }
    val selecting = sel.isNotEmpty()

    BackHandler(selecting) { sel = emptySet() }

    fun saveSel() {
        val list = shots.filter { it.path in sel }
        thread {
            val n = list.count { Store.saveToGallery(ctx, it.path) }
            main.post {
                Toast.makeText(ctx, "$n dari ${list.size} foto tersimpan di galeri HP", Toast.LENGTH_LONG).show()
                sel = emptySet()
            }
        }
    }

    fun deleteSel() {
        shots.filter { it.path in sel }.forEach { File(it.path).delete() }
        shots = shots.filter { it.path !in sel }
        Store.save(ctx, shots)
        sel = emptySet()
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        if (!selecting) {
            Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
                OutlinedTextField(q, { q = it }, Modifier.weight(1f), singleLine = true,
                    placeholder = { Text("Cari nama atau kasus") })
            }
        } else {
            Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { sel = emptySet() }) { Text("✕") }
                Text("${sel.size} dipilih", Modifier.weight(1f), maxLines = 1, fontWeight = FontWeight.Bold)
                Button(onClick = { saveSel() }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Simpan ke galeri") }
                Button(onClick = { confirmDel = true }, contentPadding = PaddingValues(horizontal = 10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Hapus") }
            }
        }
        if (shown.isEmpty()) Text("Belum ada foto.", Modifier.padding(16.dp))
        LazyVerticalGrid(GridCells.Fixed(3), contentPadding = PaddingValues(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            groups.forEach { (day, list) ->
                item(span = { GridItemSpan(maxLineSpan) }) {
                    val all = list.all { it.path in sel }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(day, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        TextButton(onClick = {
                            val paths = list.map { it.path }
                            sel = if (all) sel - paths.toSet() else sel + paths
                        }) { Text(if (all) "Batal pilih" else "Pilih") }
                    }
                }
                items(list, key = { it.path }) { s ->
                    val on = s.path in sel
                    Column(Modifier.combinedClickable(
                        onClick = { if (selecting) sel = sel.toggle(s.path) else open = s },
                        onLongClick = { sel = sel + s.path }
                    )) {
                        Box {
                            AsyncImage(File(s.path), null, Modifier.fillMaxWidth().aspectRatio(1f).clipToBounds(),
                                contentScale = ContentScale.Crop)
                            if (on) Box(Modifier.matchParentSize().background(Color(0x663F51B5)))
                            if (selecting) {
                                if (on) Text("✓", Modifier.align(Alignment.TopEnd).padding(4.dp)
                                    .background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 6.dp),
                                    color = Color.White, fontSize = 13.sp)
                                else Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp).border(2.dp, Color.White, CircleShape))
                            }
                        }
                        Text(s.name.ifBlank { "-" }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.kase.ifBlank { "-" }, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (confirmDel) AlertDialog(
        onDismissRequest = { confirmDel = false },
        title = { Text("Hapus ${sel.size} foto?") },
        text = { Text("Foto dihapus dari aplikasi. Salinan yang sudah disimpan ke galeri HP tidak ikut terhapus.") },
        confirmButton = { TextButton(onClick = { confirmDel = false; deleteSel() }) { Text("Hapus") } },
        dismissButton = { TextButton(onClick = { confirmDel = false }) { Text("Batal") } }
    )

    open?.let { s ->
        Detail(s,
            onSave = { n ->
                shots = shots.map { if (it.path == n.path) n else it }
                Store.save(ctx, shots); open = null
                thread { Store.writeMeta(n.path, n.name, n.kase) }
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
