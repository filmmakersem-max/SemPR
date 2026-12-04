package com.sempr.production.camera

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.util.Locale

/**
 * Проверка записанного файла (п. 24 ТЗ): что реально оказалось в контейнере,
 * а не то, что было выбрано в интерфейсе.
 */
object FileInspector {

    fun inspect(context: Context, uri: Uri, name: String): FileReport {
        val lines = mutableListOf<String>()
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    lines += videoLines(f, mime)
                    if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) {
                        ex.selectTrack(i)
                        val found = hasHdr10PlusSei(ex)
                        ex.unselectTrack(i)
                        lines += "HDR10+ динамические метаданные (SEI ST 2094-40): " +
                            if (found) "НАЙДЕНЫ ✓" else "не найдены в первых кадрах"
                    }
                } else if (mime.startsWith("audio/")) {
                    val rate = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 0
                    val ch = if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 0
                    lines += "Звук: ${mime.removePrefix("audio/")} · $rate Гц · $ch кан."
                }
                if (f.containsKey(MediaFormat.KEY_DURATION) && mime.startsWith("video/")) {
                    lines += String.format(Locale.US, "Длительность: %.1f с", f.getLong(MediaFormat.KEY_DURATION) / 1e6)
                }
            }
        } catch (t: Throwable) {
            lines += "Не удалось проверить файл: ${t.message}"
        } finally {
            ex.release()
        }
        return FileReport(name, lines)
    }

    private fun videoLines(f: MediaFormat, mime: String): List<String> {
        val out = mutableListOf<String>()
        val w = if (f.containsKey(MediaFormat.KEY_WIDTH)) f.getInteger(MediaFormat.KEY_WIDTH) else 0
        val h = if (f.containsKey(MediaFormat.KEY_HEIGHT)) f.getInteger(MediaFormat.KEY_HEIGHT) else 0
        val codec = when (mime) {
            MediaFormat.MIMETYPE_VIDEO_HEVC -> "HEVC"
            MediaFormat.MIMETYPE_VIDEO_AVC -> "H.264"
            MediaFormat.MIMETYPE_VIDEO_AV1 -> "AV1"
            else -> mime
        }
        out += "Видео: $codec · ${w}×${h}"
        if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) {
            val fr = runCatching { f.getNumber(MediaFormat.KEY_FRAME_RATE)?.toFloat() }.getOrNull()
            if (fr != null) out += String.format(Locale.US, "Частота кадров (в контейнере): %.2f", fr)
        }
        if (f.containsKey(MediaFormat.KEY_PROFILE)) {
            val p = f.getInteger(MediaFormat.KEY_PROFILE)
            val pn = if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) when (p) {
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain -> "Main (8 бит)"
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 -> "Main10 (10 бит)"
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 -> "Main10 HDR10"
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus -> "Main10 HDR10+"
                else -> "профиль $p"
            } else "профиль $p"
            out += "Профиль: $pn"
        }
        if (f.containsKey(MediaFormat.KEY_COLOR_STANDARD)) {
            out += "Цветовое пространство: " + when (f.getInteger(MediaFormat.KEY_COLOR_STANDARD)) {
                MediaFormat.COLOR_STANDARD_BT709 -> "Rec.709"
                MediaFormat.COLOR_STANDARD_BT2020 -> "Rec.2020"
                MediaFormat.COLOR_STANDARD_BT601_PAL, MediaFormat.COLOR_STANDARD_BT601_NTSC -> "Rec.601"
                else -> "другое"
            }
        }
        if (f.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
            out += "Передаточная функция: " + when (f.getInteger(MediaFormat.KEY_COLOR_TRANSFER)) {
                MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> "SDR (gamma)"
                MediaFormat.COLOR_TRANSFER_ST2084 -> "PQ (SMPTE ST 2084)"
                MediaFormat.COLOR_TRANSFER_HLG -> "HLG"
                MediaFormat.COLOR_TRANSFER_LINEAR -> "линейная"
                else -> "другая"
            }
        }
        if (f.containsKey(MediaFormat.KEY_COLOR_RANGE)) {
            out += "Диапазон: " + if (f.getInteger(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_FULL) "Full" else "Limited"
        }
        out += "Статические HDR-метаданные: " + if (f.containsKey(MediaFormat.KEY_HDR_STATIC_INFO)) "есть" else "нет"
        return out
    }

    /**
     * Ищет SEI user_data_registered_itu_t_t35 с подписью HDR10+:
     * country 0xB5, provider 0x003C, oriented 0x0001, application_identifier 4.
     */
    private fun hasHdr10PlusSei(ex: MediaExtractor): Boolean {
        val sig = byteArrayOf(0xB5.toByte(), 0x00, 0x3C, 0x00, 0x01, 0x04)
        val buf = ByteBuffer.allocate(24 * 1024 * 1024)
        var samples = 0
        while (samples < 12) {
            buf.clear()
            val n = ex.readSampleData(buf, 0)
            if (n <= 0) break
            val arr = buf.array()
            var i = 0
            while (i <= n - sig.size) {
                var match = true
                for (k in sig.indices) if (arr[i + k] != sig[k]) { match = false; break }
                if (match) return true
                i++
            }
            samples++
            if (!ex.advance()) break
        }
        return false
    }
}
