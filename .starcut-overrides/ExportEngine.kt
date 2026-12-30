package com.example.videostar.engine

import android.content.Context
import android.graphics.Matrix
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbFilter
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** Timeline-aware export for the effect types currently represented by ClipLayer. */
@UnstableApi
class ExportEngine(private val context: Context) {
    fun export1080p(source: Uri, effectIds: List<String>, callback: (Result<File>) -> Unit): File =
        export(source, emptyList(), effectIds, callback)

    fun exportProject(source: Uri, project: EditProject, callback: (Result<File>) -> Unit): File =
        export(source, project.layers, emptyList(), callback)

    private fun export(source: Uri, layers: List<ClipLayer>, legacyEffectIds: List<String>, callback: (Result<File>) -> Unit): File {
        val output = File(context.getExternalFilesDir(null), "StarCut_${System.currentTimeMillis()}.mp4")
        val effects = mutableListOf<Effect>()
        effects += Presentation.createForWidthAndHeight(1920, 1080, Presentation.LAYOUT_SCALE_TO_FIT)
        val ids = legacyEffectIds + layers.map { it.title.lowercase().replace(' ', '_') }
        if (ids.any { it in setOf("mono", "grayscale", "comic", "manga") }) effects += RgbFilter.createGrayscaleFilter()
        if ("invert" in ids) effects += RgbFilter.createInvertedFilter()

        val transforms = layers.filter { layer ->
            layer.visible && layer.durationMs > 0 &&
                layer.title.lowercase().replace(' ', '_') in setOf(
                    "shake", "zoom_in", "zoom_out", "rotate", "spin", "mirror_x", "mirror_y", "flip_x", "flip_y"
                )
        }
        if (transforms.isNotEmpty()) effects += timelineTransform(transforms)

        val item = EditedMediaItem.Builder(MediaItem.fromUri(source))
            .setEffects(Effects(emptyList(), effects)).build()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: ExportResult) {
                    callback(Result.success(output))
                }
                override fun onError(composition: androidx.media3.transformer.Composition, exportResult: ExportResult, exportException: ExportException) {
                    output.delete()
                    callback(Result.failure(exportException))
                }
            }).build()
        transformer.start(item, output.absolutePath)
        return output
    }

    private fun timelineTransform(layers: List<ClipLayer>): MatrixTransformation =
        object : MatrixTransformation {
            override fun getMatrix(presentationTimeUs: Long): Matrix {
                val timeMs = presentationTimeUs / 1_000L
                val combined = Matrix()
                layers.forEach { layer ->
                    if (timeMs < layer.startMs || timeMs > layer.endMs) return@forEach
                    val duration = (layer.endMs - layer.startMs).coerceAtLeast(1L)
                    val progress = ((timeMs - layer.startMs).toFloat() / duration).coerceIn(0f, 1f)
                    val envelope = if (layer.keyframes.isNotEmpty()) {
                        CurveMath.value(layer.keyframes, timeMs - layer.startMs).coerceIn(0f, 1f)
                    } else sin(progress * PI).toFloat().coerceAtLeast(0f)
                    val id = layer.title.lowercase().replace(' ', '_')
                    val transform = Matrix()
                    when (id) {
                        "shake" -> {
                            val phase = timeMs.toDouble() * (2.0 * PI * 8.0 / 1000.0)
                            transform.setScale(1.025f, 1.025f)
                            transform.postRotate((sin(phase * .73) * 2.0 * envelope).toFloat())
                            transform.postTranslate((sin(phase) * 18.0 * envelope).toFloat(), (sin(phase * 1.31) * 14.0 * envelope).toFloat())
                        }
                        "zoom_in" -> {
                            val scale = 1f + .35f * progress * envelope
                            transform.setScale(scale, scale)
                        }
                        "zoom_out" -> {
                            val scale = 1f + .35f * (1f - progress) * envelope
                            transform.setScale(scale, scale)
                        }
                        "rotate", "spin" -> transform.postRotate(360f * progress * envelope)
                        "mirror_x", "flip_x" -> transform.setScale(-1f, 1f)
                        "mirror_y", "flip_y" -> transform.setScale(1f, -1f)
                    }
                    combined.postConcat(transform)
                }
                return combined
            }
        }
}
