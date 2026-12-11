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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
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
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { EditorScreen() } }
    }
}

private data class EditorState(val clips: List<Clip>, val subtitles: List<Subtitle>)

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

@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class)
@Composable
fun EditorScreen() {
    val ctx = LocalContext.current
    var clips by remember { mutableStateOf<List<Clip>>(emptyList()) }
    var subtitles by remember { mutableStateOf<List<Subtitle>>(emptyList()) }
    var selected by remember { mutableIntStateOf(-1) }
    var musicUri by remember { mutableStateOf<String?>(null) }
    var musicName by remember { mutableStateOf("") }
    var musicVolume by remember { mutableFloatStateOf(0.5f) }
    var text by remember { mutableStateOf("") }
    var textSize by remember { mutableFloatStateOf(28f) }
    var textPos by remember { mutableIntStateOf(2) }
    var textColorIdx by remember { mutableIntStateOf(0) }
    val textColors = listOf(AColor.WHITE, AColor.YELLOW, AColor.CYAN, AColor.MAGENTA)
    var subtitleText by remember { mutableStateOf("") }
    var exporting by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var playheadMs by remember { mutableLongStateOf(0) }
    var playingIndex by remember { mutableIntStateOf(0) }

    val history = remember { History(EditorState(emptyList(), emptyList())) }
    var historyTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(clips, subtitles) {
        delay(700)
        history.push(EditorState(clips, subtitles))
        historyTick++
    }

    val player = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) { onDispose { player.release() } }

    // Muat ulang timeline ke player (debounce supaya slider tidak membebani), posisi dipertahankan.
    LaunchedEffect(clips) {
        delay(350)
        if (clips.isNotEmpty()) {
            val idx = player.currentMediaItemIndex.coerceIn(0, clips.lastIndex)
            val pos = player.currentPosition.coerceAtLeast(0)
            val wasPlaying = player.isPlaying
            player.setMediaItems(clips.map { clip ->
                MediaItem.Builder().setUri(Uri.parse(clip.uri))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.trimStartMs)
                            .setEndPositionMs(clip.trimEndMs).build()
                    ).apply { if (clip.isImage) setImageDurationMs(clip.effectiveMs) }.build()
            })
            player.prepare()
            player.seekTo(idx, pos.coerceAtMost(clips[idx].durationMs))
            if (wasPlaying) player.play()
        }
    }

    // Polling playhead untuk subtitle/fade preview dan tombol potong.
    LaunchedEffect(Unit) {
        while (true) {
            delay(200)
            if (clips.isNotEmpty()) {
                val idx = player.currentMediaItemIndex.coerceIn(0, clips.lastIndex)
                playingIndex = idx
                val offsets = Timeline.startOffsetsMs(clips)
                playheadMs = offsets[idx] + (player.currentPosition / clips[idx].speed).toLong()
            }
        }
    }

    // Filter + kecepatan klip yang sedang diputar ikut terlihat di preview.
    LaunchedEffect(playingIndex, clips) {
        val clip = clips.getOrNull(playingIndex) ?: return@LaunchedEffect
        try { player.setVideoEffects(Exporter.filterEffects(clip.filter)) } catch (e: Exception) { }
        player.setPlaybackSpeed(clip.speed)
    }

    fun seekGlobal(ms: Long) {
        if (clips.isEmpty()) return
        val offsets = Timeline.startOffsetsMs(clips)
        var idx = clips.lastIndex
        for (i in clips.indices) {
            if (ms < offsets[i] + clips[i].effectiveMs) { idx = i; break }
        }
        val local = ((ms - offsets[idx]) * clips[idx].speed).toLong()
        selected = idx
        player.seekTo(idx, local.coerceIn(0, clips[idx].durationMs))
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

    fun updateClip(i: Int, clip: Clip) {
        clips = clips.toMutableList().also { it[i] = clip }
    }

    val activeSubtitle = Timeline.subtitleAt(subtitles, playheadMs)
    val playingClip = clips.getOrNull(playingIndex)
    val fadeAlpha = if (playingClip != null) {
        val offsets = Timeline.startOffsetsMs(clips)
        Timeline.fadeAlpha(playheadMs - offsets[playingIndex], playingClip.effectiveMs,
            playingClip.fadeIn, playingClip.fadeOut)
    } else 0f

    LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("SeedCut", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                val tick = historyTick // baca supaya tombol undo/redo ikut berubah
                OutlinedButton(enabled = history.canUndo, onClick = {
                    history.undo()?.let { clips = it.clips; subtitles = it.subtitles; historyTick++ }
                }) { Text("↩ Undo") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(enabled = history.canRedo, onClick = {
                    history.redo()?.let { clips = it.clips; subtitles = it.subtitles; historyTick++ }
                }) { Text("Redo ↪") }
            }
            Box(Modifier.fillMaxWidth().height(280.dp).background(Color.Black), Alignment.Center) {
                if (clips.isEmpty()) Text("Belum ada klip.\nTambahkan video/foto untuk mulai.", color = Color.Gray)
                else {
                    AndroidView(factory = { PlayerView(it).apply { this.player = player } }, Modifier.fillMaxSize())
                    if (fadeAlpha > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = fadeAlpha)))
                    if (text.isNotBlank()) {
                        val align = when (textPos) { 0 -> Alignment.TopCenter; 1 -> Alignment.Center; else -> Alignment.BottomCenter }
                        Text(text, color = Color(textColors[textColorIdx]), fontSize = textSize.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.align(align).padding(16.dp))
                    }
                    if (activeSubtitle != null) {
                        Text(activeSubtitle.text, color = Color.White, fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp)
                                .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                }
            }
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { pickMedia.launch(arrayOf("video/*", "image/*")) }) { Text("+ Video/Foto") }
                OutlinedButton(onClick = { pickMusic.launch(arrayOf("audio/*")) }) {
                    Text(if (musicName.isEmpty()) "+ Musik" else "Musik: $musicName", maxLines = 1)
                }
            }
            Text("Playhead ${Timeline.format(playheadMs)} / Total ${Timeline.format(Timeline.totalMs(clips))}")
            if (musicName.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Volume musik ${(musicVolume * 100).toInt()}%")
                    Slider(musicVolume, { musicVolume = it }, valueRange = 0f..1.5f, modifier = Modifier.weight(1f))
                }
            }
        }

        itemsIndexed(clips) { i, clip ->
            Card(
                Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .clickable { selected = i; player.seekTo(i, 0); player.play() },
                colors = CardDefaults.cardColors(
                    containerColor = if (i == selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(Modifier.padding(10.dp)) {
                    Text("${i + 1}. ${clip.name}  (${Timeline.format(clip.effectiveMs)}" +
                        (if (clip.speed != 1f) " · ${clip.speed}x" else "") +
                        (if (clip.filter != FilterPreset.NORMAL) " · ${clip.filter.label}" else "") + ")",
                        maxLines = 1)
                    if (i == selected) {
                        Text("Awal ${Timeline.format(clip.trimStartMs)}")
                        Slider(clip.trimStartMs.toFloat(), { v ->
                            updateClip(i, Timeline.trim(clip, v.toLong(), clip.trimEndMs))
                        }, valueRange = 0f..clip.sourceDurationMs.toFloat())
                        Text("Akhir ${Timeline.format(clip.trimEndMs)}")
                        Slider(clip.trimEndMs.toFloat(), { v ->
                            updateClip(i, Timeline.trim(clip, clip.trimStartMs, v.toLong()))
                        }, valueRange = 0f..clip.sourceDurationMs.toFloat())

                        Text("Kecepatan", fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Timeline.SPEEDS.forEach { s ->
                                FilterChip(clip.speed == s, { updateClip(i, clip.copy(speed = s)) },
                                    label = { Text("${s}x") })
                            }
                        }
                        Text("Filter", fontWeight = FontWeight.Bold)
                        Row(Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterPreset.entries.forEach { f ->
                                FilterChip(clip.filter == f, { updateClip(i, clip.copy(filter = f)) },
                                    label = { Text(f.label) })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(clip.fadeIn, { updateClip(i, clip.copy(fadeIn = !clip.fadeIn)) },
                                label = { Text("Fade masuk") })
                            FilterChip(clip.fadeOut, { updateClip(i, clip.copy(fadeOut = !clip.fadeOut)) },
                                label = { Text("Fade keluar") })
                        }
                        if (!clip.isImage) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Volume klip ${(clip.volume * 100).toInt()}%")
                                Slider(clip.volume, { v -> updateClip(i, clip.copy(volume = Timeline.clampVolume(v))) },
                                    valueRange = 0f..1.5f, modifier = Modifier.weight(1f))
                            }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val idx = player.currentMediaItemIndex.coerceIn(0, clips.lastIndex)
                                val target = clips[idx]
                                val sourceMs = target.trimStartMs + player.currentPosition
                                val out = Timeline.split(clips, idx, sourceMs)
                                if (out.size == clips.size) {
                                    status = "Potong gagal: playhead terlalu dekat awal/akhir klip. Putar lalu pause di tengah klip."
                                } else {
                                    clips = out; selected = idx + 1; status = "Klip dipotong di ${Timeline.format(playheadMs)}."
                                }
                            }) { Text("✂ Potong di playhead") }
                            OutlinedButton(onClick = { clips = Timeline.duplicate(clips, i) }) { Text("Duplikat") }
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

        item {
            Spacer(Modifier.height(8.dp))
            Text("Subtitle berwaktu", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(subtitleText, { subtitleText = it },
                label = { Text("Teks subtitle") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = clips.isNotEmpty() && subtitleText.isNotBlank(), onClick = {
                val start = playheadMs
                subtitles = (subtitles + Subtitle(System.currentTimeMillis(), subtitleText.trim(), start, start + 2_000))
                    .sortedBy { it.startMs }
                subtitleText = ""
                status = "Subtitle ditambah di ${Timeline.format(start)} (2 detik)."
            }) { Text("+ Subtitle di playhead (2 detik)") }
        }
        itemsIndexed(subtitles) { _, sub ->
            Row(Modifier.fillMaxWidth().clickable { seekGlobal(sub.startMs) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("${Timeline.format(sub.startMs)}–${Timeline.format(sub.endMs)}  ${sub.text}",
                    modifier = Modifier.weight(1f), maxLines = 2)
                OutlinedButton(onClick = { subtitles = subtitles.filter { it.id != sub.id } }) { Text("Hapus") }
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(text, { text = it }, label = { Text("Teks overlay (seluruh video)") },
                modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ukuran"); Slider(textSize, { textSize = it }, valueRange = 14f..56f, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                listOf(720 to "720p", 1080 to "1080p", 2160 to "4K").forEach { (h, label) ->
                    Button(enabled = clips.isNotEmpty() && !exporting, onClick = {
                        exporting = true; progress = 0; status = ""
                        Exporter.export(ctx, clips, musicUri, musicVolume,
                            TextSpec(text, textSize, textColors[textColorIdx], textPos),
                            subtitles, h,
                            onProgress = { p -> progress = p },
                            onDone = { name ->
                                exporting = false
                                status = if (name != null) "Selesai: Download/$name"
                                else "Ekspor $label gagal — coba 1080p atau klip lain."
                            })
                    }) { Text("Ekspor $label") }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
