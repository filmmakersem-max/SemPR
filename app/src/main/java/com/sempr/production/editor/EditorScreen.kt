package com.sempr.production.editor

import android.graphics.Paint
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FilterVintage
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.ui.PlayerView
import com.sempr.production.camera.FileInspector
import com.sempr.production.camera.FileReport
import com.sempr.production.media.Gallery
import com.sempr.production.ui.SemChip
import com.sempr.production.ui.theme.SemColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Sheet(val title: String) { FILTERS("Фильтры и LUT"), ADJUST("Коррекция"), FORMAT("Формат кадра"), EXPORT("Экспорт") }

private enum class Aspect(val title: String, val ratio: Float) {
    ORIGINAL("Исходный", 0f), A916("9:16", 9f / 16f), A169("16:9", 16f / 9f), A11("1:1", 1f),
    A45("4:5", 0.8f), A239("2.39:1", 2.39f), A185("1.85:1", 1.85f),
}

private enum class ExportState { IDLE, RUNNING, DONE, FAILED }

private fun even(v: Float) = ((v / 2f).roundToInt() * 2).coerceAtLeast(2)

@Composable
fun EditorScreen(startOnColor: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val landscape = config.screenWidthDp > config.screenHeightDp

    val clips = remember { mutableStateListOf<Clip>() }
    val undoStack = remember { ArrayList<List<Clip>>() }
    val redoStack = remember { ArrayList<List<Clip>>() }
    var historyTick by remember { mutableLongStateOf(0L) }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var sheet by remember { mutableStateOf(if (startOnColor) Sheet.FILTERS else null) }
    var grade by remember { mutableStateOf(Grade()) }
    var aspect by remember { mutableStateOf(Aspect.ORIGINAL) }
    var compare by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var globalPos by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var nextId by remember { mutableLongStateOf(1L) }
    var dpPerSec by remember { mutableFloatStateOf(56f) }
    var previewEffectsOn by remember { mutableStateOf(false) }
    var previewEffectsFailed by remember { mutableStateOf(false) }
    var lutFiles by remember { mutableStateOf(LutStore.list(context)) }

    // Экспорт
    var resShort by remember { mutableStateOf(1080) }
    var fpsOut by remember { mutableStateOf(0) }
    var keepHdr by remember { mutableStateOf(true) }
    var hevc by remember { mutableStateOf(true) }
    var exportState by remember { mutableStateOf(ExportState.IDLE) }
    var progress by remember { mutableFloatStateOf(0f) }
    var report by remember { mutableStateOf<FileReport?>(null) }
    var exportError by remember { mutableStateOf<String?>(null) }
    var transformer by remember { mutableStateOf<Transformer?>(null) }

    val selected = clips.firstOrNull { it.id == selectedId }
    val total = clips.sumOf { it.lengthMs }
    val anyHdr = clips.any { it.isHdr }

    fun snapshot() {
        undoStack += clips.toList()
        if (undoStack.size > 50) undoStack.removeAt(0)
        redoStack.clear()
        historyTick++
    }

    val player = remember { ExoPlayer.Builder(context).build() }

    fun mediaItem(c: Clip): MediaItem = MediaItem.Builder()
        .setUri(c.uri)
        .setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.startMs).setEndPositionMs(c.endMs).build(),
        )
        .build()

    fun outputSize(short: Int): Pair<Int, Int> {
        val first = clips.firstOrNull() ?: return 1920 to 1080
        val a = if (aspect.ratio > 0f) aspect.ratio else first.width.toFloat() / first.height.coerceAtLeast(1)
        val s = if (short <= 0) minOf(first.width, first.height) else short
        return if (a >= 1f) even(s * a) to even(s.toFloat()) else even(s.toFloat()) to even(s / a)
    }

    fun previewEffects(): List<Effect> {
        val list = mutableListOf<Effect>()
        val idx = player.currentMediaItemIndex
        clips.getOrNull(idx)?.let { list += it.effects() }
        if (!compare) list += grade.effects()
        if (aspect != Aspect.ORIGINAL) {
            val (w, h) = outputSize(720)
            list += Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
        }
        return list
    }

    fun applyPreviewEffects() {
        if (previewEffectsFailed) return
        val fx = previewEffects()
        if (fx.isEmpty() && !previewEffectsOn) return
        runCatching { player.setVideoEffects(fx) }
            .onSuccess { previewEffectsOn = true }
            .onFailure { previewEffectsFailed = true; message = "Превью без эффектов: ${it.message}" }
    }

    fun rebuildPlayer(seekMs: Long = globalPos) {
        if (clips.isEmpty()) { player.clearMediaItems(); return }
        var t = seekMs.coerceIn(0, (clips.sumOf { it.lengthMs } - 1).coerceAtLeast(0))
        var idx = 0
        while (idx < clips.lastIndex && t >= clips[idx].lengthMs) { t -= clips[idx].lengthMs; idx++ }
        player.setMediaItems(clips.map { mediaItem(it) }, idx, t)
        player.prepare()
        applyPreviewEffects()
    }

    fun seekGlobal(ms: Long) {
        if (clips.isEmpty()) return
        var t = ms.coerceIn(0, (total - 1).coerceAtLeast(0))
        var idx = 0
        while (idx < clips.lastIndex && t >= clips[idx].lengthMs) { t -= clips[idx].lengthMs; idx++ }
        player.seekTo(idx, t)
        globalPos = ms
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack += clips.toList()
        val prev = undoStack.removeAt(undoStack.lastIndex)
        clips.clear(); clips.addAll(prev)
        historyTick++
        rebuildPlayer()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack += clips.toList()
        val next = redoStack.removeAt(redoStack.lastIndex)
        clips.clear(); clips.addAll(next)
        historyTick++
        rebuildPlayer()
    }

    DisposableEffect(Unit) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(p: Boolean) { isPlaying = p }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { applyPreviewEffects() }
            override fun onPlayerError(error: PlaybackException) {
                if (previewEffectsOn && !previewEffectsFailed) {
                    previewEffectsFailed = true
                    message = "Этот эффект не работает в превью для данного видео (часто HDR). На экспорте он будет применён в SDR."
                    runCatching { player.setVideoEffects(emptyList()) }
                    player.prepare()
                } else {
                    message = "Ошибка воспроизведения: ${error.errorCodeName}"
                }
            }
        }
        player.addListener(l)
        onDispose {
            player.removeListener(l)
            player.release()
            transformer?.cancel()
        }
    }

    LaunchedEffect(grade, compare, aspect) { applyPreviewEffects() }

    // ---- Таймлайн и позиция ----
    val scroll = rememberScrollState()
    val pxPerSec = with(density) { dpPerSec.dp.toPx() }
    var userDragging by remember { mutableStateOf(false) }

    LaunchedEffect(scroll) {
        scroll.interactionSource.interactions.collect { i ->
            when (i) {
                is DragInteraction.Start -> { userDragging = true; player.pause() }
                is DragInteraction.Stop, is DragInteraction.Cancel -> userDragging = false
            }
        }
    }
    LaunchedEffect(scroll, pxPerSec) {
        snapshotFlow { scroll.value }.collect { v ->
            if (!player.isPlaying && clips.isNotEmpty()) {
                val t = (v / pxPerSec * 1000f).toLong()
                if (abs(t - globalPos) > 20) seekGlobal(t)
            }
        }
    }
    LaunchedEffect(pxPerSec) {
        while (true) {
            if (clips.isNotEmpty()) {
                val idx = player.currentMediaItemIndex.coerceIn(0, clips.lastIndex)
                var before = 0L
                for (i in 0 until idx) before += clips[i].lengthMs
                val pos = before + player.currentPosition
                if (player.isPlaying) {
                    globalPos = pos
                    val target = (pos / 1000f * pxPerSec).roundToInt()
                    if (!userDragging) scroll.scrollTo(target)
                }
            }
            val t = transformer
            if (t != null) {
                val h = ProgressHolder()
                if (t.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) progress = h.progress / 100f
            }
            delay(50)
        }
    }

    // ---- Импорт ----
    val pickVideos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        loading = true
        scope.launch {
            val base = nextId
            nextId += uris.size
            val loaded = withContext(Dispatchers.IO) { uris.mapIndexedNotNull { i, u -> MediaProbe.load(context, u, base + i) } }
            snapshot()
            clips.addAll(loaded)
            loading = false
            if (loaded.size < uris.size) message = "Не удалось открыть ${uris.size - loaded.size} файл(ов)"
            rebuildPlayer()
        }
    }
    val pickLut = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val display = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val f = LutStore.import(context, uri, display)
                    f to LutStore.load(f)
                }
            }
            res.onSuccess { (f, lut) ->
                lutFiles = LutStore.list(context)
                grade = grade.copy(lutName = f.nameWithoutExtension, lutCube = lut.cube, lutStrength = 1f)
                message = "LUT «${f.nameWithoutExtension}» (${lut.size}³) добавлен в библиотеку"
            }.onFailure { message = "LUT не загружен: ${it.message}" }
        }
    }

    // ---- Экспорт ----
    fun runExport(forceSdr: Boolean) {
        if (clips.isEmpty()) return
        player.pause()
        val (w, h) = outputSize(resShort)
        val toneMap = forceSdr || !keepHdr || !anyHdr || !hevc || !grade.isNeutral
        val items = clips.map { c ->
            val fx = mutableListOf<Effect>()
            fx += c.effects()
            fx += grade.effects()
            fx += Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
            if (fpsOut > 0) fx += FrameDropEffect.createDefaultFrameDropEffect(fpsOut.toFloat())
            EditedMediaItem.Builder(mediaItem(c)).setRemoveAudio(c.muted).setEffects(Effects(emptyList(), fx)).build()
        }
        val composition = Composition.Builder(EditedMediaItemSequence(items))
            .setHdrMode(if (toneMap) Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL else Composition.HDR_MODE_KEEP_HDR)
            .experimentalSetForceAudioTrack(true)
            .build()
        val out = File(context.cacheDir, "sempr_export.mp4").also { it.delete() }
        val name = "SemPR_edit_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.mp4"
        val t = Transformer.Builder(context)
            .setVideoMimeType(if (hevc) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    transformer = null
                    progress = 1f
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) { Gallery.saveVideo(context, out, name) }
                        if (saved == null) {
                            exportState = ExportState.FAILED
                            exportError = "Файл создан, но не сохранён в галерею"
                        } else {
                            report = withContext(Dispatchers.IO) { FileInspector.inspect(context, saved, name) }
                            exportState = ExportState.DONE
                        }
                    }
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    transformer = null
                    if (!toneMap) {
                        message = "HDR-экспорт не удался (${exportException.errorCodeName}). Повторяю в SDR…"
                        runExport(forceSdr = true)
                    } else {
                        exportState = ExportState.FAILED
                        exportError = "${exportException.errorCodeName}: ${exportException.message ?: ""}"
                    }
                }
            })
            .build()
        transformer = t
        progress = 0f
        report = null
        exportError = null
        exportState = ExportState.RUNNING
        try {
            t.start(composition, out.absolutePath)
        } catch (e: Throwable) {
            transformer = null
            exportState = ExportState.FAILED
            exportError = e.message ?: e.javaClass.simpleName
        }
    }

    // ---- Действия с клипами ----
    fun clipIndexAtPlayhead(): Int {
        var acc = 0L
        clips.forEachIndexed { i, c ->
            if (globalPos < acc + c.lengthMs) return i
            acc += c.lengthMs
        }
        return clips.lastIndex
    }

    fun splitAtPlayhead() {
        val idx = clipIndexAtPlayhead()
        val c = clips.getOrNull(idx) ?: return
        var before = 0L
        for (i in 0 until idx) before += clips[i].lengthMs
        val local = globalPos - before
        if (local < 100 || local > c.lengthMs - 100) { message = "Поставьте белую линию внутрь клипа"; return }
        snapshot()
        val cut = c.startMs + local
        clips[idx] = c.copy(endMs = cut)
        clips.add(idx + 1, c.copy(id = nextId, startMs = cut))
        selectedId = nextId
        nextId++
        rebuildPlayer()
    }

    fun updateSelected(transform: (Clip) -> Clip) {
        val i = clips.indexOfFirst { it.id == selectedId }
        if (i < 0) return
        snapshot()
        clips[i] = transform(clips[i])
        rebuildPlayer()
    }

    // ---------- Блоки интерфейса ----------

    val topBar: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Close, "Закрыть", tint = SemColors.Cream, modifier = Modifier.size(40.dp).clickable(onClick = onBack).padding(8.dp))
            Spacer(Modifier.weight(1f))
            if (clips.isNotEmpty()) {
                Text(
                    "${if (resShort == 2160) "4K" else "${resShort}p"}${if (fpsOut > 0) " $fpsOut" else ""} ▾",
                    color = SemColors.Cream, fontSize = 13.sp,
                    modifier = Modifier.padding(end = 8.dp).clickable { sheet = Sheet.EXPORT; selectedId = null }.padding(8.dp),
                )
            }
            Text(
                "Экспорт", color = SemColors.Black, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.background(if (clips.isEmpty()) SemColors.Muted else SemColors.Gold, RoundedCornerShape(10.dp))
                    .clickable(enabled = clips.isNotEmpty()) { sheet = Sheet.EXPORT; selectedId = null }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }

    val previewBox: @Composable (Modifier) -> Unit = { mod ->
        Box(mod.background(Color.Black), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { ctx -> PlayerView(ctx).apply { useController = false; this.player = player } },
                modifier = Modifier.fillMaxSize(),
            )
            if (clips.isEmpty()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable { pickVideos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }.padding(20.dp),
                ) {
                    Icon(Icons.Outlined.VideoLibrary, null, tint = SemColors.Gold, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("Новый проект", color = SemColors.Cream, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("Нажмите, чтобы добавить видео", color = SemColors.Muted, fontSize = 12.sp)
                }
            }
            if (compare) {
                Text("ДО", color = SemColors.Black, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                    .background(SemColors.Gold, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
            if (loading) Text("Загрузка…", color = SemColors.Gold, modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp))
            message?.let {
                Text(it, color = SemColors.Cream, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.TopCenter).padding(8.dp)
                        .background(Color(0xE0191A18), RoundedCornerShape(8.dp)).clickable { message = null }.padding(10.dp))
            }
        }
    }

    val transport: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${fmt(globalPos)} / ${fmt(total)}", color = SemColors.Cream, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
            Icon(
                if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, "Воспроизвести", tint = SemColors.Cream,
                modifier = Modifier.size(44.dp).clickable(enabled = clips.isNotEmpty()) {
                    if (player.isPlaying) player.pause() else {
                        if (globalPos >= total - 50) seekGlobal(0)
                        player.play()
                    }
                }.padding(6.dp),
            )
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                val tick = historyTick
                Icon(Icons.Outlined.Undo, "Отменить", tint = if (tick >= 0 && undoStack.isNotEmpty()) SemColors.Cream else SemColors.Line,
                    modifier = Modifier.size(38.dp).clickable { undo() }.padding(8.dp))
                Icon(Icons.Outlined.Redo, "Повторить", tint = if (redoStack.isNotEmpty()) SemColors.Cream else SemColors.Line,
                    modifier = Modifier.size(38.dp).clickable { redo() }.padding(8.dp))
            }
        }
    }

    val timeline: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxWidth().height(112.dp).background(SemColors.Black)) {
            val half = maxWidth / 2
            Row(Modifier.fillMaxSize().horizontalScroll(scroll), verticalAlignment = Alignment.Top) {
                Spacer(Modifier.width(half))
                Column {
                    Ruler(total, dpPerSec)
                    Row(Modifier.height(60.dp).padding(top = 4.dp)) {
                        clips.forEachIndexed { i, c ->
                            ClipBlock(
                                clip = c,
                                widthDp = (c.lengthMs / 1000f * dpPerSec).coerceAtLeast(24f),
                                selected = c.id == selectedId,
                                pxPerSec = pxPerSec,
                                onTap = { selectedId = if (selectedId == c.id) null else c.id; if (sheet == Sheet.EXPORT || sheet == Sheet.FORMAT) sheet = null },
                                onTrimStart = { snapshot() },
                                onTrimLeft = { dms ->
                                    val cur = clips[i]
                                    clips[i] = cur.copy(startMs = (cur.startMs + dms).coerceIn(0L, cur.endMs - 300))
                                },
                                onTrimRight = { dms ->
                                    val cur = clips[i]
                                    clips[i] = cur.copy(endMs = (cur.endMs + dms).coerceIn(cur.startMs + 300, cur.durationMs))
                                },
                                onTrimEnd = { rebuildPlayer() },
                            )
                        }
                    }
                }
                Box(
                    Modifier.padding(start = 8.dp, top = 26.dp).size(48.dp).background(SemColors.Cream, RoundedCornerShape(8.dp))
                        .clickable { pickVideos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                    contentAlignment = Alignment.Center,
                ) { Text("+", color = SemColors.Black, fontSize = 26.sp, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.width(half))
            }
            // Плейхед
            Box(Modifier.align(Alignment.TopCenter).padding(top = 2.dp).width(2.dp).fillMaxHeight().background(Color.White))
            Row(Modifier.align(Alignment.BottomEnd)) {
                Icon(Icons.Outlined.ZoomOut, "Уменьшить", tint = SemColors.Muted, modifier = Modifier.size(30.dp).clickable { dpPerSec = (dpPerSec / 1.5f).coerceAtLeast(8f) }.padding(5.dp))
                Icon(Icons.Outlined.ZoomIn, "Увеличить", tint = SemColors.Muted, modifier = Modifier.size(30.dp).clickable { dpPerSec = (dpPerSec * 1.5f).coerceAtMost(400f) }.padding(5.dp))
            }
        }
    }

    val bottomArea: @Composable () -> Unit = {
        val sh = sheet
        when {
            sh != null -> SheetPanel(sh.title, onClose = { sheet = null }) {
                when (sh) {
                    Sheet.FILTERS -> FiltersSheet(
                        grade = grade, lutFiles = lutFiles, compare = compare,
                        onCompare = { compare = it },
                        onNone = { grade = grade.copy(lutName = null, lutCube = null) },
                        onLog = { grade = grade.copy(lutName = CubeLut.SEMPR_LOG_NAME, lutCube = CubeLut.semprLogToRec709(), lutStrength = 1f) },
                        onPick = { f ->
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { runCatching { LutStore.load(f) } }
                                r.onSuccess { grade = grade.copy(lutName = f.nameWithoutExtension, lutCube = it.cube, lutStrength = 1f) }
                                    .onFailure { message = "LUT не открылся: ${it.message}" }
                            }
                        },
                        onImport = { pickLut.launch(arrayOf("*/*")) },
                        onStrength = { grade = grade.copy(lutStrength = it) },
                        hdrWarning = anyHdr,
                    )
                    Sheet.ADJUST -> AdjustSheet(grade, onChange = { grade = it }, hdrWarning = anyHdr)
                    Sheet.FORMAT -> Row(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp)) {
                        Aspect.entries.forEach { a -> SemChip(a.title, aspect == a) { aspect = a } }
                    }
                    Sheet.EXPORT -> ExportSheet(
                        resShort = resShort, onRes = { resShort = it },
                        fpsOut = fpsOut, onFps = { fpsOut = it },
                        anyHdr = anyHdr, keepHdr = keepHdr, onHdr = { keepHdr = it },
                        hevc = hevc, onHevc = { hevc = it },
                        gradeActive = !grade.isNeutral,
                        size = outputSize(resShort),
                        onExport = { runExport(forceSdr = false) },
                        enabled = clips.isNotEmpty(),
                    )
                }
            }
            selected != null -> ToolBar(
                listOf(
                    Tool(Icons.Outlined.ContentCut, "Разделить") { splitAtPlayhead() },
                    Tool(Icons.Outlined.ContentCopy, "Дублировать") {
                        val i = clips.indexOfFirst { it.id == selectedId }
                        if (i >= 0) { snapshot(); clips.add(i + 1, clips[i].copy(id = nextId)); nextId++; rebuildPlayer() }
                    },
                    Tool(Icons.Outlined.Delete, "Удалить") {
                        val i = clips.indexOfFirst { it.id == selectedId }
                        if (i >= 0) { snapshot(); clips.removeAt(i); selectedId = null; rebuildPlayer() }
                    },
                    Tool(Icons.Outlined.RotateRight, "Повернуть") { updateSelected { it.copy(rotation = (it.rotation + 90) % 360) } },
                    Tool(Icons.Outlined.Flip, "Отразить") { updateSelected { it.copy(flip = !it.flip) } },
                    Tool(if (selected.muted) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp, if (selected.muted) "Звук выкл" else "Звук") {
                        updateSelected { it.copy(muted = !it.muted) }
                    },
                    Tool(Icons.Outlined.FilterVintage, "Фильтры") { sheet = Sheet.FILTERS },
                    Tool(Icons.Outlined.Tune, "Коррекция") { sheet = Sheet.ADJUST },
                    Tool(Icons.Outlined.Check, "Готово") { selectedId = null },
                ),
            )
            else -> ToolBar(
                listOf(
                    Tool(Icons.Outlined.Edit, "Изменить") {
                        if (clips.isEmpty()) message = "Сначала добавьте видео" else selectedId = clips[clipIndexAtPlayhead()].id
                    },
                    Tool(Icons.Outlined.ContentCut, "Разделить") { splitAtPlayhead() },
                    Tool(Icons.Outlined.FilterVintage, "Фильтры") { sheet = Sheet.FILTERS },
                    Tool(Icons.Outlined.Tune, "Коррекция") { sheet = Sheet.ADJUST },
                    Tool(Icons.Outlined.AspectRatio, "Формат") { sheet = Sheet.FORMAT },
                    Tool(Icons.Outlined.AddCircleOutline, "Добавить") {
                        pickVideos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    },
                ),
            )
        }
    }

    // ---------- Раскладка ----------
    Box(Modifier.fillMaxSize().background(SemColors.Black)) {
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    topBar()
                    previewBox(Modifier.weight(1f).fillMaxWidth())
                }
                Column(Modifier.width(400.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    transport()
                    timeline()
                    bottomArea()
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                topBar()
                previewBox(Modifier.weight(1f).fillMaxWidth())
                transport()
                timeline()
                bottomArea()
            }
        }

        // ---- Экран экспорта ----
        if (exportState != ExportState.IDLE) {
            Column(
                Modifier.fillMaxSize().background(Color(0xF00B0C0B)).clickable { }.padding(28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (exportState) {
                    ExportState.RUNNING -> {
                        Text("Экспорт ${(progress * 100).toInt()}%", color = SemColors.Gold, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(14.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = SemColors.Gold, trackColor = SemColors.DarkGray)
                        Spacer(Modifier.height(10.dp))
                        Text("Не закрывайте приложение", color = SemColors.Muted, fontSize = 12.sp)
                        message?.let { Text(it, color = SemColors.Cream, fontSize = 12.sp, textAlign = TextAlign.Center) }
                        Spacer(Modifier.height(18.dp))
                        BigButton("Отменить", SemColors.DarkGray, SemColors.Cream) {
                            transformer?.cancel(); transformer = null; exportState = ExportState.IDLE
                        }
                    }
                    ExportState.DONE -> {
                        Text("✓ Сохранено в галерею", color = SemColors.Gold, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Text("Movies/SemPR", color = SemColors.Muted, fontSize = 12.sp)
                        Spacer(Modifier.height(12.dp))
                        report?.lines?.forEach { Text(it, color = SemColors.Cream, fontSize = 12.sp) }
                        Spacer(Modifier.height(18.dp))
                        BigButton("Готово", SemColors.Gold, SemColors.Black) { exportState = ExportState.IDLE; sheet = null; message = null }
                    }
                    ExportState.FAILED -> {
                        Text("Экспорт не удался", color = SemColors.Red, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Text(exportError ?: "", color = SemColors.Cream, fontSize = 12.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(8.dp))
                        Text("Попробуйте H.264, 1080p или выключите HDR. Пришлите этот текст — я исправлю.", color = SemColors.Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(18.dp))
                        BigButton("Закрыть", SemColors.DarkGray, SemColors.Cream) { exportState = ExportState.IDLE }
                    }
                    ExportState.IDLE -> {}
                }
            }
        }
    }
}

// ================== Компоненты ==================

private class Tool(val icon: ImageVector, val label: String, val onClick: () -> Unit)

@Composable
private fun ToolBar(tools: List<Tool>) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF111210)).horizontalScroll(rememberScrollState()).padding(vertical = 10.dp, horizontal = 6.dp),
    ) {
        tools.forEach { t ->
            Column(
                Modifier.width(72.dp).clickable(onClick = t.onClick).padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(t.icon, t.label, tint = SemColors.Cream, modifier = Modifier.size(24.dp))
                Spacer(Modifier.height(4.dp))
                Text(t.label, color = SemColors.Cream, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun SheetPanel(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF111210))) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = SemColors.Cream, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Icon(Icons.Outlined.Check, "Готово", tint = SemColors.Gold, modifier = Modifier.size(36.dp).clickable(onClick = onClose).padding(6.dp))
        }
        content()
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Ruler(totalMs: Long, dpPerSec: Float) {
    val widthDp = (totalMs / 1000f * dpPerSec).coerceAtLeast(1f)
    val paint = remember { Paint().apply { color = android.graphics.Color.rgb(154, 147, 132); isAntiAlias = true } }
    val density = LocalDensity.current
    Canvas(Modifier.width(widthDp.dp).height(18.dp)) {
        paint.textSize = with(density) { 9.sp.toPx() }
        val pxPerSec = size.width / (totalMs / 1000f).coerceAtLeast(0.001f)
        val step = when {
            dpPerSec >= 120f -> 1
            dpPerSec >= 40f -> 2
            dpPerSec >= 15f -> 5
            else -> 10
        }
        var s = 0
        while (s * 1000L <= totalMs) {
            val x = s * pxPerSec
            if (s % step == 0) {
                drawContext.canvas.nativeCanvas.drawText(String.format(Locale.US, "%02d:%02d", s / 60, s % 60), x + 2f, size.height - 4f, paint)
                drawLine(Color(0xFF6A665C), androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height * 0.35f), 1.5f)
            } else {
                drawCircle(Color(0xFF4A4740), 1.5f, androidx.compose.ui.geometry.Offset(x, size.height * 0.2f))
            }
            s++
        }
    }
}

@Composable
private fun ClipBlock(
    clip: Clip,
    widthDp: Float,
    selected: Boolean,
    pxPerSec: Float,
    onTap: () -> Unit,
    onTrimStart: () -> Unit,
    onTrimLeft: (Long) -> Unit,
    onTrimRight: (Long) -> Unit,
    onTrimEnd: () -> Unit,
) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.width(widthDp.dp).fillMaxHeight().padding(end = 2.dp)
            .background(SemColors.DarkGray, shape)
            .border(if (selected) 2.dp else 0.dp, if (selected) Color.White else Color.Transparent, shape)
            .clickable(onClick = onTap),
    ) {
        // Кадры только из оставшейся (необрезанной) части клипа
        val n = clip.thumbs.size
        if (n > 0) {
            val from = (clip.startMs * n / clip.durationMs).toInt().coerceIn(0, n - 1)
            val to = ((clip.endMs * n + clip.durationMs - 1) / clip.durationMs).toInt().coerceIn(from + 1, n)
            val visible = clip.thumbs.subList(from, to)
            Row(Modifier.fillMaxSize()) {
                visible.forEach { bmp ->
                    Image(bmp, null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        val badges = buildList {
            if (clip.isHdr) add(clip.hdrLabel)
            if (clip.muted) add("🔇")
            if (clip.rotation != 0) add("${clip.rotation}°")
        }
        if (badges.isNotEmpty()) {
            Text(badges.joinToString(" "), color = SemColors.Black, fontSize = 9.sp,
                modifier = Modifier.align(Alignment.TopStart).padding(3.dp).background(SemColors.Gold, RoundedCornerShape(3.dp)).padding(horizontal = 3.dp))
        }
        Text(fmt(clip.lengthMs), color = Color.White, fontSize = 9.sp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp).background(Color(0x99000000), RoundedCornerShape(3.dp)).padding(horizontal = 3.dp))
        if (selected) {
            TrimHandle(Modifier.align(Alignment.CenterStart), clip.id, pxPerSec, onTrimStart, onTrimLeft, onTrimEnd, left = true)
            TrimHandle(Modifier.align(Alignment.CenterEnd), clip.id, pxPerSec, onTrimStart, onTrimRight, onTrimEnd, left = false)
        }
    }
}

@Composable
private fun TrimHandle(
    modifier: Modifier,
    key: Long,
    pxPerSec: Float,
    onStart: () -> Unit,
    onDelta: (Long) -> Unit,
    onEnd: () -> Unit,
    left: Boolean,
) {
    var acc by remember { mutableFloatStateOf(0f) }
    Box(
        modifier.width(16.dp).fillMaxHeight()
            .background(Color.White, if (left) RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp) else RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp))
            .pointerInput(key, pxPerSec) {
                detectHorizontalDragGestures(
                    onDragStart = { acc = 0f; onStart() },
                    onDragEnd = { onEnd() },
                    onDragCancel = { onEnd() },
                ) { change, dx ->
                    change.consume()
                    acc += dx
                    val ms = (acc / pxPerSec * 1000f).toLong()
                    if (ms != 0L) {
                        onDelta(ms)
                        acc -= ms / 1000f * pxPerSec
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(if (left) "‹" else "›", color = SemColors.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun FiltersSheet(
    grade: Grade,
    lutFiles: List<File>,
    compare: Boolean,
    onCompare: (Boolean) -> Unit,
    onNone: () -> Unit,
    onLog: () -> Unit,
    onPick: (File) -> Unit,
    onImport: () -> Unit,
    onStrength: (Float) -> Unit,
    hdrWarning: Boolean,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            LutCard("+ Импорт\n.cube", false, highlight = true, onClick = onImport)
            LutCard("Нет", grade.lutCube == null, onClick = onNone)
            LutCard("SemPR Log\n→ Rec.709", grade.lutName == CubeLut.SEMPR_LOG_NAME, onClick = onLog)
            lutFiles.forEach { f -> LutCard(f.nameWithoutExtension, grade.lutName == f.nameWithoutExtension) { onPick(f) } }
        }
        if (grade.lutCube != null) {
            var v by remember(grade.lutName) { mutableFloatStateOf(grade.lutStrength) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Сила", color = SemColors.Cream, fontSize = 12.sp, modifier = Modifier.width(56.dp))
                Slider(v, { v = it }, valueRange = 0f..1f, onValueChangeFinished = { onStrength(v) },
                    colors = SliderDefaults.colors(thumbColor = SemColors.Cream, activeTrackColor = SemColors.Gold), modifier = Modifier.weight(1f))
                Text("${(v * 100).roundToInt()}", color = SemColors.Muted, fontSize = 12.sp, modifier = Modifier.width(34.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SemChip("До / После", compare) { onCompare(!compare) }
            Text("LUT хранятся в приложении: ${lutFiles.size} шт.", color = SemColors.Muted, fontSize = 11.sp)
        }
        if (hdrWarning) Text("В проекте есть HDR: LUT рассчитаны на SDR, поэтому с фильтром экспорт будет в SDR Rec.709.", color = SemColors.Amber, fontSize = 11.sp)
    }
}

@Composable
private fun LutCard(name: String, selected: Boolean, highlight: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.padding(end = 8.dp, bottom = 6.dp).width(76.dp).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp)
                .background(
                    if (highlight) Brush.linearGradient(listOf(SemColors.DarkGray, SemColors.DarkGray))
                    else Brush.linearGradient(listOf(SemColors.CarpetTeal, SemColors.Copper, SemColors.GoldDeep)),
                    shape,
                )
                .border(2.dp, if (selected) SemColors.Gold else Color.Transparent, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (highlight) Text("+", color = SemColors.Gold, fontSize = 26.sp)
            if (selected) Text("✓", color = Color.White, fontSize = 20.sp)
        }
        Text(name, color = if (selected) SemColors.Gold else SemColors.Cream, fontSize = 10.sp, maxLines = 2, textAlign = TextAlign.Center)
    }
}

@Composable
private fun AdjustSheet(grade: Grade, onChange: (Grade) -> Unit, hdrWarning: Boolean) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        AdjustSlider("Яркость", grade.brightness, -0.5f..0.5f) { onChange(grade.copy(brightness = it)) }
        AdjustSlider("Контраст", grade.contrast, -0.6f..0.6f) { onChange(grade.copy(contrast = it)) }
        AdjustSlider("Насыщенность", grade.saturation / 100f, -1f..1f) { onChange(grade.copy(saturation = it * 100f)) }
        AdjustSlider("Температура", grade.temperature, -1f..1f) { onChange(grade.copy(temperature = it)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SemChip("Сбросить коррекцию", false) { onChange(grade.copy(brightness = 0f, contrast = 0f, saturation = 0f, temperature = 0f)) }
        }
        if (hdrWarning) Text("С коррекцией HDR-видео экспортируется в SDR.", color = SemColors.Amber, fontSize = 11.sp)
    }
}

@Composable
private fun AdjustSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onDone: (Float) -> Unit) {
    var v by remember(value == 0f) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = SemColors.Cream, fontSize = 12.sp, modifier = Modifier.width(104.dp))
        Slider(v, { v = it }, valueRange = range, onValueChangeFinished = { onDone(v) },
            colors = SliderDefaults.colors(thumbColor = SemColors.Cream, activeTrackColor = SemColors.Gold), modifier = Modifier.weight(1f))
        Text(String.format(Locale.US, "%+d", (v / range.endInclusive * 100).roundToInt()), color = SemColors.Muted, fontSize = 11.sp, modifier = Modifier.width(40.dp))
    }
}

@Composable
private fun ExportSheet(
    resShort: Int, onRes: (Int) -> Unit,
    fpsOut: Int, onFps: (Int) -> Unit,
    anyHdr: Boolean, keepHdr: Boolean, onHdr: (Boolean) -> Unit,
    hevc: Boolean, onHevc: (Boolean) -> Unit,
    gradeActive: Boolean,
    size: Pair<Int, Int>,
    onExport: () -> Unit,
    enabled: Boolean,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Разрешение", color = SemColors.Muted, fontSize = 11.sp)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf(720 to "720p", 1080 to "1080p", 1440 to "2K", 2160 to "4K").forEach { (v, t) -> SemChip(t, resShort == v) { onRes(v) } }
        }
        Text("Частота кадров", color = SemColors.Muted, fontSize = 11.sp)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf(0 to "Как в исходнике", 24 to "24", 25 to "25", 30 to "30").forEach { (v, t) -> SemChip(t, fpsOut == v) { onFps(v) } }
        }
        Text("Кодек и цвет", color = SemColors.Muted, fontSize = 11.sp)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            SemChip("HEVC", hevc) { onHevc(true) }
            SemChip("H.264", !hevc) { onHevc(false) }
            if (anyHdr) {
                SemChip("HDR", keepHdr && hevc, enabled = hevc) { onHdr(true) }
                SemChip("SDR", !keepHdr || !hevc) { onHdr(false) }
            }
        }
        val hdrOut = anyHdr && keepHdr && hevc && !gradeActive
        Text(
            "Итог: ${size.first}×${size.second} · ${if (hevc) "HEVC" else "H.264"} · ${if (hdrOut) "HDR" else "SDR Rec.709"}" +
                if (anyHdr && keepHdr && gradeActive) " (фильтры работают в SDR)" else "",
            color = SemColors.Cream, fontSize = 12.sp,
        )
        BigButton(if (enabled) "Экспортировать" else "Нет клипов", if (enabled) SemColors.Gold else SemColors.Muted, SemColors.Black, enabled, onExport)
    }
}

@Composable
private fun BigButton(text: String, bg: Color, fg: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().background(bg, RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick).padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
}

private fun fmt(ms: Long): String {
    val t = ms.coerceAtLeast(0)
    return String.format(Locale.US, "%02d:%02d.%d", t / 60000, (t / 1000) % 60, (t % 1000) / 100)
}
