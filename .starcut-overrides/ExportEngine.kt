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

/** Encodes supported timeline effects into the actual MP4 stream. */
@UnstableApi
class ExportEngine(private val context: Context) {
    fun export1080p(source: Uri, effectIds: List<String>, callback: (Result<File>) -> Unit): File =
        export(source, emptyList(), effectIds, callback)

    fun exportProject(source: Uri, project: EditProject, callback: (Result<File>) -> Unit): File =
        export(source, project.layers, emptyList(), callback)

    private fun export(
        source: Uri,
        layers: List<ClipLayer>,
        legacyEffectIds: List<String>,
        callback: (Result<File>) -> Unit
    ): File {
        val output = File(context.getExternalFilesDir(null), "StarCut_${System.currentTimeMillis()}.mp4")
        val videoEffects = mutableListOf<Effect>()
        videoEffects += Presentation.createForWidthAndHeight(1920, 1080, Presentation.LAYOUT_SCALE_TO_FIT)

        val effectIds = legacyEffectIds + layers.mapNotNull { it.effectId }
        if (effectIds.any { it == "mono" || it == "comic" || it == "manga" }) {
            videoEffects += RgbFilter.createGrayscaleFilter()
        }
        if ("invert" in effectIds) videoEffects += RgbFilter.createInvertedFilter()

        val transformLayers = layers.filter {
            it.visible && it.durationMs > 0 && it.effectId in setOf(
                "shake", "zoom_in", "zoom_out", "rotate", "spin", "mirror_x", "mirror_y", "flip_x", "flip_y"
            )
        }
        if (transformLayers.isNotEmpty()) videoEffects += timelineTransform(transformLayers)

        val editedItem = EditedMediaItem.Builder(MediaItem.fromUri(source))
            .setEffects(Effects(emptyList(), videoEffects))
            .build()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: ExportResult) {
                    callback(Result.success(output))
                }
                override fun onError(
                    composition: androidx.media3.transformer.Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    output.delete()
                    callback(Result.failure(exportException))
                }
            }).build()
        transformer.start(editedItem, output.absolutePath)
        return output
    }

    /**
     * Evaluates geometric timeline effects at the exact encoded frame timestamp.
     * This keeps keyframed transforms in the MP4 output instead of applying them
     * only to a still preview frame.
     */
    private fun timelineTransform(layers: List<ClipLayer>): MatrixTransformation =
        object : MatrixTransformation {
            override fun getMatrix(presentationTimeUs: Long): Matrix {
                val timelineMs = presentationTimeUs / 1_000L
                val combined = Matrix()
                layers.forEach { layer ->
                    if (timelineMs < layer.startMs || timelineMs > layer.endMs) return@forEach
                    val duration = (layer.endMs - layer.startMs).coerceAtLeast(1L)
                    val progress = ((timelineMs - layer.startMs).toFloat() / duration).coerceIn(0f, 1f)
                    val p = layer.effectParams
                    val intensity = (p["intensity"] ?: .7f).coerceIn(0f, 2f)
                    val envelope = if (layer.keyframes.isNotEmpty()) {
                        CurveMath.value(layer.keyframes, timelineMs - layer.startMs).coerceIn(0f, 1f)
                    } else {
                        (kotlin.math.sin(progress * Math.PI).toFloat()).coerceAtLeast(0f)
                    }
                    val transform = Matrix()
                    when (layer.effectId) {
                        "shake" -> {
                            val settings = ShakeSettings(
                                strength = p["strength"] ?: .55f,
                                frequencyHz = p["frequencyHz"] ?: 8f,
                                rotationDegrees = p["rotationDegrees"] ?: 2f,
                                zoom = p["zoom"] ?: .035f,
                                horizontal = p["horizontal"] ?: 1f,
                                vertical = p["vertical"] ?: 1f,
                                seed = p["seed"] ?: 1f
                            )
                            val sample = ShakeEngine.sample(timelineMs - layer.startMs, settings)
                            val scale = 1f + (sample.scale - 1f) * envelope
                            transform.setScale(scale, scale)
                            transform.postRotate(sample.rotationDegrees * envelope)
                            transform.postTranslate(sample.translateX * envelope, sample.translateY * envelope)
                        }
                        "zoom_in" -> {
                            val scale = 1f + (p["amount"] ?: .35f) * progress * intensity
                            transform.setScale(scale, scale)
                        }
                        "zoom_out" -> {
                            val scale = 1f + (p["amount"] ?: .35f) * (1f - progress) * intensity
                            transform.setScale(scale, scale)
                        }
                        "rotate", "spin" -> {
                            val degrees = (p["degrees"] ?: 360f) * progress * intensity
                            transform.postRotate(degrees)
                        }
                        "mirror_x", "flip_x" -> transform.setScale(-1f, 1f)
                        "mirror_y", "flip_y" -> transform.setScale(1f, -1f)
                    }
                    combined.postConcat(transform)
                }
                return combined
            }
        }
}
