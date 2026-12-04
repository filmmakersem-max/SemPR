package com.sempr.production.camera

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Matrix
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.view.Surface
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalConfiguration
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.PowerManager
import android.os.StatFs
import android.view.TextureView
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sempr.production.capabilities.DeviceScanner
import com.sempr.production.ui.SemChip
import com.sempr.production.ui.theme.SemColors
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

private enum class Panel(val title: String) {
    FORMAT("Формат"), ISO("ISO"), SHUTTER("Выдержка"), EV("EV"), FOCUS("Фокус"),
    WB("ББ"), FPS("FPS"), STAB("Стаб."), ZOOM("Зум"), LENS("Камера"), MONITOR("Мониторинг"),
}

private enum class UiMode(val title: String) { PHOTO("Фото"), VIDEO("Видео"), CINEMA("Кино"), PRO("Pro") }

private val guideOptions = listOf(
    "Нет" to 0f, "16:9" to 16f / 9f, "9:16" to 9f / 16f, "4:5" to 0.8f,
    "1:1" to 1f, "1.85" to 1.85f, "2.39" to 2.39f,
)

private val focalStops = listOf(13, 18, 24, 35, 50, 70, 85, 135, 200, 300)

@Composable
fun CameraScreen(initialMode: CaptureMode, onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? Activity
    val controller = remember { CameraController(context.applicationContext).also { it.setInitialMode(initialMode) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val config = LocalConfiguration.current
    val landscape = config.screenWidthDp > config.screenHeightDp

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> controller.resume()
                Lifecycle.Event.ON_PAUSE -> controller.pause()
                else -> {}
            }
        }
        // addObserver сам доставит ON_RESUME, если экран уже активен
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            controller.release()
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        }
    }

    var uiMode by remember { mutableStateOf(if (initialMode == CaptureMode.PHOTO) UiMode.PHOTO else UiMode.VIDEO) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var showGrid by remember { mutableStateOf(true) }
    var showLevel by remember { mutableStateOf(true) }
    var showHisto by remember { mutableStateOf(true) }
    var guide by remember { mutableStateOf(0f) }
    var textureView by remember { mutableStateOf<TextureView?>(null) }
    var histo by remember { mutableStateOf(IntArray(64)) }
    var clipHi by remember { mutableFloatStateOf(0f) }
    var clipLo by remember { mutableFloatStateOf(0f) }
    var roll by remember { mutableFloatStateOf(0f) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var batteryTemp by remember { mutableFloatStateOf(0f) }
    var thermal by remember { mutableStateOf("норма") }
    var freeBytes by remember { mutableLongStateOf(0L) }
    var displayRotation by remember { mutableIntStateOf(0) }

    val rec = controller.isRecording
    // Во время записи интерфейс не поворачивается
    LaunchedEffect(rec) {
        activity?.requestedOrientation =
            if (rec) ActivityInfo.SCREEN_ORIENTATION_LOCKED else ActivityInfo.SCREEN_ORIENTATION_FULL_USER
    }

    // Поворот экрана (включая 90° → 270° без смены размера)
    DisposableEffect(Unit) {
        val dm = context.getSystemService(DisplayManager::class.java)
        fun refresh() {
            val r = textureView?.display?.rotation ?: Surface.ROTATION_0
            displayRotation = r
            textureView?.let { configureTransform(it, controller.previewSize) }
        }
        val l = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) {}
            override fun onDisplayRemoved(id: Int) {}
            override fun onDisplayChanged(id: Int) { refresh() }
        }
        dm.registerDisplayListener(l, null)
        onDispose { dm.unregisterDisplayListener(l) }
    }
    LaunchedEffect(controller.previewSize, landscape, textureView) {
        textureView?.let {
            displayRotation = it.display?.rotation ?: Surface.ROTATION_0
            configureTransform(it, controller.previewSize)
        }
    }

    LaunchedEffect(showHisto, textureView) {
        while (showHisto) {
            val bmp = textureView?.takeIf { it.isAvailable }?.getBitmap(128, 72)
            if (bmp != null) {
                val px = IntArray(bmp.width * bmp.height)
                bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                bmp.recycle()
                val bins = IntArray(64)
                var hi = 0
                var lo = 0
                for (p in px) {
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    val y = (0.2126f * r + 0.7152f * g + 0.0722f * b).toInt().coerceIn(0, 255)
                    bins[y shr 2]++
                    if (y >= 250) hi++
                    if (y <= 4) lo++
                }
                histo = bins
                clipHi = hi * 100f / px.size
                clipLo = lo * 100f / px.size
            }
            delay(250)
        }
    }

    DisposableEffect(Unit) {
        val sm = context.getSystemService(SensorManager::class.java)
        val sensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                roll = Math.toDegrees(atan2(e.values[0].toDouble(), e.values[1].toDouble())).toFloat()
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        if (sensor != null) sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }

    LaunchedEffect(Unit) {
        var tick = 0
        while (true) {
            now = System.currentTimeMillis()
            if (tick % 10 == 0) {
                val bi = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                batteryTemp = (bi?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
                thermal = DeviceScanner.thermalName(context.getSystemService(PowerManager::class.java).currentThermalStatus)
                freeBytes = runCatching { StatFs((context.getExternalFilesDir(null) ?: context.filesDir).path).availableBytes }.getOrDefault(0L)
            }
            tick++
            delay(500)
        }
    }

    val cam = controller.camera
    val s = controller.settings
    val opt = controller.option
    val video = controller.mode == CaptureMode.VIDEO

    fun selectUiMode(m: UiMode) {
        if (rec) return
        val wasCinema = uiMode == UiMode.CINEMA
        uiMode = m
        if (wasCinema && m != UiMode.CINEMA) {
            controller.leaveCinema()
            guide = 0f
        }
        when (m) {
            UiMode.PHOTO -> controller.selectMode(CaptureMode.PHOTO)
            UiMode.VIDEO -> controller.selectMode(CaptureMode.VIDEO)
            UiMode.CINEMA -> {
                controller.selectMode(CaptureMode.VIDEO)
                controller.message = controller.applyCinemaPreset()
                guide = 2.39f
            }
            UiMode.PRO -> {
                controller.selectMode(CaptureMode.VIDEO)
                panel = Panel.ISO
            }
        }
    }

    // ---------- Блоки интерфейса ----------

    val topChips: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.ArrowBack, "Назад", tint = SemColors.Cream,
                modifier = Modifier.size(40.dp).clickable(enabled = !rec, onClick = onBack).padding(8.dp),
            )
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                if (video) {
                    TopChip(opt?.hdr?.title ?: "SDR", hdr = opt != null && opt.hdr != HdrMode.SDR) { panel = Panel.FORMAT }
                    TopChip("${opt?.quality ?: "—"} ${s.fps}") { panel = Panel.FPS }
                    TopChip(if (controller.hdr == HdrMode.SDR) s.profile.title else "${controller.hdr.title} 10-бит") { panel = Panel.FORMAT }
                } else {
                    val js = cam?.jpegSize
                    TopChip("JPEG ${js?.let { (it.width.toLong() * it.height / 1_000_000) } ?: 0} Мп") {}
                }
                TopChip(guideOptions.firstOrNull { it.second == guide }?.first?.let { if (it == "Нет") "Рамка" else if (it.contains(':')) it else "$it:1" } ?: "Рамка") {
                    panel = Panel.MONITOR
                }
                if (controller.cropAspect > 0f && video) {
                    Text("✂ файл ${controller.cropAspect}:1", color = SemColors.Gold, fontSize = 11.sp, modifier = Modifier.padding(start = 2.dp))
                }
            }
        }
    }

    val previewArea: @Composable (Modifier) -> Unit = { mod ->
        Box(mod, contentAlignment = Alignment.Center) {
            val ps = controller.previewSize
            val ratio = if (landscape) ps.width.toFloat() / ps.height else ps.height.toFloat() / ps.width
            Box(Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = landscape)) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).also { tv ->
                            tv.surfaceTextureListener = controller.surfaceListener
                            tv.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                                configureTransform(v as TextureView, controller.previewSize)
                            }
                            textureView = tv
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                Overlays(showGrid, showLevel, roll, guide, controller.deviceOrientation, displayRotation * 90)
                if (showHisto) Histogram(histo, clipHi, clipLo, Modifier.align(Alignment.BottomStart).padding(6.dp))

                Column(
                    Modifier.align(Alignment.CenterStart).padding(start = 6.dp)
                        .background(Color(0x99000000), RoundedCornerShape(12.dp)).padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    RailIcon(Icons.Outlined.BarChart, showHisto) { showHisto = !showHisto }
                    RailIcon(Icons.Outlined.GridOn, showGrid) { showGrid = !showGrid }
                    RailIcon(Icons.Outlined.Straighten, showLevel) { showLevel = !showLevel }
                    RailIcon(Icons.Outlined.Cameraswitch, panel == Panel.LENS) { panel = if (panel == Panel.LENS) null else Panel.LENS }
                    RailIcon(Icons.Outlined.Tune, panel != null && panel != Panel.LENS) { panel = if (panel == null) Panel.ISO else null }
                }
                Column(
                    Modifier.align(Alignment.CenterEnd).padding(end = 6.dp)
                        .background(Color(0x99000000), RoundedCornerShape(12.dp)).padding(vertical = 4.dp, horizontal = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val lv = controller.live
                    Readout("ISO", lv.iso?.toString() ?: "—", !s.isoAuto) { panel = Panel.ISO }
                    Readout("Shutter", lv.exposureNs?.let { DeviceScanner.shutter(it) } ?: "—", !s.shutterAuto) { panel = Panel.SHUTTER }
                    Readout("WB", if (s.wb == WbMode.AUTO) "AWB" else s.wb.title, s.wb != WbMode.AUTO || s.awbLock) { panel = Panel.WB }
                    Readout("Focus", if (s.focusAuto) "AF" else "MF", !s.focusAuto) { panel = Panel.FOCUS }
                    Readout("EV", String.format(Locale.US, "%+d", s.ev), s.ev != 0) { panel = Panel.EV }
                }
                if (rec) {
                    val sec = ((now - controller.recordStartMs) / 1000).coerceAtLeast(0)
                    Text(
                        String.format(Locale.US, "● REC %02d:%02d:%02d", sec / 3600, (sec / 60) % 60, sec % 60),
                        color = Color.White, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp)
                            .background(SemColors.Red, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            val note = controller.cropStatus ?: controller.message
            note?.let { msg ->
                Text(
                    msg, color = SemColors.Cream, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.TopCenter).padding(8.dp)
                        .background(Color(0xE0191A18), RoundedCornerShape(8.dp))
                        .clickable { controller.message = null }.padding(10.dp),
                )
            }
            controller.lastReport?.let { rep ->
                Column(
                    Modifier.align(Alignment.Center).padding(16.dp)
                        .background(Color(0xF2191A18), RoundedCornerShape(14.dp))
                        .border(1.dp, SemColors.GoldDeep, RoundedCornerShape(14.dp))
                        .clickable { controller.lastReport = null }
                        .padding(14.dp).verticalScroll(rememberScrollState()),
                ) {
                    Text("Проверка файла", color = SemColors.Gold, fontWeight = FontWeight.SemiBold)
                    Text(rep.title, color = SemColors.Muted, fontSize = 11.sp)
                    Spacer(Modifier.height(6.dp))
                    rep.lines.forEach { Text(it, color = SemColors.Cream, fontSize = 12.sp) }
                    Spacer(Modifier.height(6.dp))
                    Text("Нажмите, чтобы закрыть", color = SemColors.Gold, fontSize = 11.sp)
                }
            }
        }
    }

    val focalStrip: @Composable () -> Unit = {
        val base = cam?.eqMm
        val zr = cam?.zoomRange
        if (base != null && zr != null) {
            val stops = focalStops.filter { mm -> mm.toFloat() / base in zr.lower..zr.upper }
            val currentMm = (base * s.zoom).roundToInt()
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                stops.forEach { mm ->
                    val active = abs(currentMm - mm) <= 1
                    Box(
                        Modifier.padding(end = 4.dp).size(38.dp)
                            .border(1.5.dp, if (active) SemColors.Gold else Color.Transparent, CircleShape)
                            .clickable { controller.setZoomForMm(mm) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("$mm", color = if (active) SemColors.Gold else SemColors.Cream, fontSize = 12.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                    }
                }
                Text("мм экв. · ${currentMm}мм", color = SemColors.Muted, fontSize = 10.sp)
            }
        }
    }

    val panelArea: @Composable () -> Unit = {
        val p = panel
        if (p != null && cam != null) {
            Column(Modifier.fillMaxWidth().background(SemColors.Graphite)) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Close, "Закрыть", tint = SemColors.Muted, modifier = Modifier.size(32.dp).clickable { panel = null }.padding(6.dp))
                    Panel.entries.forEach { item ->
                        val visible = video || (item != Panel.FORMAT && item != Panel.FPS && item != Panel.STAB)
                        if (visible) SemChip(item.title, p == item) { panel = item }
                    }
                }
                Box(Modifier.fillMaxWidth().height(if (p == Panel.FORMAT) 190.dp else 124.dp).padding(horizontal = 12.dp, vertical = 6.dp)) {
                    PanelContent(
                        panel = p, controller = controller, cam = cam,
                        showGrid = showGrid, onGrid = { showGrid = it },
                        showLevel = showLevel, onLevel = { showLevel = it },
                        showHisto = showHisto, onHisto = { showHisto = it },
                        guide = guide, onGuide = { guide = it },
                    )
                }
            }
        }
    }

    val modeRow: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.Center) {
            UiMode.entries.forEach { m ->
                Column(
                    Modifier.clickable(enabled = !rec) { selectUiMode(m) }.padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(m.title, color = if (uiMode == m) SemColors.Cream else SemColors.Muted, fontSize = 15.sp,
                        fontWeight = if (uiMode == m) FontWeight.SemiBold else FontWeight.Normal)
                    Box(Modifier.padding(top = 3.dp).width(28.dp).height(2.dp)
                        .background(if (uiMode == m) SemColors.Gold else Color.Transparent))
                }
            }
        }
    }

    val shutterRow: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val minutes = opt?.let {
                    val bps = it.bitrate.toLong() * s.fps / maxOf(1, it.frameRate) + 256_000L
                    freeBytes * 8 / bps / 60
                }
                Text(if (video && minutes != null) "≈$minutes мин" else "${freeBytes / 1_073_741_824} ГБ", color = SemColors.Muted, fontSize = 11.sp)
                Text(
                    String.format(Locale.US, "%.0f°C · %s", batteryTemp, thermal),
                    color = if (thermal == "норма" || thermal == "лёгкий нагрев") SemColors.Muted else SemColors.Amber, fontSize = 11.sp,
                )
            }
            ShutterButton(mode = controller.mode, recording = rec, enabled = !controller.busy || rec) {
                if (video) controller.toggleRecording() else controller.takePhoto()
            }
            Spacer(Modifier.weight(1f))
        }
    }

    // ---------- Раскладка ----------
    if (landscape) {
        Row(Modifier.fillMaxSize().background(Color.Black)) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                topChips()
                previewArea(Modifier.weight(1f).fillMaxWidth())
            }
            Column(
                Modifier.width(270.dp).fillMaxHeight().background(SemColors.Black).verticalScroll(rememberScrollState()),
            ) {
                shutterRow()
                modeRow()
                focalStrip()
                panelArea()
                Text(exposureLine(controller), color = SemColors.Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(10.dp))
            }
        }
    } else {
        Column(Modifier.fillMaxSize().background(Color.Black)) {
            topChips()
            previewArea(Modifier.weight(1f).fillMaxWidth())
            focalStrip()
            panelArea()
            modeRow()
            shutterRow()
        }
    }
}

/** Поворачивает изображение превью под текущую ориентацию экрана (как в Camera2Basic). */
private fun configureTransform(tv: TextureView, preview: android.util.Size) {
    val rotation = tv.display?.rotation ?: Surface.ROTATION_0
    val vw = tv.width.toFloat()
    val vh = tv.height.toFloat()
    if (vw <= 0f || vh <= 0f) return
    val matrix = Matrix()
    val viewRect = RectF(0f, 0f, vw, vh)
    val bufferRect = RectF(0f, 0f, preview.height.toFloat(), preview.width.toFloat())
    val cx = viewRect.centerX()
    val cy = viewRect.centerY()
    if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
        bufferRect.offset(cx - bufferRect.centerX(), cy - bufferRect.centerY())
        matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
        val scale = maxOf(vh / preview.height, vw / preview.width)
        matrix.postScale(scale, scale, cx, cy)
        matrix.postRotate(90f * (rotation - 2), cx, cy)
    } else if (rotation == Surface.ROTATION_180) {
        matrix.postRotate(180f, cx, cy)
    }
    tv.setTransform(matrix)
}

@Composable
private fun TopChip(text: String, hdr: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Text(
        "$text ▾",
        color = if (hdr) SemColors.Gold else SemColors.Cream,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(end = 6.dp)
            .background(Color(0xFF1C1D1A), shape)
            .border(1.dp, if (hdr) SemColors.GoldDeep else SemColors.Line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

@Composable
private fun RailIcon(icon: ImageVector, active: Boolean, onClick: () -> Unit) {
    Icon(
        icon, null,
        tint = if (active) SemColors.Gold else SemColors.Cream.copy(alpha = 0.75f),
        modifier = Modifier.size(38.dp).clickable(onClick = onClick).padding(8.dp),
    )
}

@Composable
private fun Readout(label: String, value: String, manual: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(62.dp).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = SemColors.Muted, fontSize = 9.sp)
        Text(value, color = if (manual) SemColors.Gold else SemColors.Cream, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

private fun exposureLine(c: CameraController): String {
    val lv = c.live
    val iso = lv.iso?.let { "ISO $it" } ?: "ISO —"
    val sh = lv.exposureNs?.let { DeviceScanner.shutter(it) } ?: "—"
    val angle = if (lv.exposureNs != null && lv.frameDurationNs != null && lv.frameDurationNs > 0) {
        String.format(Locale.US, " (%.0f°)", lv.exposureNs * 360.0 / lv.frameDurationNs)
    } else ""
    val focus = lv.focusDiopters?.let { if (it <= 0.01f) "∞" else String.format(Locale.US, "%.2f м", 1f / it) } ?: "—"
    return "$iso · $sh$angle · фокус $focus"
}

@Composable
private fun ShutterButton(mode: CaptureMode, recording: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val ring = if (mode == CaptureMode.VIDEO) SemColors.Red else SemColors.White
    Box(
        Modifier.size(72.dp).border(4.dp, ring, CircleShape).padding(8.dp)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (mode == CaptureMode.VIDEO) {
            if (recording) Box(Modifier.size(24.dp).background(SemColors.Red, RoundedCornerShape(4.dp)))
            else Box(Modifier.fillMaxSize().background(SemColors.Red, CircleShape))
        } else {
            Box(Modifier.fillMaxSize().background(SemColors.White, CircleShape))
        }
    }
}

@Composable
private fun Overlays(grid: Boolean, level: Boolean, roll: Float, guide: Float, deviceOrientation: Int, displayRotationDeg: Int) {
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val line = Color.White.copy(alpha = 0.35f)
        if (grid) {
            for (i in 1..2) {
                drawLine(line, Offset(w * i / 3f, 0f), Offset(w * i / 3f, h), 1.5f)
                drawLine(line, Offset(0f, h * i / 3f), Offset(w, h * i / 3f), 1.5f)
            }
        }
        if (guide > 0f) {
            // Меняем стороны, только если ориентация кадра не совпадает с ориентацией экрана
            val landscape = (deviceOrientation == 90 || deviceOrientation == 270) != (w > h)
            val ow = if (landscape) h else w
            val oh = if (landscape) w else h
            val (rw, rh) = if (ow / oh > guide) (oh * guide) to oh else ow to (ow / guide)
            val vw = if (landscape) rh else rw
            val vh = if (landscape) rw else rh
            val left = (w - vw) / 2f
            val top = (h - vh) / 2f
            val dim = Color.Black.copy(alpha = 0.55f)
            drawRect(dim, Offset(0f, 0f), Size(w, top))
            drawRect(dim, Offset(0f, top + vh), Size(w, h - top - vh))
            drawRect(dim, Offset(0f, top), Size(left, vh))
            drawRect(dim, Offset(left + vw, top), Size(w - left - vw, vh))
            drawRect(SemColors.Blue, Offset(left, top), Size(vw, vh), style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
        }
        if (level) {
            val angle = roll - displayRotationDeg
            val nearest = (angle / 90f).roundToInt() * 90f
            val dev = angle - nearest
            val color = if (abs(dev) < 1f) SemColors.Green else Color.White.copy(alpha = 0.8f)
            val c = Offset(w / 2f, h / 2f)
            rotate(angle, c) {
                drawLine(color, Offset(c.x - w * 0.18f, c.y), Offset(c.x - w * 0.04f, c.y), 3f)
                drawLine(color, Offset(c.x + w * 0.04f, c.y), Offset(c.x + w * 0.18f, c.y), 3f)
            }
            drawCircle(color, 4f, c)
        }
    }
}

@Composable
private fun Histogram(bins: IntArray, clipHi: Float, clipLo: Float, modifier: Modifier) {
    Column(modifier.background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(4.dp)) {
        Canvas(Modifier.width(110.dp).height(44.dp)) {
            val max = (bins.maxOrNull() ?: 1).coerceAtLeast(1)
            val bw = size.width / bins.size
            bins.forEachIndexed { i, v ->
                val bh = size.height * v / max
                val col = when {
                    i >= 62 -> SemColors.Red
                    i <= 1 -> SemColors.Blue
                    else -> Color.White.copy(alpha = 0.75f)
                }
                drawRect(col, Offset(i * bw, size.height - bh), Size(bw, bh))
            }
        }
        Text(
            String.format(Locale.US, "▲%.1f%%  ▼%.1f%%", clipHi, clipLo),
            color = if (clipHi > 2f) SemColors.Red else SemColors.Muted,
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun AutoToggle(auto: Boolean, onChange: (Boolean) -> Unit) {
    Row {
        SemChip("Авто", auto) { onChange(true) }
        SemChip("Ручн.", !auto) { onChange(false) }
    }
}

@Composable
private fun SemSlider(value: Float, onChange: (Float) -> Unit, range: ClosedFloatingPointRange<Float> = 0f..1f, enabled: Boolean = true) {
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = range,
        enabled = enabled,
        colors = SliderDefaults.colors(thumbColor = SemColors.White, activeTrackColor = SemColors.Blue),
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, color = SemColors.Muted, fontSize = 11.sp)
}

@Composable
private fun PanelContent(
    panel: Panel,
    controller: CameraController,
    cam: CameraInfo,
    showGrid: Boolean, onGrid: (Boolean) -> Unit,
    showLevel: Boolean, onLevel: (Boolean) -> Unit,
    showHisto: Boolean, onHisto: (Boolean) -> Unit,
    guide: Float, onGuide: (Float) -> Unit,
) {
    val s = controller.settings
    val rec = controller.isRecording
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (panel) {
            Panel.FORMAT -> {
                Text("Динамический диапазон", color = SemColors.Muted, fontSize = 11.sp)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    HdrMode.entries.forEach { h ->
                        val ok = h in controller.hdrModes
                        SemChip(h.title, controller.hdr == h, enabled = ok && !rec, accent = if (h == HdrMode.SDR) SemColors.Gold else SemColors.Amber) {
                            controller.selectHdr(h)
                        }
                    }
                }
                HdrMode.entries.forEach { h ->
                    controller.hdrReasons[h]?.let { Hint("${h.title}: $it") }
                }
                Text("Профиль изображения (SDR)", color = SemColors.Muted, fontSize = 11.sp)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    ImageProfile.entries.forEach { p ->
                        val reason = controller.profileReason(p)
                        SemChip(p.title, s.profile == p, enabled = reason == null && !rec) { controller.update { it.copy(profile = p) } }
                    }
                }
                ImageProfile.entries.forEach { p -> controller.profileReason(p)?.let { Hint("${p.title}: $it") } }
                if (s.profile == ImageProfile.SEMPR_LOG) Hint("SemPR Log — своя кривая SemPR, не Samsung Log. В монтаже есть LUT «SemPR Log → Rec.709».")
                Text("Качество и кодек", color = SemColors.Muted, fontSize = 11.sp)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    controller.options.filter { it.hdr == controller.hdr }.forEach { o ->
                        SemChip(o.label, controller.option == o, enabled = !rec) { controller.selectOption(o) }
                    }
                }
            }
            Panel.ISO -> {
                val range = cam.isoRange
                if (!cam.manualSensor || range == null) {
                    Hint("Ручной ISO на этой камере недоступен (нет MANUAL_SENSOR)")
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AutoToggle(s.isoAuto) { a -> controller.update { it.copy(isoAuto = a, iso = controller.live.iso ?: it.iso) } }
                        Text("ISO ${if (s.isoAuto) "авто" else s.iso}", color = SemColors.White, fontSize = 13.sp)
                    }
                    SemSlider(
                        CameraController.sliderFromIso(s.iso, range),
                        { v -> controller.update { it.copy(isoAuto = false, iso = CameraController.isoFromSlider(v, range)) } },
                    )
                    if (s.isoAuto && !s.shutterAuto) Hint("Авто-ISO при ручной выдержке держит последнее авто-значение")
                }
            }
            Panel.SHUTTER -> {
                if (!cam.manualSensor) {
                    Hint("Ручная выдержка на этой камере недоступна")
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AutoToggle(s.shutterAuto) { a ->
                            controller.update { it.copy(shutterAuto = a, exposureNs = controller.live.exposureNs ?: it.exposureNs) }
                        }
                        SemChip("Угол °", s.useAngle) { controller.update { it.copy(useAngle = true) } }
                        SemChip("1/с", !s.useAngle) { controller.update { it.copy(useAngle = false) } }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        if (s.useAngle) {
                            listOf(45f, 90f, 144f, 172.8f, 180f, 270f, 360f).forEach { a ->
                                val label = if (a % 1f == 0f) "${a.toInt()}°" else "$a°"
                                SemChip(label, !s.shutterAuto && s.angle == a) { controller.update { it.copy(shutterAuto = false, angle = a) } }
                            }
                        } else {
                            val r = cam.exposureRange
                            listOf(24, 30, 48, 50, 60, 100, 120, 250, 500, 1000, 2000, 4000, 8000)
                                .map { 1_000_000_000L / it }
                                .filter { r == null || it in r.lower..r.upper }
                                .forEach { ns ->
                                    SemChip(DeviceScanner.shutter(ns), !s.shutterAuto && s.exposureNs == ns) {
                                        controller.update { it.copy(shutterAuto = false, exposureNs = ns) }
                                    }
                                }
                        }
                    }
                }
            }
            Panel.EV -> {
                val r = cam.chars.get(android.hardware.camera2.CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                val step = cam.chars.get(android.hardware.camera2.CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
                val stepF = step?.toFloat() ?: (1f / 3f)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(String.format(Locale.US, "EV %+.1f", s.ev * stepF), color = SemColors.White, fontSize = 13.sp)
                    Spacer(Modifier.width(10.dp))
                    SemChip("AE Lock", s.aeLock) { controller.update { it.copy(aeLock = !it.aeLock) } }
                    SemChip("Сброс", false) { controller.update { it.copy(ev = 0) } }
                }
                if (r != null) {
                    SemSlider(s.ev.toFloat(), { v -> controller.update { it.copy(ev = v.roundToInt()) } }, r.lower.toFloat()..r.upper.toFloat())
                }
                if (!s.isoAuto || !s.shutterAuto) Hint("EV работает только при авто-экспозиции")
            }
            Panel.FOCUS -> {
                if (cam.minFocus <= 0f) {
                    Hint("Фикс-фокус: ручная фокусировка недоступна")
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AutoToggle(s.focusAuto) { a ->
                            controller.update { it.copy(focusAuto = a, focusDiopters = controller.live.focusDiopters ?: it.focusDiopters) }
                        }
                        val d = s.focusDiopters
                        Text(
                            if (s.focusAuto) "Непрерывный автофокус" else if (d <= 0.01f) "∞" else String.format(Locale.US, "%.2f м", 1f / d),
                            color = SemColors.White, fontSize = 13.sp,
                        )
                    }
                    SemSlider(s.focusDiopters, { v -> controller.update { it.copy(focusAuto = false, focusDiopters = v) } }, 0f..cam.minFocus)
                    Hint("Слева — бесконечность, справа — минимальная дистанция")
                }
            }
            Panel.WB -> {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    WbMode.entries.forEach { m ->
                        SemChip(m.title, s.wb == m, enabled = m.awb in cam.awbModes) { controller.update { it.copy(wb = m) } }
                    }
                }
                Row { SemChip("AWB Lock", s.awbLock) { controller.update { it.copy(awbLock = !it.awbLock) } } }
                Hint("Ручная температура в Кельвинах и Tint — этап 2 (цветовой конвейер)")
            }
            Panel.FPS -> {
                val fpsList = cam.availableFps()
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    fpsList.forEach { f -> SemChip("$f", s.fps == f, enabled = !rec) { controller.update { it.copy(fps = f) } } }
                }
                Hint("Показаны только частоты, которые сообщает камера. 23.976/29.97 и 120/240 (high-speed) — следующие версии.")
            }
            Panel.STAB -> {
                Row {
                    SemChip(StabMode.OFF.title, s.stab == StabMode.OFF) { controller.update { it.copy(stab = StabMode.OFF) } }
                    SemChip(StabMode.EIS.title, s.stab == StabMode.EIS, enabled = cam.eis) { controller.update { it.copy(stab = StabMode.EIS) } }
                    SemChip(StabMode.PREVIEW.title, s.stab == StabMode.PREVIEW, enabled = cam.previewStab) { controller.update { it.copy(stab = StabMode.PREVIEW) } }
                    SemChip("OIS", s.ois && cam.ois, enabled = cam.ois) { controller.update { it.copy(ois = !it.ois) } }
                }
                Hint("EIS обрезает края кадра — величину обрезки задаёт производитель.")
            }
            Panel.ZOOM -> {
                val zr = cam.zoomRange
                if (zr == null) {
                    Hint("Зум недоступен")
                } else {
                    Text(String.format(Locale.US, "%.1f×", s.zoom), color = SemColors.White, fontSize = 13.sp)
                    SemSlider(s.zoom, { v -> controller.update { it.copy(zoom = v) } }, zr.lower..zr.upper)
                    Row {
                        listOf(0.6f, 1f, 2f, 3f, 5f, 10f).filter { it in zr.lower..zr.upper }.forEach { z ->
                            SemChip("${if (z % 1f == 0f) z.toInt().toString() else z.toString()}×", abs(s.zoom - z) < 0.05f) {
                                controller.update { it.copy(zoom = z) }
                            }
                        }
                    }
                    Hint("Зум логической камеры: телефон сам решает, когда переключать объектив, а когда цифровой зум.")
                }
            }
            Panel.LENS -> {
                Column {
                    controller.cameras.forEachIndexed { i, c ->
                        Text(
                            (if (i == controller.cameraIndex) "● " else "○ ") + c.label,
                            color = if (i == controller.cameraIndex) SemColors.White else SemColors.Muted,
                            fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth().clickable(enabled = !rec) { controller.selectCamera(i) }.padding(vertical = 4.dp),
                        )
                    }
                }
            }
            Panel.MONITOR -> {
                Row {
                    SemChip("Сетка", showGrid) { onGrid(!showGrid) }
                    SemChip("Уровень", showLevel) { onLevel(!showLevel) }
                    SemChip("Гистограмма", showHisto) { onHisto(!showHisto) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    guideOptions.forEach { (name, a) -> SemChip(name, guide == a) { onGuide(a) } }
                }
                Hint("Рамки кадра без обрезки. Zebra, peaking, waveform — следующая версия (GPU).")
            }
        }
    }
}
