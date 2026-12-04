package com.sempr.production.editor

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.FastRewind
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.VideoLibrary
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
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
import androidx.compose.ui.platform.LocalConfiguration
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

private enum class Tool(val title: String) { CLIPS("Клипы"), TRIM("Обрезка"), COLOR("Цвет"), EXPORT("Экспорт") }
private enum class ExportHdr(val title: String) { KEEP("Сохранить HDR"), TO_SDR("Перевести в SDR") }
private enum class ExportAspect(val title: String, val ratio: Float) {
    ORIGINAL("Исходный", 0f), A169("16:9", 16f / 9f), A239("2.39:1", 2.39f), A185("1.85:1", 1.85f),
    A916("9:16", 9f / 16f), A45("4:5", 0.8f), A11("1:1", 1f),
}
private enum class ExportSize(val title: String, val height: Int) { ORIGINAL("Исходное", 0), P2160("2160p", 2160), P1080("1080p", 1080), P720("720p", 720) }

@Composable
fun EditorScreen(startOnColor: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clips = remember { mutableStateListOf<Clip>() }
    var selected by remember { mutableIntStateOf(0) }
    var tool by remember { mutableStateOf(if (startOnColor) Tool.COLOR else Tool.CLIPS) }
    var grade by remember { mutableStateOf(Grade()) }
    var compare by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var globalPos by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var nextId by remember { mutableLongStateOf(1L) }

    var hevc by remember { mutableStateOf(true) }
    var exportHdr by remember { mutableStateOf(ExportHdr.KEEP) }
    var exportSize by remember { mutableStateOf(ExportSize.ORIGINAL) }
    var exportAspect by remember { mutableStateOf(ExportAspect.ORIGINAL) }
    var transformer by remember { mutableStateOf<Transformer?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var report by remember { mutableStateOf<FileReport?>(null) }

    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(Unit) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(p: Boolean) { isPlaying = p }
        }
        player.addListener(l)
        onDispose {
            player.removeListener(l)
            player.release()
            transformer?.cancel()
        }
    }

    fun mediaItem(c: Clip): MediaItem = MediaItem.Builder()
        .setUri(c.uri)
        .setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(c.startMs)
                .setEndPositionMs(c.endMs)
                .build(),
        )
        .build()

    fun rebuildPlayer(seekIndex: Int = selected, seekMs: Long = 0L) {
        if (clips.isEmpty()) { player.clearMediaItems(); return }
        player.setMediaItems(clips.map { mediaItem(it) }, seekIndex.coerceIn(0, clips.lastIndex), seekMs)
        player.prepare()
    }

    fun applyEffects() {
        runCatching { player.setVideoEffects(if (compare) emptyList() else grade.effects()) }
            .onFailure { message = "Эффект в превью не поддерживается: ${it.message}" }
    }

    LaunchedEffect(grade, compare) { applyEffects() }

    LaunchedEffect(Unit) {
        while (true) {
            if (clips.isNotEmpty()) {
                val idx = player.currentMediaItemIndex.coerceIn(0, clips.lastIndex)
                var before = 0L
                for (i in 0 until idx) before += clips[i].lengthMs
                globalPos = before + player.currentPosition
                if (isPlaying) selected = idx
            }
            val t = transformer
            if (t != null) {
                val h = ProgressHolder()
                if (t.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) progress = h.progress / 100f
            }
            delay(100)
        }
    }

    val pickVideos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        loading = true
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                uris.mapIndexedNotNull { i, u -> MediaProbe.load(context, u, nextId + i) }
            }
            nextId += uris.size
            val wasEmpty = clips.isEmpty()
            clips.addAll(loaded)
            loading = false
            if (loaded.size < uris.size) message = "Часть файлов не удалось открыть"
            rebuildPlayer(if (wasEmpty) 0 else selected, if (wasEmpty) 0 else player.currentPosition)
            applyEffects()
        }
    }

    val pickLut = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { CubeLut.parse(context, uri, uri.lastPathSegment?.substringAfterLast('/') ?: "LUT") }
            }
            res.onSuccess { grade = grade.copy(lutName = "${it.name} (${it.size}³)", lutCube = it.cube, lutOn = true) }
                .onFailure { message = "LUT не загружен: ${it.message}" }
        }
    }

    fun startExport() {
        if (clips.isEmpty() || transformer != null) return
        player.pause()
        val effects = grade.effects().toMutableList()
        if (exportAspect.ratio > 0f) effects += Presentation.createForAspectRatio(exportAspect.ratio, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
        if (exportSize.height > 0) effects += Presentation.createForHeight(exportSize.height)
        val items = clips.map { c ->
            EditedMediaItem.Builder(mediaItem(c)).setEffects(Effects(emptyList(), effects)).build()
        }
        val composition = Composition.Builder(EditedMediaItemSequence(items))
            .setHdrMode(
                if (exportHdr == ExportHdr.KEEP) Composition.HDR_MODE_KEEP_HDR
                else Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL,
            )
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
                            message = "Не удалось сохранить в галерею"
                        } else {
                            message = "Сохранено: Movies/SemPR/$name"
                            report = withContext(Dispatchers.IO) { FileInspector.inspect(context, saved, name) }
                        }
                    }
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    transformer = null
                    progress = 0f
                    message = "Ошибка экспорта: ${exportException.errorCodeName}. ${exportException.message ?: ""}"
                }
            })
            .build()
        transformer = t
        progress = 0f
        try {
            t.start(composition, out.absolutePath)
        } catch (e: Throwable) {
            transformer = null
            message = "Экспорт не запустился: ${e.message}"
        }
    }

    val total = clips.sumOf { it.lengthMs }

    val config = LocalConfiguration.current
    val landscape = config.screenWidthDp > config.screenHeightDp

    val partA: @Composable () -> Unit = {
        // ---- Шапка ----
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ArrowBack, "Назад", tint = SemColors.Cream, modifier = Modifier.size(40.dp).clickable(onClick = onBack).padding(8.dp))
            Text("Проект: Монтаж", color = SemColors.Cream, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            val first = clips.firstOrNull()
            if (first != null) {
                Text(
                    "${if (first.height >= 2160 || first.width >= 3840) "4K" else "${minOf(first.width, first.height)}p"} ${first.hdrLabel}",
                    color = if (first.isHdr) SemColors.Gold else SemColors.Cream, fontSize = 12.sp,
                    modifier = Modifier.padding(end = 6.dp).border(1.dp, SemColors.Line, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }
            Text(
                "Экспорт", color = SemColors.Black, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.background(SemColors.Gold, RoundedCornerShape(10.dp))
                    .clickable(enabled = clips.isNotEmpty()) { tool = Tool.EXPORT }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }

        // ---- Превью ----
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { ctx -> PlayerView(ctx).apply { useController = false; this.player = player } },
                modifier = Modifier.fillMaxSize(),
            )
            if (clips.isEmpty()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable {
                    pickVideos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                }) {
                    Icon(Icons.Outlined.VideoLibrary, null, tint = SemColors.Gold, modifier = Modifier.size(40.dp))
                    Text("Добавить видео из галереи", color = SemColors.Cream)
                }
            }
            if (compare) {
                Text("ДО", color = SemColors.Black, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                    .background(SemColors.Gold, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
            if (loading) Text("Загрузка…", color = SemColors.Gold, modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp))
        }

        // ---- Транспорт ----
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${fmt(globalPos)} / ${fmt(total)}", color = SemColors.Cream, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
            IconBtn(Icons.Outlined.FastRewind) { player.seekTo((player.currentPosition - 2000).coerceAtLeast(0)) }
            IconBtn(if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, big = true) {
                if (player.isPlaying) player.pause() else { if (player.playbackState == Player.STATE_ENDED) player.seekTo(0, 0); player.play() }
            }
            IconBtn(Icons.Outlined.FastForward) { player.seekTo(player.currentPosition + 2000) }
            Spacer(Modifier.weight(1f))
        }

        // ---- Таймлайн ----
        Row(
            Modifier.fillMaxWidth().height(70.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            clips.forEachIndexed { i, c ->
                val w = (c.lengthMs / 1000f * 14f).coerceIn(70f, 600f).dp
                val shape = RoundedCornerShape(6.dp)
                Row(
                    Modifier.padding(end = 3.dp).width(w).fillMaxHeight().padding(vertical = 6.dp)
                        .border(if (i == selected) 2.dp else 1.dp, if (i == selected) SemColors.Gold else SemColors.Line, shape)
                        .background(SemColors.DarkGray, shape)
                        .clickable { selected = i; player.seekTo(i, 0) },
                ) {
                    val n = c.thumbs.size.coerceAtLeast(1)
                    c.thumbs.forEach { bmp ->
                        Image(bmp, null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f / n).fillMaxHeight())
                    }
                }
            }
            Box(
                Modifier.padding(start = 6.dp).size(44.dp).background(SemColors.DarkGray, RoundedCornerShape(10.dp))
                    .border(1.dp, SemColors.GoldDeep, RoundedCornerShape(10.dp))
                    .clickable { pickVideos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Add, "Добавить", tint = SemColors.Gold) }
        }

    }

    val partB: @Composable (Modifier) -> Unit = { mod ->
        Column(mod) {
        // ---- Инструменты ----
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            Tool.entries.forEach { t -> SemChip(t.title, tool == t) { tool = t } }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            message?.let {
                Text(it, color = SemColors.Cream, fontSize = 12.sp, modifier = Modifier.fillMaxWidth()
                    .background(SemColors.Graphite, RoundedCornerShape(8.dp)).clickable { message = null }.padding(10.dp))
            }
            val sel = clips.getOrNull(selected)
            when (tool) {
                Tool.CLIPS -> {
                    if (sel == null) {
                        Hint("Добавьте видео кнопкой + на таймлайне.")
                    } else {
                        Text("Клип ${selected + 1} из ${clips.size} · ${fmt(sel.lengthMs)} · ${sel.width}×${sel.height} · ${sel.hdrLabel}", color = SemColors.Cream, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionBtn(Icons.Outlined.ContentCut, "Разрезать") {
                                val pos = player.currentPosition
                                val idx = player.currentMediaItemIndex
                                val c = clips.getOrNull(idx)
                                if (c == null || pos < 100 || pos > c.lengthMs - 100) {
                                    message = "Поставьте воспроизведение на место разреза внутри клипа"
                                } else {
                                    val cut = c.startMs + pos
                                    clips[idx] = c.copy(endMs = cut)
                                    clips.add(idx + 1, c.copy(id = nextId, startMs = cut))
                                    nextId++
                                    selected = idx + 1
                                    rebuildPlayer(idx + 1, 0)
                                }
                            }
                            ActionBtn(Icons.Outlined.ChevronLeft, "Влево") {
                                if (selected > 0) {
                                    val c = clips.removeAt(selected); clips.add(selected - 1, c); selected--; rebuildPlayer()
                                }
                            }
                            ActionBtn(Icons.Outlined.ChevronRight, "Вправо") {
                                if (selected < clips.lastIndex) {
                                    val c = clips.removeAt(selected); clips.add(selected + 1, c); selected++; rebuildPlayer()
                                }
                            }
                            ActionBtn(Icons.Outlined.Delete, "Удалить") {
                                clips.removeAt(selected)
                                selected = selected.coerceAtMost((clips.size - 1).coerceAtLeast(0))
                                rebuildPlayer()
                            }
                        }
                        Hint("Исходные файлы не изменяются: монтаж хранит только точки входа и выхода.")
                    }
                }
                Tool.TRIM -> {
                    if (sel == null) {
                        Hint("Нет выбранного клипа.")
                    } else {
                        var a by remember(sel.id) { mutableFloatStateOf(sel.startMs.toFloat()) }
                        var b by remember(sel.id) { mutableFloatStateOf(sel.endMs.toFloat()) }
                        val max = sel.durationMs.toFloat()
                        Text("Начало: ${fmt(a.toLong())}", color = SemColors.Cream, fontSize = 13.sp)
                        GoldSlider(a, { a = it.coerceAtMost(b - 200f) }, 0f..max) {
                            clips[selected] = sel.copy(startMs = a.toLong()); rebuildPlayer(selected, 0)
                        }
                        Text("Конец: ${fmt(b.toLong())}  ·  длина ${fmt((b - a).toLong())}", color = SemColors.Cream, fontSize = 13.sp)
                        GoldSlider(b, { b = it.coerceAtLeast(a + 200f) }, 0f..max) {
                            clips[selected] = sel.copy(endMs = b.toLong()); rebuildPlayer(selected, (b - a).toLong() - 1000)
                        }
                    }
                }
                Tool.COLOR -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SemChip("До / После", compare) { compare = !compare }
                        SemChip("Сброс", false) { grade = Grade(lutName = grade.lutName, lutCube = grade.lutCube, lutOn = grade.lutOn) }
                    }
                    GradeSlider("Экспозиция (яркость)", grade.brightness, -0.5f..0.5f) { grade = grade.copy(brightness = it) }
                    GradeSlider("Контраст", grade.contrast, -0.6f..0.6f) { grade = grade.copy(contrast = it) }
                    GradeSlider("Насыщенность", grade.saturation, -100f..100f, scale = 1f) { grade = grade.copy(saturation = it) }
                    GradeSlider("Температура", grade.temperature, -1f..1f) { grade = grade.copy(temperature = it) }
                    Text("LUT", color = SemColors.Gold, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SemChip("Импорт .cube", false) { pickLut.launch(arrayOf("*/*")) }
                        SemChip("SemPR Log → Rec.709", grade.lutName == CubeLut.SEMPR_LOG_NAME) {
                            grade = grade.copy(lutName = CubeLut.SEMPR_LOG_NAME, lutCube = CubeLut.semprLogToRec709(), lutOn = true)
                        }
                        if (grade.lutCube != null) {
                            SemChip(if (grade.lutOn) "Вкл" else "Выкл", grade.lutOn) { grade = grade.copy(lutOn = !grade.lutOn) }
                            SemChip("Убрать", false) { grade = grade.copy(lutName = null, lutCube = null) }
                        }
                    }
                    grade.lutName?.let { Text(it, color = SemColors.Cream, fontSize = 12.sp) }
                    Hint("Цвет применяется ко всему проекту и одинаково в превью и экспорте. Колёса Lift/Gamma/Gain, кривые, HSL и скопы — этап 2.")
                }
                Tool.EXPORT -> {
                    Text("Кодек", color = SemColors.Muted, fontSize = 12.sp)
                    Row { SemChip("HEVC (H.265)", hevc) { hevc = true }; SemChip("H.264", !hevc) { hevc = false } }
                    Text("Динамический диапазон", color = SemColors.Muted, fontSize = 12.sp)
                    Row { ExportHdr.entries.forEach { e -> SemChip(e.title, exportHdr == e) { exportHdr = e } } }
                    Text("Формат кадра (обрезка)", color = SemColors.Muted, fontSize = 12.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        ExportAspect.entries.forEach { e -> SemChip(e.title, exportAspect == e) { exportAspect = e } }
                    }
                    Text("Разрешение (по высоте)", color = SemColors.Muted, fontSize = 12.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        ExportSize.entries.forEach { e -> SemChip(e.title, exportSize == e) { exportSize = e } }
                    }
                    if (exportHdr == ExportHdr.KEEP && clips.none { it.isHdr }) Hint("Исходники в SDR — результат будет SDR.")
                    if (exportHdr == ExportHdr.KEEP && clips.any { it.isHdr }) Hint("HDR (HLG/PQ) сохраняется. Динамические метаданные HDR10+ при перекодировании пока не переносятся — этап 3.")
                    if (transformer != null) {
                        Text("Экспорт… ${(progress * 100).toInt()}%", color = SemColors.Gold)
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = SemColors.Gold)
                        SemChip("Отменить", false) { transformer?.cancel(); transformer = null }
                    } else {
                        Text(
                            "Начать экспорт", color = SemColors.Black, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.background(if (clips.isEmpty()) SemColors.Muted else SemColors.Gold, RoundedCornerShape(10.dp))
                                .clickable(enabled = clips.isNotEmpty()) { startExport() }
                                .padding(horizontal = 18.dp, vertical = 10.dp),
                        )
                    }
                    report?.let { rep ->
                        Column(Modifier.fillMaxWidth().background(SemColors.Graphite, RoundedCornerShape(10.dp))
                            .border(1.dp, SemColors.GoldDeep, RoundedCornerShape(10.dp)).padding(10.dp)) {
                            Text("Проверка файла", color = SemColors.Gold, fontWeight = FontWeight.SemiBold)
                            rep.lines.forEach { Text(it, color = SemColors.Cream, fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
        }
    }

    if (landscape) {
        Row(Modifier.fillMaxSize().background(SemColors.Black)) {
            Column(Modifier.weight(0.56f).fillMaxHeight().verticalScroll(rememberScrollState())) { partA() }
            partB(Modifier.weight(0.44f).fillMaxHeight())
        }
    } else {
        Column(Modifier.fillMaxSize().background(SemColors.Black)) {
            partA()
            partB(Modifier.fillMaxWidth().weight(1f))
        }
    }
}

private fun fmt(ms: Long): String {
    val t = ms.coerceAtLeast(0)
    return String.format(Locale.US, "%02d:%02d.%02d", t / 60000, (t / 1000) % 60, (t % 1000) / 10)
}

@Composable
private fun Hint(text: String) = Text(text, color = SemColors.Muted, fontSize = 11.sp)

@Composable
private fun IconBtn(icon: ImageVector, big: Boolean = false, onClick: () -> Unit) {
    Icon(icon, null, tint = SemColors.Cream, modifier = Modifier.size(if (big) 48.dp else 40.dp).clickable(onClick = onClick).padding(8.dp))
}

@Composable
private fun ActionBtn(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.background(SemColors.Graphite, RoundedCornerShape(10.dp)).border(1.dp, SemColors.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = SemColors.Gold, modifier = Modifier.size(22.dp))
        Text(label, color = SemColors.Cream, fontSize = 11.sp)
    }
}

@Composable
private fun GoldSlider(value: Float, onChange: (Float) -> Unit, range: ClosedFloatingPointRange<Float>, onDone: () -> Unit) {
    Slider(
        value = value, onValueChange = onChange, valueRange = range, onValueChangeFinished = onDone,
        colors = SliderDefaults.colors(thumbColor = SemColors.Cream, activeTrackColor = SemColors.Gold),
    )
}

@Composable
private fun GradeSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, scale: Float = 100f, onChange: (Float) -> Unit) {
    var v by remember(value == 0f) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = SemColors.Cream, fontSize = 12.sp, modifier = Modifier.width(140.dp))
        Slider(
            value = v, onValueChange = { v = it }, valueRange = range,
            onValueChangeFinished = { onChange(v) },
            colors = SliderDefaults.colors(thumbColor = SemColors.Cream, activeTrackColor = SemColors.Gold),
            modifier = Modifier.weight(1f),
        )
        Text(String.format(Locale.US, "%+.0f", v * scale), color = SemColors.Muted, fontSize = 11.sp, modifier = Modifier.width(40.dp))
    }
}
