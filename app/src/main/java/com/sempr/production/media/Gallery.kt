package com.sempr.production.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File

object Gallery {
    /** Копирует готовый файл в Movies/SemPR. Возвращает Uri или null. */
    fun saveVideo(context: Context, file: File, name: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/SemPR")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            file.delete()
            uri
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            null
        }
    }
}

/**
 * Настоящее кадрирование файла под соотношение (например 2.39:1) с сохранением HDR.
 * Исходный файл не трогается — создаётся отдельный файл с суффиксом.
 * Вызывать с главного потока.
 */
class CropJob(
    private val context: Context,
    private val source: Uri,
    private val aspect: Float,
    private val name: String,
    private val bitrate: Int,
    private val onProgress: (Int) -> Unit,
    private val onDone: (Uri?, String?) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var transformer: Transformer? = null
    private val out = File(context.cacheDir, "sempr_crop_${System.currentTimeMillis()}.mp4")

    fun start() {
        val item = EditedMediaItem.Builder(MediaItem.fromUri(source))
            .setEffects(Effects(emptyList(), listOf(Presentation.createForAspectRatio(aspect, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))))
            .build()
        val composition = Composition.Builder(EditedMediaItemSequence(listOf(item)))
            .setHdrMode(Composition.HDR_MODE_KEEP_HDR)
            .build()
        val encoder = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
            .build()
        val t = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H265)
            .setEncoderFactory(encoder)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    transformer = null
                    Thread {
                        val uri = Gallery.saveVideo(context, out, name)
                        main.post { onDone(uri, if (uri == null) "не удалось сохранить" else null) }
                    }.start()
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    transformer = null
                    out.delete()
                    onDone(null, exportException.errorCodeName)
                }
            })
            .build()
        transformer = t
        t.start(composition, out.absolutePath)
        poll()
    }

    private fun poll() {
        val t = transformer ?: return
        val h = ProgressHolder()
        if (t.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(h.progress)
        main.postDelayed({ poll() }, 300)
    }

    fun cancel() {
        transformer?.cancel()
        transformer = null
        out.delete()
    }
}
