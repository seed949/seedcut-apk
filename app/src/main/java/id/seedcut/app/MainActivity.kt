package id.seedcut.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AColor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Token editor dari replica/design/tokens.json (diukur dari screenshot CapCut,
// kontras lolos AA 29/29 via replica-design/contrast.py). Aksen = placeholder
// netral replica #2b6cb0, BUKAN teal khas CapCut (aturan replica-design).
private val Bg = Color(0xFF0A0A0A)          // editor.bg
private val Panel = Color(0xFF1A1A1A)       // editor.surface
private val Panel2 = Color(0xFF232323)      // editor.surface-2
private val Accent = Color(0xFF2B6CB0)      // accent (placeholder replica)
private val AccentText = Color(0xFF7FB3E0)  // editor.accent-text
private val TextMain = Color(0xFFF5F5F5)    // editor.text
private val TextDim = Color(0xFFA3A3A3)     // editor.text-muted
private val Success = Color(0xFF4ADE80)     // editor.success (blok audio)
private val Warning = Color(0xFFFBBF24)     // editor.warning (blok teks)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent, onPrimary = Color.White,
                    background = Bg, onBackground = TextMain,
                    surface = Panel, onSurface = TextMain,
                    surfaceVariant = Panel2, onSurfaceVariant = TextDim
                )
            ) { Surface(Modifier.fillMaxSize(), color = Bg) { EditorScreen() } }
        }
    }
}

private data class EditorState(val clips: List<Clip>, val subtitles: List<Subtitle>)
private enum class Tool(val icon: String, val label: String) {
    EDIT("✂", "Edit"), AUDIO("♪", "Audio"), TEKS("T", "Teks"),
    OVERLAY("▦", "Overlay"), FILTER("◐", "Filter"), RASIO("▭", "Rasio"),
    TRANSISI("⇄", "Transisi"), TAMBAH("+", "Tambah")
}

private fun queryName(ctx: android.content.Context, uri: Uri): String {
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) return c.getString(i) ?: "klip"
    }
    return uri.lastPathSegment ?: "klip"
}

/** Filmstrip klip: beberapa frame asli tersebar di rentang trim (CapCut),
 *  bukan satu kotak hitam. Kosong bila semua cara gagal. */
private fun loadThumbnails(ctx: android.content.Context, clip: Clip): List<Bitmap> {
    val uri = Uri.parse(clip.uri)
    fun scaled(b: Bitmap): Bitmap =
        if (b.width > 160) Bitmap.createScaledBitmap(b, 160,
            (160f * b.height / b.width).toInt().coerceAtLeast(1), true) else b
    if (clip.isImage) {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 240) sample *= 2
            val bmp = ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null,
                    BitmapFactory.Options().apply { inSampleSize = sample })
            }
            listOfNotNull(bmp?.let { scaled(it) })
        } catch (e: Exception) { emptyList() }
    }
    val frames = mutableListOf<Bitmap>()
    try {
        val r = MediaMetadataRetriever(); r.setDataSource(ctx, uri)
        val span = (clip.trimEndMs - clip.trimStartMs).coerceAtLeast(1)
        for (i in 0 until 6) {
            // Hindari frame 0 yang sering hitam: mulai 5% masuk klip.
            val tMs = clip.trimStartMs + span * (5 + i * 18) / 100
            val f = r.getFrameAtTime(tMs * 1000,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.getFrameAtTime(tMs * 1000,
                    MediaMetadataRetriever.OPTION_PREVIOUS_SYNC)
            if (f != null) frames += scaled(f)
        }
        r.release()
    } catch (e: Exception) { }
    if (frames.isEmpty() && android.os.Build.VERSION.SDK_INT >= 29) {
        try {
            frames += scaled(ctx.contentResolver.loadThumbnail(
                uri, android.util.Size(240, 240), null))
        } catch (e: Exception) { }
    }
    return frames
}

@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class, ExperimentalAnimationApi::class)
@Composable
fun EditorScreen() {
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    // Proyek terakhir dibuka lagi (laporan Seed: keluar-masuk proyek
    // hilang). Dibaca sekali saat layar dibuat, sebelum autosave jalan.
    val saved = remember { ProjectStore.load(ctx) }
    var clips by remember { mutableStateOf(saved.clips) }
    var subtitles by remember { mutableStateOf(saved.subtitles) }
    var selected by remember { mutableIntStateOf(-1) }
    var musicUri by remember { mutableStateOf(saved.musicUri) }
    var musicName by remember { mutableStateOf(saved.musicName) }
    var musicVolume by remember { mutableFloatStateOf(saved.musicVolume) }
    var text by remember { mutableStateOf(saved.text) }
    var textSize by remember { mutableFloatStateOf(saved.textSize) }
    var textPos by remember { mutableIntStateOf(saved.textPos) }
    var textColorIdx by remember { mutableIntStateOf(saved.textColorIdx) }
    val textColors = listOf(AColor.WHITE, AColor.YELLOW, AColor.CYAN, AColor.MAGENTA)
    var subtitleText by remember { mutableStateOf("") }
    var exporting by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf(
        if (saved.clips.isNotEmpty()) "Proyek terakhir dibuka lagi." else "") }
    var playheadMs by remember { mutableLongStateOf(saved.playheadMs) }
    var playingIndex by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }
    var tool by remember { mutableStateOf(Tool.EDIT) }
    var showExport by remember { mutableStateOf(false) }
    var showClear by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    var panelOpen by remember { mutableStateOf(false) }
    var exportHeight by remember { mutableIntStateOf(saved.exportHeight) }
    var zoom by remember { mutableFloatStateOf(TimelineLayout.DP_PER_SECOND) }
    var clipTool by remember { mutableStateOf("") } // speed/volume/filter/fade/trim
    var canvasRatio by remember { mutableFloatStateOf(saved.canvasRatio) } // 0=original, lain=w/h
    val tlScroll = rememberScrollState()
    var timelineViewportPx by remember { mutableIntStateOf(0) }
    var scrubbing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Simpan otomatis: tiap perubahan (debounce) + saat layar ditutup.
    // Inilah yang membuat proyek tetap ada setelah aplikasi keluar.
    val currentProject = ProjectData(clips, subtitles, musicUri, musicName,
        musicVolume, text, textSize, textPos, textColorIdx,
        exportHeight, canvasRatio, playheadMs)
    val latestProject = rememberUpdatedState(currentProject)
    LaunchedEffect(currentProject) {
        delay(600)
        withContext(Dispatchers.IO) { ProjectStore.save(ctx, latestProject.value) }
    }
    DisposableEffect(Unit) {
        onDispose { ProjectStore.save(ctx, latestProject.value) }
    }

    val history = remember { History(EditorState(saved.clips, saved.subtitles)) }
    var historyTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(clips, subtitles) {
        delay(700)
        history.push(EditorState(clips, subtitles))
        historyTick++
    }

    // Buffer besar: klip berikutnya di playlist di-preload jauh sebelum batas
    // klip, jadi sambungan tidak menunggu baca file/decode dari nol.
    val player = remember {
        ExoPlayer.Builder(ctx)
            .setLoadControl(DefaultLoadControl.Builder()
                .setBufferDurationsMs(30_000, 60_000, 1_500, 3_000)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build())
            .build()
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    val clipsLatest = rememberUpdatedState(clips)
    val playheadLatest = rememberUpdatedState(playheadMs)

    // Setelan per klip dipasang HANYA bila berubah (lihat AppliedPreviewSettings):
    // di sambungan klip yang sama-sama Normal/1x tidak ada yang disentuh,
    // jadi tidak ada rebuild rantai efek yang bikin macet sebentar.
    val applied = remember { mutableStateOf(AppliedPreviewSettings()) }
    fun applyClipSettings(clip: Clip) {
        val cur = applied.value
        if (cur.needsFilter(clip)) {
            try { player.setVideoEffects(Exporter.filterEffects(clip.filter)) } catch (e: Exception) { }
        }
        if (cur.needsSpeed(clip)) player.setPlaybackSpeed(clip.speed)
        if (cur.needsVolume(clip)) player.volume = clip.volume.coerceIn(0f, 1f)
        applied.value = cur.afterApplying(clip)
    }

    // Batas klip ditangani seketika oleh listener, bukan polling 150ms yang
    // terlambat memasang filter/kecepatan klip baru.
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val list = clipsLatest.value
                if (list.isEmpty()) return
                val idx = player.currentMediaItemIndex.coerceIn(0, list.lastIndex)
                playingIndex = idx
                applyClipSettings(list[idx])
            }
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // Playlist dibangun ulang hanya bila struktur klip berubah (tambah/hapus/
    // urutan/trim/split). Edit filter/kecepatan/volume/fade TIDAK prepare ulang.
    val playlistKey = Timeline.playlistKey(clips)
    LaunchedEffect(playlistKey) {
        val list = clipsLatest.value
        if (list.isNotEmpty()) {
            val wasPlaying = player.isPlaying
            val (idx, local) = Timeline.locate(list, playheadLatest.value)
            player.setMediaItems(list.map { clip ->
                MediaItem.Builder().setUri(Uri.parse(clip.uri))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.trimStartMs)
                            .setEndPositionMs(clip.trimEndMs).build()
                    ).apply { if (clip.isImage) setImageDurationMs(clip.effectiveMs) }.build()
            })
            player.prepare()
            player.seekTo(idx, local)
            applyClipSettings(list[idx])
            if (wasPlaying) player.play()
        }
    }

    // Playhead digerakkan per frame (~30x/detik), bukan polling 150ms yang
    // membuat timeline melompat-lompat kaku saat diputar. Hanya saat bermain
    // dan tidak scrub; di luar itu tidak ada recomposition sia-sia.
    LaunchedEffect(Unit) {
        var lastUpdate = 0L
        while (true) {
            withFrameMillis { frameMs ->
                val list = clipsLatest.value
                if (player.isPlaying && list.isNotEmpty() && frameMs - lastUpdate >= 33) {
                    lastUpdate = frameMs
                    val idx = player.currentMediaItemIndex.coerceIn(0, list.lastIndex)
                    if (idx != playingIndex) playingIndex = idx
                    val offsets = Timeline.startOffsetsMs(list)
                    val ms = offsets[idx] + (player.currentPosition / list[idx].speed).toLong()
                    if (kotlin.math.abs(ms - playheadMs) >= 8) playheadMs = ms
                }
            }
        }
    }

    // Edit filter/kecepatan/volume klip yang sedang tampil langsung terasa;
    // applyClipSettings sendiri yang menjaga tidak ada pasang-ulang sia-sia.
    LaunchedEffect(playingIndex, clips) {
        val clip = clips.getOrNull(playingIndex) ?: return@LaunchedEffect
        applyClipSettings(clip)
    }

    // Playhead TETAP DI TENGAH layar (CapCut): scroll timeline = posisi waktu.
    // Padding konten = setengah lebar viewport, jadi scrollPx == offset waktu.
    fun seekGlobal(ms: Long, select: Boolean = false) {
        if (clips.isEmpty()) return
        val (idx, local) = Timeline.locate(clips, ms)
        if (select) { selected = idx; clipTool = ""; panelOpen = false }
        playheadMs = ms.coerceIn(0, Timeline.totalMs(clips))
        player.seekTo(idx, local)
        if (!scrubbing) scope.launch {
            tlScroll.scrollTo((TimelineLayout.offsetDpForMs(clips, playheadMs, zoom) * density).toInt())
        }
    }

    // Geser timeline dengan jari = scrub: waktu di garis tengah jadi playhead.
    // Scrub mengikuti jari: selama geser, seek ke keyframe terdekat (cepat,
    // pratinjau langsung mengikuti) dan di-throttle supaya decoder tidak
    // dihajar seek eksak tiap piksel; lepas jari = seek eksak final.
    val lastScrubSeek = remember { longArrayOf(-1L, 0L) } // ms, waktu
    LaunchedEffect(tlScroll, clips, zoom) {
        snapshotFlow { tlScroll.isScrollInProgress }.collect { inProgress ->
            if (inProgress) {
                scrubbing = true; player.pause()
                player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                lastScrubSeek[0] = -1L
            } else if (scrubbing) {
                scrubbing = false
                player.setSeekParameters(SeekParameters.DEFAULT)
                seekGlobal(TimelineLayout.msForOffsetDp(clips, tlScroll.value / density, zoom))
            }
        }
    }
    LaunchedEffect(tlScroll, clips, zoom) {
        snapshotFlow { tlScroll.value }.collect { v ->
            if (tlScroll.isScrollInProgress && clips.isNotEmpty()) {
                val ms = TimelineLayout.msForOffsetDp(clips, v / density, zoom)
                playheadMs = ms
                val now = System.currentTimeMillis()
                if (kotlin.math.abs(ms - lastScrubSeek[0]) >= 100 || now - lastScrubSeek[1] >= 90) {
                    lastScrubSeek[0] = ms; lastScrubSeek[1] = now
                    val (idx, local) = Timeline.locate(clips, ms)
                    player.seekTo(idx, local)
                }
            }
        }
    }

    var importingMedia by remember { mutableStateOf(false) }
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty() || importingMedia) return@rememberLauncherForActivityResult
        importingMedia = true
        status = "Membaca ${uris.size} file…"
        scope.launch {
            // Probe/salin file di IO: video besar/cloud tidak memblokir UI,
            // dan file yang gagal TIDAK lagi hilang diam-diam (laporan
            // Seed 14 Des: "kadang ga kebaca pas masukin vidio").
            val results: List<ImportResult> = withContext(Dispatchers.IO) {
                uris.map { uri: Uri -> MediaImporter.importOne(ctx, uri) }
            }
            val added = results.filterIsInstance<ImportResult.Ok>().map { it.clip }
            val failed = results.filterIsInstance<ImportResult.Failed>()
            if (added.isNotEmpty()) {
                clips = clips + added
                selected = -1; clipTool = "" // toolbar utama, seperti CapCut habis impor
            }
            status = when {
                failed.isEmpty() -> "${added.size} file ditambahkan ke timeline."
                added.isEmpty() -> failed.joinToString("\n") { it.message }
                else -> "${added.size} file ditambahkan. " +
                    failed.joinToString(" ") { it.message }
            }
            importingMedia = false
        }
    }
    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) {}
            musicUri = uri.toString(); musicName = queryName(ctx, uri)
        }
    }

    fun updateClip(i: Int, clip: Clip) {
        clips = clipsLatest.value.toMutableList().also { if (i in it.indices) it[i] = clip }
    }

    fun splitAtPlayhead() {
        if (clips.isEmpty()) return
        val idx = player.currentMediaItemIndex.coerceIn(0, clips.lastIndex)
        val target = clips[idx]
        val sourceMs = target.trimStartMs + player.currentPosition
        val out = Timeline.split(clips, idx, sourceMs)
        if (out.size == clips.size) {
            status = "Bagi gagal: playhead terlalu dekat awal/akhir klip. Geser timeline ke tengah klip."
        } else {
            clips = out; selected = idx + 1; clipTool = ""
            status = "Klip dibagi di ${Timeline.format(playheadMs)}."
        }
    }

    fun startExport() {
        if (clips.isEmpty() || exporting) return
        exporting = true; progress = 0; status = ""
        // Pratinjau berhenti dulu: decoder tidak berebut dengan encoder
        // ekspor di HP kelas menengah. Proyek disimpan sebelum ekspor,
        // jadi apa pun yang terjadi proyek tidak hilang.
        player.pause(); isPlaying = false
        scope.launch(Dispatchers.IO) { ProjectStore.save(ctx, latestProject.value) }
        Exporter.export(ctx, clips, musicUri, musicVolume,
            TextSpec(text, textSize, textColors[textColorIdx], textPos),
            subtitles, exportHeight, canvasRatio,
            onProgress = { p -> progress = p },
            onDone = { name, error ->
                exporting = false
                status = if (name != null) "Selesai: Download/$name"
                else error ?: "Ekspor gagal — coba 720P atau klip lain."
            })
    }

    val activeSubtitle = Timeline.subtitleAt(subtitles, playheadMs)
    val playingClip = clips.getOrNull(playingIndex)
    val fadeAlpha = if (playingClip != null) {
        val offsets = Timeline.startOffsetsMs(clips)
        Timeline.fadeAlpha(playheadMs - offsets[playingIndex], playingClip.effectiveMs,
            playingClip.fadeIn, playingClip.fadeOut)
    } else 0f
    val selClip = clips.getOrNull(selected)
    val totalMs = Timeline.totalMs(clips)

    // Thumbnail cache per klip (uri + titik trim awal, dibulatkan ke detik).
    val thumbCache = remember { mutableStateMapOf<String, List<Bitmap>>() }
    clips.forEach { clip ->
        val key = clip.uri + "@" + (clip.trimStartMs / 1000) + "-" + (clip.trimEndMs / 1000)
        key(key) {
            LaunchedEffect(key) {
                if (!thumbCache.containsKey(key)) {
                    thumbCache[key] = withContext(Dispatchers.IO) { loadThumbnails(ctx, clip) }
                }
            }
        }
    }

    val panelVisible = panelOpen && (selected < 0 || clipTool.isNotEmpty())
    // Geometri eksplisit anti-kolaps (bug 2.2: playhead fillMaxHeight di Box
    // timeline tanpa tinggi menelan layar, pratinjau kolaps, toolbar hilang).
    BoxWithConstraints(Modifier.fillMaxSize().background(Bg)) {
    val layout = EditorLayout.heights(maxHeight.value, panelVisible && !fullscreen,
        musicName.isNotEmpty(), subtitles.isNotEmpty(), fullscreen)
    // Panel buka/tutup: tinggi area tengah beranimasi, pratinjau mengimbangi
    // supaya total tetap persis layar (tidak ada lompat kaku).
    val animatedMiddle by animateFloatAsState(layout.middle, tween(220), label = "middle")
    val animatedPreview = layout.preview + (layout.middle - animatedMiddle)
    Column(Modifier.fillMaxSize()) {
        // ---- Bar atas (CapCut): X kiri, resolusi + Export kanan ----
        Row(Modifier.fillMaxWidth().height(layout.top.dp).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (clips.isEmpty()) status = "Belum ada proyek." else showClear = true }) {
                Text("✕", color = TextMain, fontSize = 20.sp)
            }
            Spacer(Modifier.weight(1f))
            // Pilihan resolusi ekspor (ketuk untuk ganti)
            Box(Modifier.clip(RoundedCornerShape(50)).background(Panel2)
                .clickable { showExport = true }
                .padding(horizontal = 14.dp, vertical = 8.dp)) {
                Text(if (exportHeight == 2160) "4K" else "${exportHeight}P",
                    color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(8.dp))
            Button(enabled = clips.isNotEmpty() && !exporting, onClick = { startExport() },
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
                shape = RoundedCornerShape(50)) {
                Text(if (exporting) "Mengekspor…" else "Export", fontWeight = FontWeight.Bold)
            }
        }

        // ---- Pratinjau besar ----
        Box(Modifier.fillMaxWidth().height(animatedPreview.dp).background(Color.Black), Alignment.Center) {
            if (clips.isEmpty()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(76.dp).clip(CircleShape).background(Panel2)
                        .clickable { pickMedia.launch(MediaImportLogic.PICKER_TYPES) },
                        Alignment.Center) { Text("+", color = AccentText, fontSize = 40.sp) }
                    Spacer(Modifier.height(12.dp))
                    Text("Mulai proyek baru", color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Ketuk + untuk tambah video atau foto", color = TextDim, fontSize = 14.sp)
                    // Status WAJIB tampil juga saat timeline kosong: dulu pesan
                    // impor gagal hanya ada di cabang klip tidak kosong, jadi
                    // video pertama yang gagal terbaca hilang tanpa kabar.
                    if (status.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        Text(status, color = AccentText, fontSize = 13.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 28.dp)
                                .background(Panel2, RoundedCornerShape(8.dp))
                                .clickable { status = "" }
                                .padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                }
            } else {
                val canvasMod = if (canvasRatio > 0f)
                    Modifier.fillMaxHeight().aspectRatio(canvasRatio)
                        .border(1.dp, Color(0xFF333333))
                    else Modifier.fillMaxSize()
                Box(canvasMod, Alignment.Center) {
                    AndroidView(factory = { PlayerView(it).apply {
                        this.player = player; useController = false
                        setShutterBackgroundColor(AColor.BLACK)
                        resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                    } }, update = { view ->
                        if (view.player !== player) view.player = player
                        view.resizeMode = if (canvasRatio > 0f)
                            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        else androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }, modifier = Modifier.fillMaxSize())
                }
                if (fadeAlpha > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = fadeAlpha)))
                if (text.isNotBlank()) {
                    val align = when (textPos) { 0 -> Alignment.TopCenter; 1 -> Alignment.Center; else -> Alignment.BottomCenter }
                    Text(text, color = Color(textColors[textColorIdx]), fontSize = textSize.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(align).padding(16.dp)
                            .border(1.dp, Color.White.copy(alpha = 0.8f))
                            .padding(horizontal = 10.dp, vertical = 4.dp))
                }
                if (status.isNotEmpty()) {
                    Text(status, color = AccentText, fontSize = 13.sp,
                        modifier = Modifier.align(Alignment.TopCenter).padding(10.dp)
                            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                            .clickable { status = "" }
                            .padding(horizontal = 10.dp, vertical = 5.dp))
                }
                if (exporting) {
                    LinearProgressIndicator(progress = { progress / 100f },
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                        color = Accent)
                }
                if (activeSubtitle != null) {
                    // Karaoke: kata aktif kuning, sisanya putih (sama
                    // seperti hasil ekspor, lihat Exporter.subtitleBitmap).
                    val words = activeSubtitle.text.split(" ")
                    val annotated = buildAnnotatedString {
                        words.forEachIndexed { i, w ->
                            if (i > 0) append(" ")
                            withStyle(SpanStyle(
                                color = if (i == activeSubtitle.highlightWord)
                                    Color.Yellow else Color.White)) { append(w) }
                        }
                    }
                    Text(annotated, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp)
                            .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 2.dp))
                }
            }
        }

        // ---- Baris kontrol ramping bawah pratinjau (studi CapCut) ----
        Box(Modifier.fillMaxWidth().height(layout.control.dp).padding(horizontal = 12.dp)) {
            Text("${Timeline.format(playheadMs)} / ${Timeline.format(totalMs)}",
                color = TextDim, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.CenterStart))
            IconButton(enabled = clips.isNotEmpty(), onClick = {
                if (player.isPlaying) { player.pause(); isPlaying = false }
                else { player.play(); isPlaying = true }
            }, modifier = Modifier.align(Alignment.Center)) {
                Text(if (isPlaying) "⏸" else "▶", color = TextMain, fontSize = 22.sp)
            }
            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                val tick = historyTick
                IconButton(enabled = history.canUndo, onClick = {
                    history.undo()?.let { clips = it.clips; subtitles = it.subtitles; selected = -1; historyTick++ }
                }, modifier = Modifier.size(36.dp)) {
                    Text("↩", color = if (history.canUndo) TextMain else TextDim, fontSize = 17.sp)
                }
                IconButton(enabled = history.canRedo, onClick = {
                    history.redo()?.let { clips = it.clips; subtitles = it.subtitles; selected = -1; historyTick++ }
                }, modifier = Modifier.size(36.dp)) {
                    Text("↪", color = if (history.canRedo) TextMain else TextDim, fontSize = 17.sp)
                }
                IconButton(enabled = clips.isNotEmpty(), onClick = {
                    zoom = (zoom / 1.5f).coerceAtLeast(8f)
                    scope.launch { tlScroll.scrollTo(
                        (TimelineLayout.offsetDpForMs(clips, playheadMs, zoom) * density).toInt()) }
                }, modifier = Modifier.size(32.dp)) { Text("−", color = TextDim, fontSize = 18.sp) }
                IconButton(enabled = clips.isNotEmpty(), onClick = {
                    zoom = (zoom * 1.5f).coerceAtMost(88f)
                    scope.launch { tlScroll.scrollTo(
                        (TimelineLayout.offsetDpForMs(clips, playheadMs, zoom) * density).toInt()) }
                }, modifier = Modifier.size(32.dp)) { Text("+", color = TextDim, fontSize = 16.sp) }
                IconButton(onClick = { fullscreen = !fullscreen },
                    modifier = Modifier.size(36.dp)) {
                    Text(if (fullscreen) "⤡" else "⛶", color = TextMain, fontSize = 16.sp)
                }
            }
        }

        if (!fullscreen) {
            AnimatedContent(targetState = panelVisible, transitionSpec = {
                (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 6 })
                    .togetherWith(fadeOut(tween(120)))
            }, label = "panel") { showPanel ->
            if (!showPanel) {
            // ---- Timeline strip tipis: playhead tetap di tengah, timeline bergerak ----
            LaunchedEffect(playheadMs, isPlaying, zoom) {
                if (isPlaying && !scrubbing && clips.isNotEmpty()) {
                    tlScroll.scrollTo(
                        (TimelineLayout.offsetDpForMs(clips, playheadMs, zoom) * density).toInt())
                }
            }
            Box(Modifier.fillMaxWidth().height(animatedMiddle.dp).background(Panel).padding(vertical = 6.dp)
                .onSizeChanged { timelineViewportPx = it.width }
                .pointerInput(Unit) {
                    // Ketuk area kosong timeline = kembali ke toolbar utama
                    detectTapGestures { selected = -1; clipTool = "" }
                }) {
                if (clips.isEmpty()) {
                    Text("Timeline kosong — tambah video/foto dulu.",
                        color = TextDim, fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp))
                } else {
                    val totalWidth = TimelineLayout.totalWidthDp(clips, zoom)
                    val padDp = if (timelineViewportPx > 0) timelineViewportPx / density / 2f else 180f
                    Box(Modifier.horizontalScroll(tlScroll).padding(horizontal = padDp.dp)) {
                        Box(Modifier.width((totalWidth + 72).dp)) {
                            Column {
                                // Penggaris waktu (ketuk = seek)
                                Box(Modifier.fillMaxWidth().height(14.dp)
                                    .pointerInput(clips) {
                                        detectTapGestures { offset ->
                                            selected = -1; clipTool = ""
                                            seekGlobal(TimelineLayout.msForOffsetDp(clips, offset.x / density, zoom))
                                        }
                                    }) {
                                    TimelineLayout.rulerTicks(clips, dpPerSecond = zoom).forEach { (t, x) ->
                                        Text(Timeline.format(t), color = TextDim, fontSize = 10.sp,
                                            modifier = Modifier.offset(x = x.dp))
                                    }
                                }
                                // Trek video
                                Row(horizontalArrangement = Arrangement.spacedBy(TimelineLayout.CLIP_GAP_DP.dp)) {
                                    clips.forEachIndexed { i, clip ->
                                        val w = TimelineLayout.clipWidthDp(clip.effectiveMs, zoom)
                                        val key = clip.uri + "@" + (clip.trimStartMs / 1000) + "-" + (clip.trimEndMs / 1000)
                                        Box(Modifier.width(w.dp).height(56.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Panel2)
                                            .then(if (i == selected)
                                                Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp))
                                                else Modifier)
                                            .pointerInput(i, clips) {
                                                detectTapGestures { offset ->
                                                    val offsets = Timeline.startOffsetsMs(clips)
                                                    val frac = (offset.x / (w * density)).coerceIn(0f, 1f)
                                                    seekGlobal(offsets[i] + (frac * clip.effectiveMs).toLong(), select = true)
                                                }
                                            }) {
                                            val frames = thumbCache[key].orEmpty()
                                            if (frames.isNotEmpty()) {
                                                // Filmstrip frame asli tersebar di klip (CapCut)
                                                Row(Modifier.fillMaxSize()) {
                                                    val tiles = (w / 36f).toInt().coerceIn(1, 18)
                                                    repeat(tiles) { t ->
                                                        val bmp = frames[t * frames.size / tiles]
                                                        Image(bmp.asImageBitmap(), contentDescription = null,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.width(36.dp).fillMaxHeight())
                                                    }
                                                }
                                            } else {
                                                Text(if (clip.isImage) "🖼" else "▶",
                                                    color = TextDim, fontSize = 20.sp,
                                                    modifier = Modifier.align(Alignment.Center))
                                            }
                                            Box(Modifier.align(Alignment.TopStart)
                                                .background(Color.Black.copy(alpha = 0.45f))
                                                .padding(horizontal = 4.dp, vertical = 1.dp)) {
                                                Text("${clip.name} · ${Timeline.format(clip.effectiveMs)}",
                                                    color = Color.White, fontSize = 9.sp, maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis)
                                            }
                                            if (i == selected) {
                                                // Handle trim kiri/kanan (tarik)
                                                Box(Modifier.align(Alignment.CenterStart).width(20.dp).fillMaxHeight()
                                                    .background(Color.White.copy(alpha = 0.92f))
                                                    .pointerInput(i, "start") {
                                                        detectHorizontalDragGestures { change, drag ->
                                                            change.consume()
                                                            val cur = clipsLatest.value.getOrNull(i)
                                                                ?: return@detectHorizontalDragGestures
                                                            val d = TimelineLayout.trimDeltaMs(cur, drag / density, zoom)
                                                            updateClip(i, Timeline.trim(cur, cur.trimStartMs + d, cur.trimEndMs))
                                                        }
                                                    }, Alignment.Center) {
                                                    Text("‹", color = Color.Black, fontWeight = FontWeight.Bold) // handle putih replica
                                                }
                                                Box(Modifier.align(Alignment.CenterEnd).width(20.dp).fillMaxHeight()
                                                    .background(Color.White.copy(alpha = 0.92f))
                                                    .pointerInput(i, "end") {
                                                        detectHorizontalDragGestures { change, drag ->
                                                            change.consume()
                                                            val cur = clipsLatest.value.getOrNull(i)
                                                                ?: return@detectHorizontalDragGestures
                                                            val d = TimelineLayout.trimDeltaMs(cur, drag / density, zoom)
                                                            updateClip(i, Timeline.trim(cur, cur.trimStartMs, cur.trimEndMs + d))
                                                        }
                                                    }, Alignment.Center) {
                                                    Text("›", color = Color.Black, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                    // Tombol tambah klip di ujung trek
                                    Box(Modifier.width(44.dp).height(56.dp).clip(RoundedCornerShape(6.dp))
                                        .background(Panel2)
                                        .clickable { pickMedia.launch(MediaImportLogic.PICKER_TYPES) },
                                        Alignment.Center) { Text("+", color = AccentText, fontSize = 28.sp) }
                                }
                                // Trek musik: strip waveform teal (studi CapCut)
                                if (musicName.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    Box(Modifier.width(totalWidth.dp).height(20.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFF0F3D3A))
                                        .clickable { selected = -1; tool = Tool.AUDIO; panelOpen = true },
                                        Alignment.CenterStart) {
                                        Row(Modifier.fillMaxSize().padding(horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                            val bars = (totalWidth / 5f).toInt().coerceIn(4, 120)
                                            repeat(bars) { b ->
                                                val h = 4 + ((b * 37) % 13)
                                                Box(Modifier.width(2.dp).height(h.dp)
                                                    .background(Color(0xFF2DD4BF)))
                                            }
                                        }
                                        Text("♪ $musicName", color = Color.White, fontSize = 10.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 6.dp)
                                                .background(Color.Black.copy(alpha = 0.45f))
                                                .padding(horizontal = 4.dp))
                                    }
                                }
                                // Trek subtitle
                                if (subtitles.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    Box(Modifier.width(totalWidth.dp).height(20.dp)) {
                                        subtitles.forEach { sub ->
                                            val x = TimelineLayout.offsetDpForMs(clips, sub.startMs, zoom)
                                            val wSub = (TimelineLayout.offsetDpForMs(clips, sub.endMs, zoom) - x)
                                                .coerceAtLeast(36f)
                                            Box(Modifier.offset(x = x.dp).width(wSub.dp).height(20.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Warning)
                                                .clickable { selected = -1; seekGlobal(sub.startMs); tool = Tool.TEKS; panelOpen = true }
                                                .padding(horizontal = 6.dp), Alignment.CenterStart) {
                                                Text(sub.text, color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 11.sp,
                                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            }
                            // Ikon transisi di sambungan antar klip (replica IkonTransisi):
                            // ketuk = pilih klip kiri + buka panel Transisi.
                            if (clips.size > 1) {
                                val offs = Timeline.startOffsetsMs(clips)
                                for (i in 0 until clips.lastIndex) {
                                    val bx = TimelineLayout.offsetDpForMs(clips, offs[i + 1], zoom)
                                    val hasFade = clips[i].fadeOut || clips[i + 1].fadeIn
                                    Box(Modifier.offset(x = (bx - 11).dp, y = 36.dp)
                                        .size(22.dp).clip(RoundedCornerShape(4.dp))
                                        .background(Color.White)
                                        .then(if (hasFade) Modifier.border(2.dp, Accent, RoundedCornerShape(4.dp)) else Modifier)
                                        .clickable { selected = i; clipTool = "fade"; panelOpen = true },
                                        Alignment.Center) {
                                        Text("⇄", color = Color.Black, fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            // (playhead digambar tetap di tengah, di luar konten scroll)
                        }
                    }
                }
                if (clips.isNotEmpty()) {
                    // Garis playhead putih tipis TETAP DI TENGAH (CapCut)
                    Box(Modifier.align(Alignment.TopCenter).width(2.dp).fillMaxHeight()
                        .background(Color.White))
                    Text("▼", color = Color.White, fontSize = 11.sp,
                        modifier = Modifier.align(Alignment.TopCenter))
                }
            }

            } // !panelVisible (panel alat menggantikan area timeline)

            // ---- Panel alat (bottom sheet replica: header 48dp, judul tengah, ✓ kanan) ----
            if (showPanel) {
            Column(Modifier.fillMaxWidth().height(animatedMiddle.dp).background(Panel)) {
            Row(Modifier.fillMaxWidth().height(48.dp)
                .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(40.dp))
                Text(when {
                        selClip != null && clipTool.isNotEmpty() -> when (clipTool) {
                            "speed" -> "Kecepatan"; "volume" -> "Volume"; "filter" -> "Filter"
                            "fade" -> "Transisi fade"; "trim" -> "Trim & urutan"; else -> "Klip"
                        }
                        else -> tool.label
                    }, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                IconButton(onClick = { panelOpen = false }) {
                    Text("✓", color = AccentText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
            }
            Column(Modifier.fillMaxWidth().weight(1f)
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp)) {
                if (selClip != null && clipTool.isNotEmpty()) {
                    // ---- Panel alat klip terpilih ----
                    PanelTitle("Klip ${selected + 1}: ${selClip.name}")
                    when (clipTool) {
                        "speed" -> {
                            Text("Kecepatan", color = TextDim, fontSize = 13.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Timeline.SPEEDS.forEach { sp ->
                                    ChoiceChip(selClip.speed == sp, "${sp}x") {
                                        updateClip(selected, selClip.copy(speed = sp))
                                    }
                                }
                            }
                        }
                        "volume" -> {
                            if (selClip.isImage) Hint("Foto tidak punya suara.")
                            else Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Volume klip ${(selClip.volume * 100).toInt()}%",
                                    color = TextMain, fontSize = 13.sp)
                                Slider(selClip.volume, { v ->
                                    updateClip(selected, selClip.copy(volume = Timeline.clampVolume(v)))
                                }, valueRange = 0f..1.5f, modifier = Modifier.weight(1f))
                            }
                        }
                        "filter" -> {
                            Row(Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                FilterPreset.entries.forEach { f ->
                                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.clickable {
                                            updateClip(selected, selClip.copy(filter = f))
                                        }) {
                                        Box(Modifier.size(72.dp).clip(RoundedCornerShape(10.dp))
                                            .background(filterSwatch(f))
                                            .then(if (selClip.filter == f)
                                                Modifier.border(2.dp, Accent, RoundedCornerShape(10.dp))
                                                else Modifier))
                                        Text((if (selClip.filter == f) "✓ " else "") + f.label,
                                            color = if (selClip.filter == f) AccentText else TextDim,
                                            fontSize = 12.sp)
                                    }
                                }
                            }
                            Hint("Filter terlihat di pratinjau dan terbakar di ekspor.")
                        }
                        "fade" -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ChoiceChip(selClip.fadeIn, "Fade masuk") {
                                    updateClip(selected, selClip.copy(fadeIn = !selClip.fadeIn))
                                }
                                ChoiceChip(selClip.fadeOut, "Fade keluar") {
                                    updateClip(selected, selClip.copy(fadeOut = !selClip.fadeOut))
                                }
                            }
                            Hint("Fade 0,5 detik ke/dari hitam. Transisi antar klip: " +
                                "fade keluar klip ini + fade masuk klip berikutnya.")
                        }
                        "trim" -> {
                            Text("Seret handle putih di ujung klip, atau geser slider.",
                                color = TextDim, fontSize = 12.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Awal ${Timeline.format(selClip.trimStartMs)}",
                                    color = TextMain, fontSize = 12.sp)
                                Slider(selClip.trimStartMs.toFloat(), { v ->
                                    updateClip(selected, Timeline.trim(selClip, v.toLong(), selClip.trimEndMs))
                                }, valueRange = 0f..selClip.sourceDurationMs.toFloat(),
                                    modifier = Modifier.weight(1f))
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Akhir ${Timeline.format(selClip.trimEndMs)}",
                                    color = TextMain, fontSize = 12.sp)
                                Slider(selClip.trimEndMs.toFloat(), { v ->
                                    updateClip(selected, Timeline.trim(selClip, selClip.trimStartMs, v.toLong()))
                                }, valueRange = 0f..selClip.sourceDurationMs.toFloat(),
                                    modifier = Modifier.weight(1f))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ActionBtn("← Geser urutan") {
                                    clips = Timeline.move(clips, selected, selected - 1)
                                    selected = (selected - 1).coerceAtLeast(0)
                                }
                                ActionBtn("Geser urutan →") {
                                    clips = Timeline.move(clips, selected, selected + 1)
                                    selected = (selected + 1).coerceAtMost(clips.lastIndex)
                                }
                            }
                        }
                    }
                } else when (tool) {
                    Tool.EDIT -> {
                        PanelTitle("Edit")
                        Hint("Ketuk klip di timeline — toolbar berubah jadi alat klip " +
                            "(Bagi, Kecepatan, Volume, Duplikat, Hapus, Filter, Fade). " +
                            "Geser timeline untuk memindahkan playhead di tengah.")
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionBtn("✂ Bagi di playhead") { splitAtPlayhead() }
                            ActionBtn("+ Video/Foto") { pickMedia.launch(MediaImportLogic.PICKER_TYPES) }
                        }
                    }
                    Tool.AUDIO -> {
                        PanelTitle("Audio")
                        ActionBtn(if (musicName.isEmpty()) "♪ Tambah musik" else "♪ Ganti musik") {
                            pickMusic.launch(arrayOf("audio/*"))
                        }
                        if (musicName.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(musicName, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Volume ${(musicVolume * 100).toInt()}%", color = TextMain, fontSize = 13.sp)
                                Slider(musicVolume, { musicVolume = it }, valueRange = 0f..1.5f,
                                    modifier = Modifier.weight(1f))
                            }
                            ActionBtn("Hapus musik") { musicUri = null; musicName = "" }
                        } else Hint("Musik latar mengulang sampai video selesai, treknya hijau di timeline.")
                    }
                    Tool.TEKS -> {
                        PanelTitle("Teks subtitle")
                        OutlinedTextField(subtitleText, { subtitleText = it },
                            label = { Text("Teks subtitle / naskah karaoke") },
                            minLines = 3, maxLines = 6,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                                focusedLabelColor = AccentText, unfocusedLabelColor = TextDim,
                                focusedBorderColor = Accent, unfocusedBorderColor = TextDim))
                        Spacer(Modifier.height(6.dp))
                        ActionBtn("+ Subtitle di playhead (2 detik)") {
                            if (clips.isNotEmpty() && subtitleText.isNotBlank()) {
                                val start = playheadMs
                                subtitles = (subtitles + Subtitle(System.currentTimeMillis(),
                                    subtitleText.trim(), start, start + 2_000)).sortedBy { it.startMs }
                                subtitleText = ""
                                status = "Subtitle ditambah di ${Timeline.format(start)} (2 detik)."
                            } else status = "Isi teks subtitle dan tambah klip dulu."
                        }
                        Spacer(Modifier.height(6.dp))
                        ActionBtn("✨ Buat subtitle karaoke dari naskah") {
                            when {
                                clips.isEmpty() ->
                                    status = "Tambah klip dulu, baru buat subtitle karaoke."
                                subtitleText.isBlank() ->
                                    status = "Tempel naskah narasinya dulu di kotak teks."
                                else -> {
                                    // Dari playhead sampai akhir timeline;
                                    // playhead terlalu dekat akhir = dari awal.
                                    var start = playheadMs
                                    if (totalMs - start < 2_000) start = 0
                                    val built = Karaoke.build(subtitleText, start,
                                        totalMs, System.currentTimeMillis())
                                    if (built.isEmpty()) {
                                        status = "Naskahnya kosong atau timeline terlalu pendek."
                                    } else {
                                        subtitles = (subtitles.filter { it.endMs <= start } +
                                            built).sortedBy { it.startMs }
                                        status = "Subtitle karaoke jadi: ${built.size} kata, " +
                                            "${Timeline.format(start)}–${Timeline.format(totalMs)}. " +
                                            "Kata yang sedang dibaca kuning."
                                    }
                                }
                            }
                        }
                        Hint("Tempel naskah narasi utuh, geser playhead ke awal suara, " +
                            "lalu ketuk tombol karaoke. Waktu tiap kata dibagi otomatis " +
                            "sampai akhir video.")
                        // Daftar menampilkan awal frasa saja, bukan tiap
                        // kata karaoke; Hapus menghapus satu frasa utuh.
                        subtitles.filter { it.highlightWord <= 0 }.forEach { sub ->
                            Row(Modifier.fillMaxWidth().clickable { seekGlobal(sub.startMs) }
                                .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("${Timeline.format(sub.startMs)}  ${sub.text}" +
                                    if (sub.highlightWord == 0) " 🎤" else "",
                                    color = TextMain, modifier = Modifier.weight(1f), maxLines = 2)
                                ActionBtn("Hapus") {
                                    subtitles = if (sub.highlightWord == 0) {
                                        val wordCount = sub.text.split(" ").size
                                        val phraseIds = (sub.id until sub.id + wordCount).toSet()
                                        subtitles.filter { it.id !in phraseIds }
                                    } else subtitles.filter { it.id != sub.id }
                                }
                            }
                        }
                    }
                    Tool.OVERLAY -> {
                        PanelTitle("Overlay teks")
                        OutlinedTextField(text, { text = it },
                            label = { Text("Teks overlay (seluruh video)") },
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                                focusedLabelColor = AccentText, unfocusedLabelColor = TextDim,
                                focusedBorderColor = Accent, unfocusedBorderColor = TextDim))
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Ukuran", color = TextMain, fontSize = 13.sp)
                            Slider(textSize, { textSize = it }, valueRange = 14f..56f,
                                modifier = Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Atas", "Tengah", "Bawah").forEachIndexed { i, label ->
                                ChoiceChip(textPos == i, label) { textPos = i }
                            }
                            ActionBtn("Warna") { textColorIdx = (textColorIdx + 1) % textColors.size }
                        }
                    }
                    Tool.FILTER -> {
                        PanelTitle("Filter")
                        Hint("Ketuk klip di timeline dulu, lalu Filter di toolbar klip.")
                    }
                    Tool.RASIO -> {
                        PanelTitle("Rasio kanvas")
                        Row(Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0f to "Original", 9f/16f to "9:16", 16f/9f to "16:9",
                                1f to "1:1", 4f/5f to "4:5").forEach { (r, label) ->
                                ChoiceChip(canvasRatio == r, label) { canvasRatio = r }
                            }
                        }
                        Hint("Bingkai kanvas di pratinjau berubah dan hasil ekspor mengikuti rasio ini (video di-crop mengisi bingkai).")
                    }
                    Tool.TRANSISI -> {
                        PanelTitle("Transisi")
                        Hint("Ketuk kotak putih kecil di antara dua klip untuk fade transisi.")
                    }
                    Tool.TAMBAH -> {
                        PanelTitle("Tambah")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionBtn("+ Video/Foto") { pickMedia.launch(MediaImportLogic.PICKER_TYPES) }
                            ActionBtn("♪ Musik") { pickMusic.launch(arrayOf("audio/*")) }
                        }
                        Hint("Klip baru ditambah di ujung timeline, atau ketuk + di ujung trek.")
                    }
                }
            }
            }
            } // panelOpen
            } // AnimatedContent panel/timeline

            // ---- Toolbar bawah kontekstual (CapCut) ----
            // Klip terpilih -> alat klip + panah kembali; kosong -> toolbar utama.
            AnimatedContent(targetState = selClip != null, transitionSpec = {
                (fadeIn(tween(180)) + slideInHorizontally(tween(180)) { it / 8 })
                    .togetherWith(fadeOut(tween(120)))
            }, label = "toolbar") { clipMode ->
            Row(Modifier.fillMaxWidth().height(layout.toolbar.dp).background(Bg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (clipMode && selClip != null) {
                    ToolBtn("←", "Kembali", false) {
                        selected = -1; clipTool = ""; panelOpen = false
                    }
                    ToolBtn("✂", "Bagi", false) { splitAtPlayhead() }
                    ToolBtn("◔", "Kecepatan", clipTool == "speed") {
                        clipTool = "speed"; panelOpen = true
                    }
                    ToolBtn("🔊", "Volume", clipTool == "volume") {
                        clipTool = "volume"; panelOpen = true
                    }
                    ToolBtn("⧉", "Duplikat", false) {
                        clips = Timeline.duplicate(clips, selected)
                        status = "Klip diduplikat."
                    }
                    ToolBtn("🗑", "Hapus", false) {
                        clips = clips.filterIndexed { j, _ -> j != selected }
                        selected = -1; clipTool = ""; panelOpen = false
                        status = "Klip dihapus."
                    }
                    ToolBtn("◐", "Filter", clipTool == "filter") {
                        clipTool = "filter"; panelOpen = true
                    }
                    ToolBtn("⇄", "Fade", clipTool == "fade") {
                        clipTool = "fade"; panelOpen = true
                    }
                    ToolBtn("↔", "Trim", clipTool == "trim") {
                        clipTool = "trim"; panelOpen = true
                    }
                } else {
                    Tool.entries.forEach { t ->
                        ToolBtn(t.icon, t.label, tool == t && panelOpen) {
                            tool = t; panelOpen = true
                        }
                    }
                }
            }
            } // AnimatedContent toolbar
        }
    }
    } // BoxWithConstraints

    if (showClear) {
        AlertDialog(onDismissRequest = { showClear = false },
            containerColor = Panel, titleContentColor = TextMain, textContentColor = TextDim,
            title = { Text("Tutup proyek?") },
            text = { Text("Semua klip, subtitle, dan musik di timeline akan dikosongkan.") },
            confirmButton = {
                Button(onClick = {
                    clips = emptyList(); subtitles = emptyList(); selected = -1
                    musicUri = null; musicName = ""; text = ""; playheadMs = 0
                    // Kosongkan juga simpanan otomatisnya saat itu juga,
                    // jangan sampai proyek lama muncul lagi.
                    ProjectStore.save(ctx, ProjectData(
                        exportHeight = exportHeight, canvasRatio = canvasRatio))
                    player.stop(); player.clearMediaItems(); showClear = false
                    status = "Proyek dikosongkan."
                }, colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White)) {
                    Text("Kosongkan")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showClear = false }) { Text("Batal", color = TextMain) }
            })
    }

    if (showExport) {
        AlertDialog(onDismissRequest = { showExport = false },
            containerColor = Panel, titleContentColor = TextMain, textContentColor = TextDim,
            title = { Text("Resolusi ekspor") },
            text = {
                Column {
                    Text("Durasi ${Timeline.format(totalMs)} · hasil tersimpan ke folder Download. " +
                        "Pilih resolusi, lalu ketuk Export di kanan atas.", color = TextDim)
                    Spacer(Modifier.height(12.dp))
                    listOf(720 to "720P — cepat", 1080 to "1080P — jernih",
                        2160 to "4K — tergantung HP").forEach { (h, label) ->
                        Button(onClick = { exportHeight = h; showExport = false },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (exportHeight == h) Accent else Panel2,
                                contentColor = Color.White)) {
                            Text((if (exportHeight == h) "✓ " else "") + label)
                        }
                    }
                    if (exporting) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth(), color = Accent)
                        Text("Mengekspor… $progress%", color = TextMain)
                    }
                }
            },
            confirmButton = {
                OutlinedButton(onClick = { showExport = false }) {
                    Text("Tutup", color = TextMain)
                }
            })
    }
}

@Composable
private fun ToolBtn(icon: String, label: String, active: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(60.dp).clip(RoundedCornerShape(8.dp))
            .background(if (active) Panel2 else Color.Transparent)
            .clickable { onClick() }.padding(vertical = 4.dp)) {
        Text(icon, color = if (active) Color(0xFFF59E0B) else Color(0xFFB0B0B0), fontSize = 19.sp)
        Text(label, color = if (active) Color.White else Color(0xFF8A8A8A), fontSize = 10.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PanelTitle(title: String) {
    Text(title, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun Hint(text: String) {
    Spacer(Modifier.height(6.dp))
    Text(text, color = TextDim, fontSize = 12.sp)
}

@Composable
private fun ActionBtn(label: String, onClick: () -> Unit) {
    Button(onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = Panel2, contentColor = TextMain),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
        Text(label, fontSize = 14.sp)
    }
}

@Composable
private fun ChoiceChip(active: Boolean, label: String, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(50))
        .background(if (active) Accent else Panel2)
        .clickable { onClick() }
        .padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(label, color = if (active) Color.White else TextMain, fontSize = 14.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
    }
}

private fun filterSwatch(f: FilterPreset): Color = when (f) {
    FilterPreset.NORMAL -> Color(0xFF4A90D9)
    FilterPreset.CERAH -> Color(0xFFF2D38A)
    FilterPreset.KONTRAS -> Color(0xFF7A4FD0)
    FilterPreset.HANGAT -> Color(0xFFE07B39)
    FilterPreset.DINGIN -> Color(0xFF39B5E0)
    FilterPreset.HITAM_PUTIH -> Color(0xFF8A8A8A)
    FilterPreset.VIVID -> Color(0xFF2ECC71)
}
