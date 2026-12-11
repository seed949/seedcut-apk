package id.seedcut.app

import android.content.Intent
import android.graphics.Color as AColor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { EditorScreen() } }
    }
}

private fun queryName(ctx: android.content.Context, uri: Uri): String {
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) return c.getString(i) ?: "klip"
    }
    return uri.lastPathSegment ?: "klip"
}

private fun durationMs(ctx: android.content.Context, uri: Uri): Long = try {
    val r = MediaMetadataRetriever(); r.setDataSource(ctx, uri)
    val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0
    r.release(); d
} catch (e: Exception) { 0 }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen() {
    val ctx = LocalContext.current
    var clips by remember { mutableStateOf<List<Clip>>(emptyList()) }
    var selected by remember { mutableIntStateOf(-1) }
    var musicUri by remember { mutableStateOf<String?>(null) }
    var musicName by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var textSize by remember { mutableFloatStateOf(28f) }
    var textPos by remember { mutableIntStateOf(2) }
    var textColorIdx by remember { mutableIntStateOf(0) }
    val textColors = listOf(AColor.WHITE, AColor.YELLOW, AColor.CYAN, AColor.MAGENTA)
    var exporting by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }

    val player = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) { onDispose { player.release() } }
    LaunchedEffect(clips) {
        if (clips.isNotEmpty()) {
            player.setMediaItems(clips.map { clip ->
                MediaItem.Builder().setUri(Uri.parse(clip.uri))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.trimStartMs)
                            .setEndPositionMs(clip.trimEndMs).build()
                    ).apply { if (clip.isImage) setImageDurationMs(clip.durationMs) }.build()
            })
            player.prepare()
        }
    }

    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val added = uris.mapNotNull { uri ->
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) {}
            val type = ctx.contentResolver.getType(uri) ?: ""
            val isImage = type.startsWith("image")
            val dur = if (isImage) 3_000L else durationMs(ctx, uri)
            if (dur <= 0) null else Clip(uri.toString(), queryName(ctx, uri), isImage, dur)
        }
        clips = clips + added
        if (selected < 0 && clips.isNotEmpty()) selected = 0
    }
    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) {}
            musicUri = uri.toString(); musicName = queryName(ctx, uri)
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("SeedCut", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.fillMaxWidth().height(300.dp).background(Color.Black), Alignment.Center) {
            if (clips.isEmpty()) Text("Belum ada klip.\nTambahkan video/foto untuk mulai.", color = Color.Gray)
            else {
                AndroidView(factory = { PlayerView(it).apply { this.player = player } }, Modifier.fillMaxSize())
                if (text.isNotBlank()) {
                    val align = when (textPos) { 0 -> Alignment.TopCenter; 1 -> Alignment.Center; else -> Alignment.BottomCenter }
                    Text(text, color = Color(textColors[textColorIdx]), fontSize = textSize.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.align(align).padding(16.dp))
                }
            }
        }
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { pickMedia.launch(arrayOf("video/*", "image/*")) }) { Text("+ Video/Foto") }
            OutlinedButton(onClick = { pickMusic.launch(arrayOf("audio/*")) }) {
                Text(if (musicName.isEmpty()) "+ Musik" else "Musik: $musicName")
            }
            Text("Total ${Timeline.format(Timeline.totalMs(clips))}", Modifier.align(Alignment.CenterVertically))
        }
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(clips) { i, clip ->
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        .clickable { selected = i; player.seekTo(i, 0); player.play() },
                    colors = CardDefaults.cardColors(
                        containerColor = if (i == selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Text("${i + 1}. ${clip.name}  (${Timeline.format(clip.durationMs)})", maxLines = 1)
                        if (i == selected) {
                            Text("Awal ${Timeline.format(clip.trimStartMs)}")
                            Slider(clip.trimStartMs.toFloat(), { v ->
                                clips = clips.toMutableList().also { it[i] = Timeline.trim(clip, v.toLong(), clip.trimEndMs) }
                            }, valueRange = 0f..clip.sourceDurationMs.toFloat())
                            Text("Akhir ${Timeline.format(clip.trimEndMs)}")
                            Slider(clip.trimEndMs.toFloat(), { v ->
                                clips = clips.toMutableList().also { it[i] = Timeline.trim(clip, clip.trimStartMs, v.toLong()) }
                            }, valueRange = 0f..clip.sourceDurationMs.toFloat())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { clips = Timeline.move(clips, i, i - 1); selected = (i - 1).coerceAtLeast(0) }) { Text("← Geser") }
                                OutlinedButton(onClick = { clips = Timeline.move(clips, i, i + 1); selected = (i + 1).coerceAtMost(clips.lastIndex) }) { Text("Geser →") }
                                OutlinedButton(onClick = {
                                    clips = clips.filterIndexed { j, _ -> j != i }
                                    selected = if (clips.isEmpty()) -1 else 0
                                }) { Text("Hapus") }
                            }
                        }
                    }
                }
            }
        }
        OutlinedTextField(text, { text = it }, label = { Text("Teks overlay") }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Ukuran"); Slider(textSize, { textSize = it }, valueRange = 14f..56f, modifier = Modifier.weight(1f))
            listOf("Atas", "Tengah", "Bawah").forEachIndexed { i, label ->
                FilterChip(textPos == i, { textPos = i }, label = { Text(label) })
            }
            Button(onClick = { textColorIdx = (textColorIdx + 1) % textColors.size }) { Text("Warna") }
        }
        if (exporting) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            Text("Mengekspor… $progress%")
        }
        if (status.isNotEmpty()) Text(status)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(720, 1080).forEach { h ->
                Button(enabled = clips.isNotEmpty() && !exporting, onClick = {
                    exporting = true; progress = 0; status = ""
                    Exporter.export(ctx, clips, musicUri,
                        TextSpec(text, textSize, textColors[textColorIdx], textPos), h,
                        onProgress = { p -> progress = p },
                        onDone = { name ->
                            exporting = false
                            status = if (name != null) "Selesai: Download/$name" else "Ekspor gagal, coba klip lain."
                        })
                }) { Text("Ekspor ${h}p") }
            }
        }
    }
}
