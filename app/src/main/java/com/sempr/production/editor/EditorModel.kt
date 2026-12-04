package com.sempr.production.editor

import android.content.Context
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.media3.common.Effect
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SingleColorLut
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import kotlin.math.roundToInt

/** Клип на таймлайне. Исходный файл не меняется — храним точки входа/выхода и параметры. */
data class Clip(
    val id: Long,
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val startMs: Long,
    val endMs: Long,
    /** Размер кадра с учётом поворота из метаданных. */
    val width: Int,
    val height: Int,
    val fps: Float,
    val isHdr: Boolean,
    val hdrLabel: String,
    val thumbs: List<ImageBitmap>,
    val rotation: Int = 0,
    val flip: Boolean = false,
    val muted: Boolean = false,
) {
    val lengthMs get() = endMs - startMs

    fun effects(): List<Effect> =
        if (rotation == 0 && !flip) emptyList()
        else listOf(
            ScaleAndRotateTransformation.Builder()
                .setRotationDegrees(rotation.toFloat())
                .setScale(if (flip) -1f else 1f, 1f)
                .build(),
        )
}

/** Цвет проекта: реальные GPU-эффекты Media3, одинаковые в превью и экспорте. */
data class Grade(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f,
    val lutName: String? = null,
    val lutCube: Array<Array<IntArray>>? = null,
    val lutStrength: Float = 1f,
) {
    val hasLut get() = lutCube != null && lutStrength > 0.001f
    val hasAdjust get() = brightness != 0f || contrast != 0f || saturation != 0f || temperature != 0f
    val isNeutral get() = !hasLut && !hasAdjust

    fun effects(): List<Effect> {
        val list = mutableListOf<Effect>()
        val cube = lutCube
        if (cube != null && lutStrength > 0.001f) list += SingleColorLut.createFromCube(CubeLut.blend(cube, lutStrength))
        if (temperature != 0f) {
            list += RgbAdjustment.Builder()
                .setRedScale(1f + 0.18f * temperature)
                .setBlueScale(1f - 0.18f * temperature)
                .build()
        }
        if (saturation != 0f) list += HslAdjustment.Builder().adjustSaturation(saturation).build()
        if (contrast != 0f) list += Contrast(contrast)
        if (brightness != 0f) list += Brightness(brightness)
        return list
    }

    override fun equals(other: Any?): Boolean = other is Grade &&
        brightness == other.brightness && contrast == other.contrast && saturation == other.saturation &&
        temperature == other.temperature && lutName == other.lutName && lutStrength == other.lutStrength &&
        lutCube === other.lutCube

    override fun hashCode(): Int = listOf(brightness, contrast, saturation, temperature, lutName, lutStrength).hashCode()
}

object MediaProbe {
    fun load(context: Context, uri: Uri, id: Long): Clip? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            if (dur <= 0) return null
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            val frames = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toFloatOrNull()
            val fps = if (frames != null && frames > 0) frames * 1000f / dur else 30f
            var hdr = false
            var label = "SDR"
            if (Build.VERSION.SDK_INT >= 30) {
                when (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()) {
                    MediaFormat.COLOR_TRANSFER_ST2084 -> { hdr = true; label = "HDR10" }
                    MediaFormat.COLOR_TRANSFER_HLG -> { hdr = true; label = "HLG" }
                }
            }
            val count = (dur / 1000L).toInt().coerceIn(3, 30)
            val thumbs = (0 until count).mapNotNull { i ->
                val t = dur * 1000L * i / count
                runCatching {
                    r.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 120, 120)?.asImageBitmap()
                }.getOrNull()
            }
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "клип"
            Clip(id, uri, name, dur, 0L, dur, w, h, fps, hdr, label, thumbs)
        } catch (t: Throwable) {
            null
        } finally {
            runCatching { r.release() }
        }
    }
}

/** Разбор .cube (Adobe/Resolve) и встроенные LUT. */
object CubeLut {
    const val SEMPR_LOG_NAME = "SemPR Log → Rec.709"

    class Result(val name: String, val size: Int, val cube: Array<Array<IntArray>>)

    /** Технический LUT: обратная кривая SemPR Log + OETF Rec.709. */
    fun semprLogToRec709(size: Int = 33): Array<Array<IntArray>> {
        val map = IntArray(size) { i ->
            val y = i / (size - 1.0)
            val lin = (Math.exp(y * Math.log(13.0)) - 1.0) / 12.0
            val v = if (lin < 0.018) 4.5 * lin else 1.099 * Math.pow(lin, 0.45) - 0.099
            (v.coerceIn(0.0, 1.0) * 255.0).roundToInt()
        }
        return Array(size) { r -> Array(size) { g -> IntArray(size) { b -> pack(map[r], map[g], map[b]) } } }
    }

    /** Смешивание LUT с нейтральным — регулировка интенсивности 0..1. */
    fun blend(cube: Array<Array<IntArray>>, k: Float): Array<Array<IntArray>> {
        if (k >= 0.999f) return cube
        val n = cube.size
        val step = 255f / (n - 1)
        return Array(n) { r -> Array(n) { g -> IntArray(n) { b ->
            val v = cube[r][g][b]
            val lr = (r * step + (((v shr 16) and 0xFF) - r * step) * k).roundToInt()
            val lg = (g * step + (((v shr 8) and 0xFF) - g * step) * k).roundToInt()
            val lb = (b * step + ((v and 0xFF) - b * step) * k).roundToInt()
            pack(lr, lg, lb)
        } } }
    }

    private fun pack(r: Int, g: Int, b: Int) =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    fun parse(text: Sequence<String>, fallbackName: String): Result {
        var size = 0
        var title = fallbackName
        val values = ArrayList<FloatArray>()
        text.forEach { raw ->
            val line = raw.trim()
            when {
                line.isEmpty() || line.startsWith("#") -> {}
                line.startsWith("TITLE") -> title = line.substringAfter("TITLE").trim().trim('"').ifEmpty { fallbackName }
                line.startsWith("LUT_3D_SIZE") -> size = line.split(Regex("\\s+"))[1].toInt()
                line.startsWith("LUT_1D_SIZE") -> error("1D LUT пока не поддерживается")
                line[0].isLetter() -> {}
                else -> {
                    val p = line.split(Regex("\\s+"))
                    if (p.size >= 3) values += floatArrayOf(p[0].toFloat(), p[1].toFloat(), p[2].toFloat())
                }
            }
        }
        require(size in 2..65) { "неподдерживаемый размер LUT: $size" }
        require(values.size == size * size * size) { "ожидалось ${size * size * size} строк, найдено ${values.size}" }
        val cube = Array(size) { Array(size) { IntArray(size) } }
        for (i in values.indices) {
            val r = i % size
            val g = (i / size) % size
            val b = i / (size * size)
            val v = values[i]
            cube[r][g][b] = pack(
                (v[0].coerceIn(0f, 1f) * 255f).roundToInt(),
                (v[1].coerceIn(0f, 1f) * 255f).roundToInt(),
                (v[2].coerceIn(0f, 1f) * 255f).roundToInt(),
            )
        }
        return Result(title, size, cube)
    }
}

/** Библиотека LUT: импортированные .cube хранятся внутри приложения и доступны всегда. */
object LutStore {
    private fun dir(context: Context) = File(context.filesDir, "luts").also { it.mkdirs() }

    fun list(context: Context): List<File> =
        dir(context).listFiles { f -> f.name.endsWith(".cube", ignoreCase = true) }?.sortedBy { it.name.lowercase() } ?: emptyList()

    /** Копирует и проверяет .cube. Возвращает сохранённый файл. */
    fun import(context: Context, uri: Uri, displayName: String?): File {
        val base = (displayName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "lut").substringAfterLast(':')
        val name = (if (base.endsWith(".cube", true)) base else "$base.cube").replace(Regex("[^\\p{L}\\p{N} ._-]"), "_")
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("файл не открывается")
        CubeLut.parse(text.lineSequence(), name) // проверка до сохранения
        val out = File(dir(context), name)
        out.writeText(text)
        return out
    }

    fun load(file: File): CubeLut.Result =
        BufferedReader(InputStreamReader(file.inputStream())).use { CubeLut.parse(it.lineSequence(), file.nameWithoutExtension) }
}
