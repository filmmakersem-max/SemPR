package com.sempr.production.capabilities

import android.app.ActivityManager
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.display.DisplayManager
import android.media.CamcorderProfile
import android.media.EncoderProfiles
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaRecorder
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.os.storage.StorageManager
import android.view.Display
import com.sempr.production.ui.theme.FeatureStatus
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class CapRow(val label: String, val value: String, val status: FeatureStatus? = null)
data class CapSection(val title: String, val rows: List<CapRow>)

/** Диагностика устройства (п. 2 ТЗ). Показывает только то, что реально сообщает система. */
object DeviceScanner {

    fun scan(context: Context): List<CapSection> {
        val out = mutableListOf<CapSection>()
        out += safe("Устройство") { deviceSection(context) }
        val cm = context.getSystemService(CameraManager::class.java)
        val ids = runCatching { cm.cameraIdList.toList() }.getOrDefault(emptyList())
        for (id in ids) out += safe("Камера $id") { cameraSection(cm, id) }
        out += safe("Видеокодеки") { codecSection() }
        out += safe("Дисплей") { displaySection(context) }
        return out
    }

    private fun safe(title: String, block: () -> CapSection): CapSection =
        runCatching(block).getOrElse {
            CapSection(title, listOf(CapRow("Ошибка чтения", it.message ?: it.javaClass.simpleName, FeatureStatus.UNSUPPORTED)))
        }

    fun toText(sections: List<CapSection>): String = buildString {
        appendLine("SemPR — Device Capabilities")
        for (s in sections) {
            appendLine()
            appendLine("== ${s.title} ==")
            for (r in s.rows) {
                append("${r.label}: ${r.value}")
                r.status?.let { append(" [${it.title}]") }
                appendLine()
            }
        }
    }

    private fun yes(b: Boolean) = if (b) FeatureStatus.FULL else FeatureStatus.UNSUPPORTED
    private fun yn(b: Boolean) = if (b) "да" else "нет"
    private fun gb(bytes: Long) = String.format(Locale.US, "%.1f ГБ", bytes / 1_073_741_824.0)

    private fun deviceSection(context: Context): CapSection {
        val rows = mutableListOf<CapRow>()
        rows += CapRow("Модель", "${Build.MANUFACTURER} ${Build.MODEL}")
        rows += CapRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        rows += CapRow("Процессор", "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
        val mi = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(mi)
        rows += CapRow("Оперативная память", gb(mi.totalMem))
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val fs = StatFs(dir.path)
        rows += CapRow("Свободно в памяти", "${gb(fs.availableBytes)} из ${gb(fs.totalBytes)}")
        val sm = context.getSystemService(StorageManager::class.java)
        val removable = sm.storageVolumes.count { it.isRemovable }
        rows += CapRow("Внешние накопители (USB/SD)", if (removable > 0) "подключено: $removable" else "не подключены",
            if (removable > 0) FeatureStatus.FULL else null)
        val pm = context.getSystemService(PowerManager::class.java)
        rows += CapRow("Тепловой статус", thermalName(pm.currentThermalStatus))
        return CapSection("Устройство", rows)
    }

    fun thermalName(s: Int): String = when (s) {
        PowerManager.THERMAL_STATUS_NONE -> "норма"
        PowerManager.THERMAL_STATUS_LIGHT -> "лёгкий нагрев"
        PowerManager.THERMAL_STATUS_MODERATE -> "умеренный нагрев"
        PowerManager.THERMAL_STATUS_SEVERE -> "сильный нагрев"
        PowerManager.THERMAL_STATUS_CRITICAL -> "критический"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "аварийный"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "отключение"
        else -> "неизвестно"
    }

    private fun cameraSection(cm: CameraManager, id: String): CapSection {
        val c = cm.getCameraCharacteristics(id)
        val rows = mutableListOf<CapRow>()
        val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
            CameraMetadata.LENS_FACING_BACK -> "задняя"
            CameraMetadata.LENS_FACING_FRONT -> "фронтальная"
            CameraMetadata.LENS_FACING_EXTERNAL -> "внешняя"
            else -> "?"
        }
        rows += CapRow("Расположение", facing)
        val level = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL 3"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "?"
        }
        rows += CapRow("Уровень Camera2", level)

        val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        fun has(x: Int) = caps.contains(x)
        val manual = has(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
        rows += CapRow("Ручная экспозиция (ISO/выдержка)", yn(manual), yes(manual))
        rows += CapRow("RAW", yn(has(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)),
            yes(has(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)))
        val tenBit = Build.VERSION.SDK_INT >= 33 &&
            has(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT)
        rows += CapRow("10-бит вывод камеры", yn(tenBit), yes(tenBit))
        val highSpeed = has(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO)
        rows += CapRow("Высокоскоростное видео", yn(highSpeed), if (highSpeed) FeatureStatus.HARDWARE else FeatureStatus.UNSUPPORTED)
        if (has(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)) {
            rows += CapRow("Логическая мультикамера", "физические ID: ${c.physicalCameraIds.joinToString()}")
        }

        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        val sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        if (focal != null && sensor != null) {
            val diag = sqrt(sensor.width * sensor.width + sensor.height * sensor.height)
            rows += CapRow("Фокусное расстояние", focal.joinToString { f ->
                String.format(Locale.US, "%.2f мм (≈%d мм экв.)", f, (f * 43.27f / diag).roundToInt())
            })
            rows += CapRow("Сенсор", String.format(Locale.US, "%.2f × %.2f мм", sensor.width, sensor.height))
        }
        c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.let { a ->
            rows += CapRow("Физическая диафрагма", a.joinToString { "f/$it" } + if (a.size == 1) " (фиксированная)" else "")
        }
        c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)?.let {
            rows += CapRow("Разрешение сенсора", "${it.width}×${it.height} (${(it.width.toLong() * it.height / 1_000_000)} Мп)")
        }
        c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { rows += CapRow("ISO", "${it.lower}–${it.upper}") }
        c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let {
            rows += CapRow("Выдержка", "${shutter(it.lower)} – ${shutter(it.upper)}")
        }
        c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)?.let {
            rows += CapRow("Ручной фокус", if (it > 0f) String.format(Locale.US, "да (до %.1f диоптрий)", it) else "нет (фикс-фокус)",
                yes(it > 0f))
        }
        if (Build.VERSION.SDK_INT >= 30) {
            c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let {
                rows += CapRow("Зум логической камеры", String.format(Locale.US, "%.1f× – %.1f×", it.lower, it.upper))
            }
        }
        c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.let { r ->
            rows += CapRow("Диапазоны FPS", r.joinToString { "${it.lower}-${it.upper}" })
        }
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        if (map != null) {
            val vs = map.getOutputSizes(MediaRecorder::class.java)?.sortedByDescending { it.width * it.height }
            if (vs != null) rows += CapRow("Размеры видеопотока", vs.take(8).joinToString { "${it.width}×${it.height}" })
            if (highSpeed) {
                rows += CapRow("High-speed FPS", map.highSpeedVideoFpsRanges.joinToString { "${it.lower}-${it.upper}" })
            }
        }
        val ois = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            ?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
        rows += CapRow("Оптическая стабилизация (OIS)", yn(ois), yes(ois))
        val eisModes = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: IntArray(0)
        val eis = eisModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON)
        rows += CapRow("Электронная стабилизация (EIS)", yn(eis), yes(eis))
        if (Build.VERSION.SDK_INT >= 33) {
            val prev = eisModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION)
            rows += CapRow("Стабилизация превью", yn(prev), yes(prev))
        }
        if (Build.VERSION.SDK_INT >= 33) {
            val profiles = c.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)?.supportedProfiles
            rows += CapRow("HDR-профили камеры", profiles?.joinToString { rangeProfileName(it) } ?: "только SDR")
        }
        rows += encoderProfilesRows(id)
        return CapSection("Камера $id", rows)
    }

    private fun encoderProfilesRows(id: String): List<CapRow> {
        val rows = mutableListOf<CapRow>()
        val qualities = listOf(
            CamcorderProfile.QUALITY_8KUHD to "8K",
            CamcorderProfile.QUALITY_4KDCI to "4K DCI",
            CamcorderProfile.QUALITY_2160P to "4K UHD",
            CamcorderProfile.QUALITY_QHD to "1440p",
            CamcorderProfile.QUALITY_2K to "2K",
            CamcorderProfile.QUALITY_1080P to "1080p",
            CamcorderProfile.QUALITY_720P to "720p",
        )
        for ((q, name) in qualities) {
            val ep = runCatching { CamcorderProfile.getAll(id, q) }.getOrNull() ?: continue
            val list = ep.videoProfiles.filterNotNull().joinToString(" | ") { describeProfile(it) }
            if (list.isNotEmpty()) rows += CapRow("Запись $name", list, FeatureStatus.HARDWARE)
        }
        if (rows.isEmpty()) rows += CapRow("Профили записи", "система не сообщила", FeatureStatus.UNSUPPORTED)
        return rows
    }

    fun describeProfile(p: EncoderProfiles.VideoProfile): String {
        val sb = StringBuilder("${p.width}×${p.height} ${codecName(p.codec)} ${p.frameRate}к/с ${p.bitrate / 1_000_000} Мбит/с")
        if (Build.VERSION.SDK_INT >= 33) {
            sb.append(" ${p.bitDepth}бит")
            sb.append(" ").append(hdrFormatName(p.hdrFormat))
        }
        return sb.toString()
    }

    fun codecName(codec: Int): String = when (codec) {
        MediaRecorder.VideoEncoder.H264 -> "H.264"
        MediaRecorder.VideoEncoder.HEVC -> "HEVC"
        MediaRecorder.VideoEncoder.VP8 -> "VP8"
        MediaRecorder.VideoEncoder.VP9 -> "VP9"
        MediaRecorder.VideoEncoder.AV1 -> "AV1"
        MediaRecorder.VideoEncoder.DOLBY_VISION -> "Dolby Vision"
        else -> "кодек $codec"
    }

    fun hdrFormatName(f: Int): String = when (f) {
        EncoderProfiles.VideoProfile.HDR_NONE -> "SDR"
        EncoderProfiles.VideoProfile.HDR_HLG -> "HLG"
        EncoderProfiles.VideoProfile.HDR_HDR10 -> "HDR10"
        EncoderProfiles.VideoProfile.HDR_HDR10PLUS -> "HDR10+"
        EncoderProfiles.VideoProfile.HDR_DOLBY_VISION -> "Dolby Vision"
        else -> "HDR?"
    }

    fun rangeProfileName(p: Long): String = when (p) {
        DynamicRangeProfiles.STANDARD -> "SDR"
        DynamicRangeProfiles.HLG10 -> "HLG"
        DynamicRangeProfiles.HDR10 -> "HDR10"
        DynamicRangeProfiles.HDR10_PLUS -> "HDR10+"
        else -> "Dolby Vision/др. ($p)"
    }

    fun shutter(ns: Long): String =
        if (ns >= 300_000_000L) String.format(Locale.US, "%.1f с", ns / 1e9)
        else "1/${(1e9 / ns).roundToInt()}"

    private fun codecSection(): CapSection {
        val rows = mutableListOf<CapRow>()
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        for (info in infos) {
            if (!info.isEncoder) continue
            for (type in info.supportedTypes) {
                if (!type.startsWith("video/")) continue
                val pl = runCatching { info.getCapabilitiesForType(type).profileLevels }.getOrDefault(emptyArray())
                val profiles = pl.map { it.profile }.toSet()
                val flags = mutableListOf<String>()
                if (type == "video/hevc") {
                    if (MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 in profiles) flags += "Main10"
                    if (MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 in profiles) flags += "HDR10"
                    if (MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus in profiles) flags += "HDR10+"
                }
                val hw = if (info.isHardwareAccelerated) "аппаратный" else "программный"
                rows += CapRow(type.removePrefix("video/").uppercase(Locale.US),
                    "${info.name} · $hw" + if (flags.isNotEmpty()) " · ${flags.joinToString()}" else "",
                    if (info.isHardwareAccelerated) FeatureStatus.HARDWARE else FeatureStatus.SOFTWARE)
            }
        }
        return CapSection("Видеокодеки (энкодеры)", rows)
    }

    @Suppress("DEPRECATION")
    private fun displaySection(context: Context): CapSection {
        val rows = mutableListOf<CapRow>()
        val d = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            ?: return CapSection("Дисплей", listOf(CapRow("Дисплей", "нет данных")))
        rows += CapRow("HDR-дисплей", yn(d.isHdr), yes(d.isHdr))
        rows += CapRow("Широкий цветовой охват", yn(d.isWideColorGamut))
        d.hdrCapabilities?.let { h ->
            val types = h.supportedHdrTypes.map {
                when (it) {
                    Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                    Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                    Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
                    Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
                    else -> "тип $it"
                }
            }
            rows += CapRow("Форматы HDR экрана", types.joinToString().ifEmpty { "нет" })
            if (h.desiredMaxLuminance > 0) {
                rows += CapRow("Пиковая яркость (по системе)", "${h.desiredMaxLuminance.roundToInt()} нит")
            }
        }
        rows += CapRow("Частоты обновления", d.supportedModes.map { it.refreshRate.roundToInt() }.distinct().sorted().joinToString { "$it Гц" })
        return CapSection("Дисплей", rows)
    }
}
