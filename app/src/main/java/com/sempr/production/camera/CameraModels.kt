package com.sempr.production.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.DynamicRangeProfiles
import android.media.EncoderProfiles
import android.util.Range
import android.util.Size
import com.sempr.production.capabilities.DeviceScanner

enum class CaptureMode(val title: String) { VIDEO("Видео"), PHOTO("Фото") }

/** Режимы динамического диапазона. Показываются только если их поддерживают и камера, и кодер. */
enum class HdrMode(val title: String, val rangeProfile: Long, val hdrFormat: Int) {
    SDR("SDR", DynamicRangeProfiles.STANDARD, EncoderProfiles.VideoProfile.HDR_NONE),
    HLG("HLG", DynamicRangeProfiles.HLG10, EncoderProfiles.VideoProfile.HDR_HLG),
    HDR10("HDR10", DynamicRangeProfiles.HDR10, EncoderProfiles.VideoProfile.HDR_HDR10),
    HDR10_PLUS("HDR10+", DynamicRangeProfiles.HDR10_PLUS, EncoderProfiles.VideoProfile.HDR_HDR10PLUS),
}

enum class WbMode(val title: String, val awb: Int) {
    AUTO("Авто", CameraMetadata.CONTROL_AWB_MODE_AUTO),
    DAYLIGHT("Солнце", CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT),
    CLOUDY("Облачно", CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
    SHADE("Тень", CameraMetadata.CONTROL_AWB_MODE_SHADE),
    INCANDESCENT("Лампа", CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT),
    FLUORESCENT("Люмин.", CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT),
}

enum class StabMode(val title: String) { OFF("Выкл"), EIS("EIS"), PREVIEW("EIS+превью") }

/**
 * Профиль изображения для SDR-записи.
 * STANDARD — обработка производителя; REC709 — стандартная кривая Rec.709 из Camera2;
 * SEMPR_LOG — собственная логарифмическая кривая SemPR (НЕ Samsung Log):
 * y = ln(1 + 12·x) / ln(13), где x — линейный сигнал камеры 0..1.
 */
enum class ImageProfile(val title: String) { STANDARD("Стандарт"), REC709("Rec.709"), SEMPR_LOG("SemPR Log") }

/**
 * Вариант записи. [profile] != null — готовый профиль производителя (EncoderProfiles).
 * [profile] == null — собственная конфигурация HEVC Main10 (запасной путь для HDR),
 * помечается как экспериментальная; результат проверяется FileInspector.
 */
data class RecordingOption(
    val quality: String,
    val width: Int,
    val height: Int,
    val codec: Int,
    val frameRate: Int,
    val bitrate: Int,
    val hdr: HdrMode,
    val profile: EncoderProfiles.VideoProfile?,
    val codecProfile: Int = -1,
    val codecLevel: Int = -1,
    val experimental: Boolean = false,
) {
    val label: String
        get() = "$quality · ${DeviceScanner.codecName(codec)} · ${hdr.title}" + if (experimental) " · эксп." else ""
    val size get() = Size(width, height)
}

data class CameraInfo(
    val id: String,
    val chars: CameraCharacteristics,
    val isFront: Boolean,
    val label: String,
    val eqMm: Int?,
    val sensorOrientation: Int,
    val isoRange: Range<Int>?,
    val exposureRange: Range<Long>?,
    val minFocus: Float,
    val fpsRanges: List<Range<Int>>,
    val manualSensor: Boolean,
    val ois: Boolean,
    val eis: Boolean,
    val previewStab: Boolean,
    val zoomRange: Range<Float>?,
    val rangeProfiles: Set<Long>,
    val awbModes: Set<Int>,
    val afModes: Set<Int>,
    val tonemapModes: Set<Int>,
    val maxCurvePoints: Int,
    val jpegSize: Size?,
    val previewSizes: List<Size>,
    val recorderSizes: List<Size>,
) {
    /** Частоты, для которых есть точный диапазон AE (например 24-24) или ручная экспозиция. */
    fun availableFps(): List<Int> = listOf(24, 25, 30, 48, 50, 60).filter { f ->
        fpsRanges.any { it.lower == f && it.upper == f } ||
            (manualSensor && fpsRanges.any { it.upper >= f })
    }

    fun exactFpsRange(fps: Int): Range<Int>? =
        fpsRanges.firstOrNull { it.lower == fps && it.upper == fps }
            ?: fpsRanges.filter { it.upper == fps }.maxByOrNull { it.lower }
            ?: fpsRanges.filter { it.upper >= fps }.minByOrNull { it.upper }
}

data class ManualSettings(
    val isoAuto: Boolean = true,
    val iso: Int = 100,
    val shutterAuto: Boolean = true,
    val useAngle: Boolean = true,
    val angle: Float = 180f,
    val exposureNs: Long = 20_000_000L,
    val ev: Int = 0,
    val aeLock: Boolean = false,
    val focusAuto: Boolean = true,
    val focusDiopters: Float = 0f,
    val wb: WbMode = WbMode.AUTO,
    val awbLock: Boolean = false,
    val fps: Int = 30,
    val stab: StabMode = StabMode.OFF,
    val ois: Boolean = true,
    val zoom: Float = 1f,
    val profile: ImageProfile = ImageProfile.STANDARD,
)

data class LiveValues(
    val iso: Int? = null,
    val exposureNs: Long? = null,
    val frameDurationNs: Long? = null,
    val focusDiopters: Float? = null,
)

data class FileReport(val title: String, val lines: List<String>)
