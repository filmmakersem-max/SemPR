package com.sempr.production.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.CamcorderProfile
import android.media.ImageReader
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Движок камеры SemPR на Camera2.
 * Все публичные методы вызываются с главного потока.
 */
class CameraController(private val context: Context) {

    private val cm = context.getSystemService(CameraManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val bgThread = HandlerThread("SemPR-Camera").apply { start() }
    private val bg = Handler(bgThread.looper)
    private val mainExecutor = ContextCompat.getMainExecutor(context)

    val cameras: List<CameraInfo> = loadCameras()

    var cameraIndex by mutableIntStateOf(0); private set
    var mode by mutableStateOf(CaptureMode.VIDEO); private set
    var hdrModes by mutableStateOf(listOf(HdrMode.SDR)); private set
    var hdr by mutableStateOf(HdrMode.SDR); private set
    var options by mutableStateOf<List<RecordingOption>>(emptyList()); private set
    var option by mutableStateOf<RecordingOption?>(null); private set
    var settings by mutableStateOf(ManualSettings()); private set
    var live by mutableStateOf(LiveValues()); private set
    var isRecording by mutableStateOf(false); private set
    var recordStartMs by mutableLongStateOf(0L); private set
    var previewSize by mutableStateOf(Size(1920, 1080)); private set
    var message by mutableStateOf<String?>(null)
    var lastReport by mutableStateOf<FileReport?>(null)
    var busy by mutableStateOf(false); private set
    /** Почему недоступен каждый HDR-режим (null — доступен). */
    var hdrReasons by mutableStateOf<Map<HdrMode, String?>>(emptyMap()); private set
    /** Соотношение для настоящего кадрирования файла после записи (0 — не кадрировать). */
    var cropAspect by mutableStateOf(0f)
    var cropStatus by mutableStateOf<String?>(null); private set
    private var cropJob: com.sempr.production.media.CropJob? = null

    val camera: CameraInfo? get() = cameras.getOrNull(cameraIndex)

    private var surfaceTexture: SurfaceTexture? = null
    private var previewSurface: Surface? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var jpegReader: ImageReader? = null
    private var recorder: MediaRecorder? = null
    private var recorderSurface: Surface? = null
    private var recordUri: Uri? = null
    private var recordPfd: ParcelFileDescriptor? = null
    private var recordName: String = ""
    private var currentTargets: List<Surface> = emptyList()
    private var currentTemplate = CameraDevice.TEMPLATE_PREVIEW
    private var resumed = false
    private var opening = false

    @Volatile private var lastAutoIso = 100
    @Volatile private var lastAutoExposure = 10_000_000L
    @Volatile private var lastLivePost = 0L

    var deviceOrientation = 0; private set
    private val orientationListener = object : OrientationEventListener(context) {
        override fun onOrientationChanged(o: Int) {
            if (o == ORIENTATION_UNKNOWN) return
            deviceOrientation = ((o + 45) / 90 * 90) % 360
        }
    }

    // ---------- Инициализация ----------

    private fun loadCameras(): List<CameraInfo> = runCatching { cm.cameraIdList.toList() }
        .getOrDefault(emptyList())
        .mapNotNull { id -> runCatching { buildInfo(id) }.getOrNull() }
        .sortedWith(compareBy<CameraInfo> { it.isFront }.thenBy { it.id.toIntOrNull() ?: 99 })

    private fun buildInfo(id: String): CameraInfo {
        val c = cm.getCameraCharacteristics(id)
        val isFront = c.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT
        val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val eq = if (focal != null && sensor != null) {
            (focal * 43.27f / sqrt(sensor.width * sensor.width + sensor.height * sensor.height)).roundToInt()
        } else null
        val ap = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull()
        val label = buildString {
            append(if (isFront) "Фронт" else "Задняя")
            if (eq != null) append(" · ${eq}мм")
            if (ap != null) append(" · f/$ap")
            append(" · ID $id")
        }
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val eisModes = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: IntArray(0)
        val profiles: Set<Long> = if (Build.VERSION.SDK_INT >= 33) {
            c.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)?.supportedProfiles
                ?: setOf(DynamicRangeProfiles.STANDARD)
        } else setOf(DynamicRangeProfiles.STANDARD)
        return CameraInfo(
            id = id,
            chars = c,
            isFront = isFront,
            label = label,
            eqMm = eq,
            sensorOrientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
            isoRange = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE),
            exposureRange = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE),
            minFocus = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
            fpsRanges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList() ?: emptyList(),
            manualSensor = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR),
            ois = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                ?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true,
            eis = eisModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON),
            previewStab = Build.VERSION.SDK_INT >= 33 &&
                eisModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION),
            zoomRange = if (Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null,
            rangeProfiles = profiles,
            awbModes = (c.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: IntArray(0)).toSet(),
            afModes = (c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)).toSet(),
            tonemapModes = (c.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES) ?: IntArray(0)).toSet(),
            maxCurvePoints = c.get(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS) ?: 0,
            jpegSize = map?.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { it.width.toLong() * it.height },
            previewSizes = map?.getOutputSizes(SurfaceTexture::class.java)?.toList() ?: emptyList(),
            recorderSizes = map?.getOutputSizes(MediaRecorder::class.java)?.toList() ?: emptyList(),
        )
    }

    private fun buildOptions(cam: CameraInfo): List<RecordingOption> {
        val qualities = listOf(
            CamcorderProfile.QUALITY_8KUHD to "8K",
            CamcorderProfile.QUALITY_4KDCI to "4K DCI",
            CamcorderProfile.QUALITY_2160P to "4K",
            CamcorderProfile.QUALITY_QHD to "1440p",
            CamcorderProfile.QUALITY_1080P to "1080p",
            CamcorderProfile.QUALITY_720P to "720p",
        )
        val result = mutableListOf<RecordingOption>()
        val seen = mutableSetOf<String>()
        for ((q, name) in qualities) {
            val ep = runCatching { CamcorderProfile.getAll(cam.id, q) }.getOrNull() ?: continue
            for (vp in ep.videoProfiles) {
                if (vp == null) continue
                val fmt = if (Build.VERSION.SDK_INT >= 33) vp.hdrFormat else HdrMode.SDR.hdrFormat
                val hdrMode = HdrMode.entries.firstOrNull { it.hdrFormat == fmt } ?: continue
                if (hdrMode.rangeProfile !in cam.rangeProfiles) continue
                if (cam.recorderSizes.isNotEmpty() && cam.recorderSizes.none { it.width == vp.width && it.height == vp.height }) continue
                val key = "$name-${vp.codec}-${hdrMode.name}"
                if (seen.add(key)) {
                    result += RecordingOption(name, vp.width, vp.height, vp.codec, vp.frameRate, vp.bitrate, hdrMode, vp)
                }
            }
        }
        // Запасной путь: камера умеет 10-бит HDR, а производитель не дал готовый профиль —
        // собираем HEVC Main10 / HDR10 / HDR10+ вручную, если кодер это поддерживает.
        if (Build.VERSION.SDK_INT >= 33) {
            val bases = result.filter { it.hdr == HdrMode.SDR }.distinctBy { it.quality }.ifEmpty {
                listOf(Size(3840, 2160) to "4K", Size(1920, 1080) to "1080p")
                    .filter { (sz, _) -> cam.recorderSizes.any { it == sz } }
                    .map { (sz, n) -> RecordingOption(n, sz.width, sz.height, MediaRecorder.VideoEncoder.HEVC, 30, if (sz.width >= 3840) 80_000_000 else 30_000_000, HdrMode.SDR, null) }
            }
            for (h in listOf(HdrMode.HLG, HdrMode.HDR10, HdrMode.HDR10_PLUS)) {
                if (h.rangeProfile !in cam.rangeProfiles) continue
                if (result.any { it.hdr == h }) continue
                val cp = when (h) {
                    HdrMode.HDR10 -> MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10
                    HdrMode.HDR10_PLUS -> MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus
                    else -> MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
                }
                val level = hevcMaxLevel(cp) ?: continue
                for (b in bases) {
                    result += RecordingOption(
                        quality = b.quality, width = b.width, height = b.height,
                        codec = MediaRecorder.VideoEncoder.HEVC, frameRate = b.frameRate,
                        bitrate = maxOf(b.bitrate, if (b.width >= 3840) 80_000_000 else 30_000_000),
                        hdr = h, profile = null, codecProfile = cp, codecLevel = level, experimental = true,
                    )
                }
            }
        }
        return result
    }

    private fun hevcMaxLevel(profile: Int): Int? {
        for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if (!info.isEncoder) continue
            if (info.supportedTypes.none { it.equals("video/hevc", ignoreCase = true) }) continue
            val pls = runCatching { info.getCapabilitiesForType("video/hevc").profileLevels }.getOrNull() ?: continue
            val lv = pls.filter { it.profile == profile }.maxOfOrNull { it.level }
            if (lv != null) return lv
        }
        return null
    }

    // ---------- Жизненный цикл ----------

    val surfaceListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
            surfaceTexture = st
            if (resumed) openCamera()
        }
        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
            surfaceTexture = null
            closeCamera()
            return true
        }
        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
    }

    fun setInitialMode(m: CaptureMode) { mode = m }

    fun resume() {
        resumed = true
        orientationListener.enable()
        if (surfaceTexture != null) openCamera()
    }

    fun pause() {
        resumed = false
        orientationListener.disable()
        if (isRecording) stopRecording()
        closeCamera()
    }

    fun release() {
        pause()
        // Кадрирование, если идёт, доделывается в фоне и сохраняет файл
        bgThread.quitSafely()
    }

    // ---------- Выбор камеры, режима, формата ----------

    fun selectCamera(index: Int) {
        if (isRecording || index == cameraIndex || index !in cameras.indices) return
        cameraIndex = index
        closeCamera()
        openCamera()
    }

    fun selectMode(m: CaptureMode) {
        if (isRecording || m == mode) return
        mode = m
        restartPreview()
    }

    fun selectHdr(h: HdrMode) {
        if (isRecording || h == hdr) return
        hdr = h
        option = options.firstOrNull { it.hdr == h && it.quality == option?.quality }
            ?: options.firstOrNull { it.hdr == h }
        restartPreview()
    }

    fun selectOption(o: RecordingOption) {
        if (isRecording) return
        option = o
        hdr = o.hdr
        restartPreview()
    }

    /** Пресет «Кино»: 24 к/с и угол затвора 180°, если камера это позволяет. */
    fun applyCinemaPreset(): String {
        val cam = camera ?: return "Камера недоступна"
        val list = cam.availableFps()
        val fps = when {
            24 in list -> 24
            25 in list -> 25
            else -> settings.fps
        }
        // Кинематографичный кадр: 4K, если есть, в текущем HDR-режиме
        val best = options.filter { it.hdr == hdr }.firstOrNull { it.quality == "4K" } ?: option
        if (best != null && best != option) {
            option = best
            restartPreview()
        }
        update { it.copy(fps = fps, shutterAuto = !cam.manualSensor, useAngle = true, angle = 180f) }
        cropAspect = 2.39f
        val shutter = if (cam.manualSensor) "180°" else "авто (нет ручной выдержки)"
        val fpsNote = if (fps == 24 || fps == 25) "$fps к/с" else "$fps к/с (24/25 камера не даёт)"
        return "Кино: $fpsNote · затвор $shutter · кадр 2.39:1"
    }

    fun leaveCinema() {
        cropAspect = 0f
    }

    fun setZoomForMm(mm: Int) {
        val cam = camera ?: return
        val base = cam.eqMm ?: return
        update { it.copy(zoom = mm.toFloat() / base) }
    }

    fun update(transform: (ManualSettings) -> ManualSettings) {
        settings = transform(settings)
        applyRepeating()
    }

    // ---------- Камера ----------

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        val cam = camera ?: run { message = "Камеры не найдены"; return }
        if (device != null || opening) return
        opening = true
        options = buildOptions(cam)
        hdrModes = HdrMode.entries.filter { h -> options.any { it.hdr == h } }.ifEmpty { listOf(HdrMode.SDR) }
        hdrReasons = HdrMode.entries.associateWith { h ->
            when {
                h in hdrModes -> null
                h == HdrMode.SDR -> "нет профилей записи"
                Build.VERSION.SDK_INT < 33 -> "нужен Android 13+"
                h.rangeProfile !in cam.rangeProfiles ->
                    if (cam.rangeProfiles.size <= 1) "камера ID ${cam.id} не отдаёт 10-бит сторонним приложениям"
                    else "камера ID ${cam.id} не отдаёт ${h.title} (есть: ${cam.rangeProfiles.joinToString { com.sempr.production.capabilities.DeviceScanner.rangeProfileName(it) }})"
                else -> "нет кодера HEVC для ${h.title}"
            }
        }
        if (hdr !in hdrModes) hdr = HdrMode.SDR
        option = options.firstOrNull { it.hdr == hdr && it.quality == "4K" }
            ?: options.firstOrNull { it.hdr == hdr }
        val fpsList = cam.availableFps()
        if (settings.fps !in fpsList && fpsList.isNotEmpty()) settings = settings.copy(fps = if (30 in fpsList) 30 else fpsList.first())
        busy = true
        try {
            cm.openCamera(cam.id, mainExecutor, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    opening = false
                    busy = false
                    if (!resumed || surfaceTexture == null) { d.close(); return }
                    device = d
                    startPreviewSession()
                }
                override fun onDisconnected(d: CameraDevice) {
                    opening = false
                    d.close(); if (device == d) device = null; busy = false
                }
                override fun onError(d: CameraDevice, error: Int) {
                    opening = false
                    d.close(); if (device == d) device = null; busy = false
                    message = "Ошибка камеры ($error). Возможно, её использует другое приложение."
                }
            })
        } catch (t: Throwable) {
            opening = false
            busy = false
            message = "Не удалось открыть камеру: ${t.message}"
        }
    }

    private fun closeCamera() {
        runCatching { session?.close() }
        session = null
        runCatching { device?.close() }
        device = null
        runCatching { jpegReader?.close() }
        jpegReader = null
        previewSurface?.release()
        previewSurface = null
    }

    private fun restartPreview() {
        if (device == null) return
        runCatching { session?.close() }
        session = null
        startPreviewSession()
    }

    private fun choosePreviewSize(cam: CameraInfo): Size {
        val target = if (mode == CaptureMode.VIDEO) option?.size ?: Size(1920, 1080) else cam.jpegSize ?: Size(4000, 3000)
        val aspect = target.width.toFloat() / target.height
        val candidates = cam.previewSizes.filter { it.width <= 1920 && it.height <= 1440 }
        return candidates
            .filter { abs(it.width.toFloat() / it.height - aspect) < 0.02f }
            .maxByOrNull { it.width * it.height }
            ?: candidates.maxByOrNull { it.width * it.height }
            ?: Size(1920, 1080)
    }

    private fun activeRangeProfile(): Long =
        if (mode == CaptureMode.VIDEO) (option?.hdr ?: HdrMode.SDR).rangeProfile else DynamicRangeProfiles.STANDARD

    private fun outputConfig(surface: Surface): OutputConfiguration {
        val oc = OutputConfiguration(surface)
        val p = activeRangeProfile()
        if (Build.VERSION.SDK_INT >= 33 && p != DynamicRangeProfiles.STANDARD) oc.dynamicRangeProfile = p
        return oc
    }

    private fun startPreviewSession() {
        val d = device ?: return
        val cam = camera ?: return
        val st = surfaceTexture ?: return
        val ps = choosePreviewSize(cam)
        previewSize = ps
        st.setDefaultBufferSize(ps.width, ps.height)
        previewSurface?.release()
        val preview = Surface(st)
        previewSurface = preview

        val surfaces = mutableListOf(preview)
        runCatching { jpegReader?.close() }
        jpegReader = null
        if (mode == CaptureMode.PHOTO) {
            val js = cam.jpegSize ?: Size(4000, 3000)
            val reader = ImageReader.newInstance(js.width, js.height, ImageFormat.JPEG, 2)
            reader.setOnImageAvailableListener({ r -> saveJpeg(r) }, bg)
            jpegReader = reader
            surfaces += reader.surface
        }
        createSession(d, surfaces, listOf(preview), CameraDevice.TEMPLATE_PREVIEW, onReady = null)
    }

    private fun createSession(
        d: CameraDevice,
        outputs: List<Surface>,
        repeatingTargets: List<Surface>,
        template: Int,
        onReady: (() -> Unit)?,
    ) {
        val configs = outputs.map { outputConfig(it) }
        val cfg = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            configs,
            mainExecutor,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (device == null) { s.close(); return }
                    session = s
                    currentTargets = repeatingTargets
                    currentTemplate = template
                    applyRepeating()
                    onReady?.invoke()
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    message = "Камера не поддерживает это сочетание формата/HDR. Выберите другой формат."
                    if (onReady != null) abortRecording()
                }
            },
        )
        try {
            d.createCaptureSession(cfg)
        } catch (t: Throwable) {
            message = "Ошибка сессии: ${t.message}"
            if (onReady != null) abortRecording()
        }
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
            val exp = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val aeMode = result.get(CaptureResult.CONTROL_AE_MODE)
            if (aeMode != CameraMetadata.CONTROL_AE_MODE_OFF) {
                if (iso != null) lastAutoIso = iso
                if (exp != null) lastAutoExposure = exp
            }
            val now = System.currentTimeMillis()
            if (now - lastLivePost > 200) {
                lastLivePost = now
                val lv = LiveValues(
                    iso = iso,
                    exposureNs = exp,
                    frameDurationNs = result.get(CaptureResult.SENSOR_FRAME_DURATION),
                    focusDiopters = result.get(CaptureResult.LENS_FOCUS_DISTANCE),
                )
                main.post { live = lv }
            }
        }
    }

    private fun applyRepeating() {
        val s = session ?: return
        val d = device ?: return
        if (currentTargets.isEmpty()) return
        try {
            val req = buildRequest(d, currentTemplate, currentTargets)
            s.setRepeatingRequest(req, captureCallback, bg)
        } catch (t: Throwable) {
            message = "Не удалось применить настройки: ${t.message}"
        }
    }

    private fun buildRequest(d: CameraDevice, template: Int, targets: List<Surface>): CaptureRequest =
        requestBuilder(d, template, targets).build()

    private fun requestBuilder(d: CameraDevice, template: Int, targets: List<Surface>): CaptureRequest.Builder {
        val cam = camera!!
        val s = settings
        val b = d.createCaptureRequest(template)
        targets.forEach { b.addTarget(it) }
        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)

        val frameNs = 1_000_000_000L / s.fps
        val manualExp = cam.manualSensor && (!s.isoAuto || !s.shutterAuto)
        if (manualExp) {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            val expRange = cam.exposureRange
            var exp = when {
                s.shutterAuto -> lastAutoExposure
                s.useAngle -> (frameNs * s.angle / 360f).roundToLong()
                else -> s.exposureNs
            }
            if (mode == CaptureMode.VIDEO) exp = exp.coerceAtMost(frameNs)
            if (expRange != null) exp = exp.coerceIn(expRange.lower, expRange.upper)
            var iso = if (s.isoAuto) lastAutoIso else s.iso
            cam.isoRange?.let { iso = iso.coerceIn(it.lower, it.upper) }
            b.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(frameNs, exp))
        } else {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, s.ev)
            b.set(CaptureRequest.CONTROL_AE_LOCK, s.aeLock)
            cam.exactFpsRange(s.fps)?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        }

        if (s.focusAuto || cam.minFocus <= 0f) {
            val af = if (mode == CaptureMode.VIDEO) CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            else CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            if (af in cam.afModes) b.set(CaptureRequest.CONTROL_AF_MODE, af)
        } else {
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            b.set(CaptureRequest.LENS_FOCUS_DISTANCE, s.focusDiopters.coerceIn(0f, cam.minFocus))
        }

        if (s.wb.awb in cam.awbModes) b.set(CaptureRequest.CONTROL_AWB_MODE, s.wb.awb)
        b.set(CaptureRequest.CONTROL_AWB_LOCK, s.awbLock)

        val stab = when (s.stab) {
            StabMode.OFF -> CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
            StabMode.EIS -> if (cam.eis) CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON else CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
            StabMode.PREVIEW -> if (cam.previewStab && Build.VERSION.SDK_INT >= 33)
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
            else CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
        }
        b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, stab)
        if (cam.ois) {
            b.set(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                if (s.ois) CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON else CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF,
            )
        }
        if (Build.VERSION.SDK_INT >= 30) {
            cam.zoomRange?.let { b.set(CaptureRequest.CONTROL_ZOOM_RATIO, s.zoom.coerceIn(it.lower, it.upper)) }
        }
        if (activeRangeProfile() == DynamicRangeProfiles.STANDARD) {
            when (s.profile) {
                ImageProfile.STANDARD -> {}
                ImageProfile.REC709 -> if (CameraMetadata.TONEMAP_MODE_PRESET_CURVE in cam.tonemapModes) {
                    b.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_PRESET_CURVE)
                    b.set(CaptureRequest.TONEMAP_PRESET_CURVE, CameraMetadata.TONEMAP_PRESET_CURVE_REC709)
                }
                ImageProfile.SEMPR_LOG -> if (CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE in cam.tonemapModes) {
                    b.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
                    b.set(CaptureRequest.TONEMAP_CURVE, semprLogCurve(cam.maxCurvePoints))
                }
            }
        }
        return b
    }

    private fun mediaOrientation(): Int {
        val cam = camera ?: return 0
        return if (cam.isFront) (cam.sensorOrientation - deviceOrientation + 360) % 360
        else (cam.sensorOrientation + deviceOrientation) % 360
    }

    // ---------- Фото ----------

    fun takePhoto() {
        val d = device ?: return
        val s = session ?: return
        val reader = jpegReader ?: return
        val preview = previewSurface ?: return
        try {
            val req = requestBuilder(d, CameraDevice.TEMPLATE_STILL_CAPTURE, listOf(reader.surface, preview))
            req.set(CaptureRequest.JPEG_ORIENTATION, mediaOrientation())
            req.set(CaptureRequest.JPEG_QUALITY, 98.toByte())
            s.capture(req.build(), null, bg)
        } catch (t: Throwable) {
            message = "Не удалось сделать фото: ${t.message}"
        }
    }

    private fun saveJpeg(r: ImageReader) {
        val image = r.acquireLatestImage() ?: return
        try {
            val buf = image.planes[0].buffer
            val bytes = ByteArray(buf.remaining())
            buf.get(bytes)
            val name = "SemPR_${stamp()}.jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SemPR")
            }
            val uri = context.contentResolver.insert(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values,
            )
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                main.post { message = "Фото сохранено: Pictures/SemPR/$name" }
            }
        } catch (t: Throwable) {
            main.post { message = "Ошибка сохранения фото: ${t.message}" }
        } finally {
            image.close()
        }
    }

    // ---------- Видео ----------

    fun toggleRecording() {
        if (isRecording) stopRecording() else startRecording()
    }

    @SuppressLint("MissingPermission")
    private fun startRecording() {
        val d = device ?: return
        val opt = option ?: run { message = "Нет доступного формата записи"; return }
        val preview = previewSurface ?: return
        busy = true
        try {
            recordName = "SemPR_${stamp()}.mp4"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, recordName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/SemPR")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values,
            ) ?: throw IllegalStateException("MediaStore не создал файл")
            recordUri = uri
            val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
                ?: throw IllegalStateException("нет доступа к файлу")
            recordPfd = pfd

            val fps = settings.fps
            val bitrate = (opt.bitrate.toLong() * fps / maxOf(1, opt.frameRate))
                .coerceIn(4_000_000L, 400_000_000L).toInt()

            val rec = MediaRecorder(context)
            rec.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            val vp = opt.profile
            if (vp != null) {
                rec.setVideoProfile(vp)
            } else {
                rec.setVideoEncoder(opt.codec)
                rec.setVideoSize(opt.width, opt.height)
                if (opt.codecProfile >= 0 && opt.codecLevel > 0) rec.setVideoEncodingProfileLevel(opt.codecProfile, opt.codecLevel)
            }
            rec.setVideoFrameRate(fps)
            rec.setVideoEncodingBitRate(bitrate)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(48_000)
            rec.setAudioChannels(2)
            rec.setAudioEncodingBitRate(256_000)
            rec.setOrientationHint(mediaOrientation())
            rec.setOutputFile(pfd.fileDescriptor)
            rec.prepare()
            recorder = rec
            val rs = rec.surface
            recorderSurface = rs

            runCatching { session?.close() }
            session = null
            createSession(d, listOf(preview, rs), listOf(preview, rs), CameraDevice.TEMPLATE_RECORD) {
                try {
                    rec.start()
                    isRecording = true
                    recordStartMs = System.currentTimeMillis()
                    busy = false
                } catch (t: Throwable) {
                    message = "Кодер не запустился: ${t.message}"
                    abortRecording()
                }
            }
        } catch (t: Throwable) {
            message = "Запись не началась: ${t.message}"
            abortRecording()
        }
    }

    private fun abortRecording() {
        runCatching { recorder?.reset() }
        runCatching { recorder?.release() }
        recorder = null
        recorderSurface = null
        runCatching { recordPfd?.close() }
        recordPfd = null
        recordUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        recordUri = null
        isRecording = false
        busy = false
        restartPreview()
    }

    private fun stopRecording() {
        val rec = recorder ?: return
        isRecording = false
        var ok = true
        try {
            runCatching { session?.stopRepeating() }
            rec.stop()
        } catch (t: Throwable) {
            ok = false
            message = "Запись слишком короткая или повреждена"
        }
        runCatching { rec.release() }
        recorder = null
        recorderSurface = null
        runCatching { recordPfd?.close() }
        recordPfd = null
        val uri = recordUri
        recordUri = null
        if (uri != null) {
            if (ok) {
                val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                runCatching { context.contentResolver.update(uri, values, null, null) }
                message = "Видео сохранено: Movies/SemPR/$recordName"
                val name = recordName
                val aspect = cropAspect
                val bitrateForCrop = option?.let { (it.bitrate.toLong() * settings.fps / maxOf(1, it.frameRate)).toInt() } ?: 50_000_000
                bg.post {
                    val report = FileInspector.inspect(context, uri, name)
                    main.post {
                        lastReport = report
                        if (aspect > 0f) startCrop(uri, name, aspect, bitrateForCrop)
                    }
                }
            } else {
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
        }
        if (resumed) restartPreview()
    }

    private fun startCrop(src: Uri, name: String, aspect: Float, bitrate: Int) {
        cropJob?.cancel()
        val label = String.format(Locale.US, "%.2f", aspect)
        val outName = name.removeSuffix(".mp4") + "_" + label.replace('.', '-') + ".mp4"
        cropStatus = "Кадрирование $label:1… 0%"
        val job = com.sempr.production.media.CropJob(
            context, src, aspect, outName, bitrate,
            onProgress = { p -> cropStatus = "Кадрирование $label:1… $p%" },
            onDone = { uri, err ->
                cropJob = null
                cropStatus = null
                if (uri != null) {
                    message = "Готов файл $label:1: Movies/SemPR/$outName (оригинал 16:9 сохранён)"
                    bg.post {
                        val r = FileInspector.inspect(context, uri, outName)
                        main.post { lastReport = r }
                    }
                } else {
                    message = "Кадрирование не удалось: $err. Оригинал сохранён."
                }
            },
        )
        cropJob = job
        try {
            job.start()
        } catch (t: Throwable) {
            cropJob = null
            cropStatus = null
            message = "Кадрирование не запустилось: ${t.message}"
        }
    }

    private fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    /** Профиль доступен на текущей камере? null — да, иначе причина. */
    fun profileReason(p: ImageProfile): String? {
        val cam = camera ?: return "нет камеры"
        if (mode == CaptureMode.VIDEO && hdr != HdrMode.SDR && p != ImageProfile.STANDARD) return "в HDR кривую задаёт ${hdr.title}"
        return when (p) {
            ImageProfile.STANDARD -> null
            ImageProfile.REC709 -> if (CameraMetadata.TONEMAP_MODE_PRESET_CURVE in cam.tonemapModes) null else "камера не даёт кривую Rec.709"
            ImageProfile.SEMPR_LOG -> if (CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE in cam.tonemapModes && cam.maxCurvePoints >= 16) null
            else "камера не даёт свою тональную кривую"
        }
    }

    companion object {
        /** Кривая SemPR Log: y = ln(1 + 12x) / ln(13). */
        fun semprLogCurve(maxPoints: Int): android.hardware.camera2.params.TonemapCurve {
            val n = maxPoints.coerceIn(16, 64)
            val pts = FloatArray(n * 2)
            for (i in 0 until n) {
                val x = i / (n - 1f)
                pts[i * 2] = x
                pts[i * 2 + 1] = (ln(1.0 + 12.0 * x) / ln(13.0)).toFloat()
            }
            return android.hardware.camera2.params.TonemapCurve(pts, pts.copyOf(), pts.copyOf())
        }

        /** Шаг ISO для слайдера (логарифмическая шкала). */
        fun isoFromSlider(v: Float, range: Range<Int>): Int {
            val lo = ln(range.lower.toDouble())
            val hi = ln(range.upper.toDouble())
            return kotlin.math.exp(lo + (hi - lo) * v).roundToInt()
        }

        fun sliderFromIso(iso: Int, range: Range<Int>): Float {
            val lo = ln(range.lower.toDouble())
            val hi = ln(range.upper.toDouble())
            return ((ln(iso.toDouble()) - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f)
        }
    }
}
