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
import androidx.media3.effect.SingleColorLut
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.roundToInt

/** Клип на таймлайне. Исходный файл никогда не меняется — храним только точки входа/выхода. */
data class Clip(
    val id: Long,
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val startMs: Long,
    val endMs: Long,
    val width: Int,
    val height: Int,
    val isHdr: Boolean,
    val hdrLabel: String,
    val thumbs: List<ImageBitmap>,
) {
    val lengthMs get() = endMs - startMs
}

/** Цветокоррекция проекта. Каждый параметр — реальный GPU-эффект Media3, одинаковый в превью и экспорте. */
data class Grade(
    val brightness: Float = 0f,   // -1..1
    val contrast: Float = 0f,     // -1..1
    val saturation: Float = 0f,   // -100..100
    val temperature: Float = 0f,  // -1 (холодно) .. 1 (тепло)
    val lutName: String? = null,
    val lutCube: Array<Array<IntArray>>? = null,
    val lutOn: Boolean = true,
) {
    val isNeutral get() = brightness == 0f && contrast == 0f && saturation == 0f && temperature == 0f && (lutCube == null || !lutOn)

    fun effects(): List<Effect> {
        val list = mutableListOf<Effect>()
        val cube = lutCube
        if (cube != null && lutOn) list += SingleColorLut.createFromCube(cube)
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
        temperature == other.temperature && lutName == other.lutName && lutOn == other.lutOn && lutCube === other.lutCube

    override fun hashCode(): Int = listOf(brightness, contrast, saturation, temperature, lutName, lutOn).hashCode()
}

object MediaProbe {
    fun load(context: Context, uri: Uri, id: Long): Clip? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            var hdr = false
            var label = "SDR"
            if (Build.VERSION.SDK_INT >= 30) {
                when (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()) {
                    MediaFormat.COLOR_TRANSFER_ST2084 -> { hdr = true; label = "HDR PQ" }
                    MediaFormat.COLOR_TRANSFER_HLG -> { hdr = true; label = "HLG" }
                }
            }
            val thumbs = (0 until 6).mapNotNull { i ->
                val t = dur * 1000L * i / 6
                runCatching {
                    r.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 90)?.asImageBitmap()
                }.getOrNull()
            }
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "клип"
            Clip(id, uri, name, dur, 0L, dur, w, h, hdr, label, thumbs)
        } catch (t: Throwable) {
            null
        } finally {
            runCatching { r.release() }
        }
    }
}

/** Разбор .cube (Adobe/Resolve). Поддерживается 3D LUT до 65³. */
object CubeLut {
    const val SEMPR_LOG_NAME = "SemPR Log → Rec.709 (33³)"

    /** Встроенный технический LUT: обратная кривая SemPR Log + OETF Rec.709. */
    fun semprLogToRec709(size: Int = 33): Array<Array<IntArray>> {
        val map = IntArray(size) { i ->
            val y = i / (size - 1.0)
            val lin = (Math.exp(y * Math.log(13.0)) - 1.0) / 12.0
            val v = if (lin < 0.018) 4.5 * lin else 1.099 * Math.pow(lin, 0.45) - 0.099
            (v.coerceIn(0.0, 1.0) * 255.0).roundToInt()
        }
        return Array(size) { r -> Array(size) { g -> IntArray(size) { b ->
            (0xFF shl 24) or (map[r] shl 16) or (map[g] shl 8) or map[b]
        } } }
    }

    class Result(val name: String, val size: Int, val cube: Array<Array<IntArray>>)

    fun parse(context: Context, uri: Uri, fallbackName: String): Result {
        val input = context.contentResolver.openInputStream(uri) ?: error("файл не открывается")
        var size = 0
        var title = fallbackName
        val values = ArrayList<FloatArray>()
        BufferedReader(InputStreamReader(input)).use { br ->
            br.lineSequence().forEach { raw ->
                val line = raw.trim()
                when {
                    line.isEmpty() || line.startsWith("#") -> {}
                    line.startsWith("TITLE") -> title = line.substringAfter("TITLE").trim().trim('"').ifEmpty { fallbackName }
                    line.startsWith("LUT_3D_SIZE") -> size = line.split(Regex("\\s+"))[1].toInt()
                    line.startsWith("LUT_1D_SIZE") -> error("1D LUT пока не поддерживается")
                    line[0].isLetter() -> {} // DOMAIN_MIN/MAX и др.
                    else -> {
                        val p = line.split(Regex("\\s+"))
                        if (p.size >= 3) values += floatArrayOf(p[0].toFloat(), p[1].toFloat(), p[2].toFloat())
                    }
                }
            }
        }
        require(size in 2..65) { "неподдерживаемый размер LUT: $size" }
        require(values.size == size * size * size) { "ожидалось ${size * size * size} строк, найдено ${values.size}" }
        // В .cube быстрее всего меняется R, затем G, затем B. Media3 ждёт cube[R][G][B].
        val cube = Array(size) { Array(size) { IntArray(size) } }
        for (i in values.indices) {
            val r = i % size
            val g = (i / size) % size
            val b = i / (size * size)
            val v = values[i]
            val ri = (v[0].coerceIn(0f, 1f) * 255f).roundToInt()
            val gi = (v[1].coerceIn(0f, 1f) * 255f).roundToInt()
            val bi = (v[2].coerceIn(0f, 1f) * 255f).roundToInt()
            cube[r][g][b] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
        }
        return Result(title, size, cube)
    }
}
