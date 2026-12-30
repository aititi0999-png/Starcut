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

        val shakeLayers = layers.filter { it.visible && it.effectId == "shake" && it.durationMs > 0 }
        if (shakeLayers.isNotEmpty()) videoEffects += timelineShake(shakeLayers)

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

    /** Evaluates every Shake clip at each encoded frame timestamp. */
    private fun timelineShake(layers: List<ClipLayer>): MatrixTransformation =
        object : MatrixTransformation {
            override fun getMatrix(presentationTimeUs: Long): Matrix {
                val timelineMs = presentationTimeUs / 1_000L
                val combined = Matrix()
                layers.forEach { layer ->
                    if (timelineMs < layer.startMs || timelineMs > layer.endMs) return@forEach
                    val p = layer.effectParams
                    val settings = ShakeSettings(
                        strength = p["strength"] ?: .55f,
                        frequencyHz = p["frequencyHz"] ?: 8f,
                        rotationDegrees = p["rotationDegrees"] ?: 2f,
                        zoom = p["zoom"] ?: .035f,
                        horizontal = p["horizontal"] ?: 1f,
                        vertical = p["vertical"] ?: 1f,
                        seed = p["seed"] ?: 1f
                    )
                    val localMs = (timelineMs - layer.startMs).coerceAtLeast(0L)
                    val envelope = if (layer.keyframes.isEmpty()) 1f
                        else CurveMath.value(layer.keyframes, localMs).coerceIn(0f, 1f)
                    val sample = ShakeEngine.sample(localMs, settings)
                    val transform = Matrix()
                    val scale = 1f + (sample.scale - 1f) * envelope
                    transform.setScale(scale, scale)
                    transform.postRotate(sample.rotationDegrees * envelope)
                    // Media3 MatrixTransformation uses normalized device coordinates (-1..1).
                    transform.postTranslate(sample.translateX * envelope, sample.translateY * envelope)
                    combined.postConcat(transform)
                }
                return combined
            }
        }
}
