package com.natighajiyev.testingsharemechanismapp.manager

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import androidx.annotation.RawRes
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

enum class DurationFitMode {
    /** Default: If the Lottie is shorter than 10s, loop it; if longer, trim it. */
    LOOP_TRIM,

    /** Time-stretch to fill exactly 10s without looping (may change playback speed). */
    STRETCH
}

object FileShareManager {
    const val MIME_TYPE_VIDEO_ANY = "video/*"
    const val MIME_TYPE_VIDEO_MP4 = "video/mp4"
    const val MIME_TYPE_VIDEO_AVC = "video/avc"
    const val MIME_TYPE_APPLICATION_JSON = "application/json"
    const val MIME_TYPE_IMAGE_GIF = "image/gif"
    const val MIME_TYPE_IMAGE_JPEG = "image/jpeg"
    const val MIME_TYPE_IMAGE_PNG = "image/png"

    // TODO: Search MediaCodec
    // TODO: Muxer
    fun renderLottieToFixed10sMp4(
        context: Context,
        @RawRes lottieResId: Int,
        outputFile: File,
        width: Int = 720,
        height: Int = 1280,
        fps: Int = 60,
        fitMode: DurationFitMode = DurationFitMode.LOOP_TRIM,
        onComplete: (File) -> Unit,
    ) {
        val inputStream = context.resources.openRawResource(lottieResId)
        val composition = LottieCompositionFactory.fromJsonInputStreamSync(inputStream, null).value
        inputStream.close()
        if (composition == null) return

        val drawable = LottieDrawable().apply {
            setComposition(composition)
            repeatCount = 0
            bounds = Rect(0, 0, width, height)
        }

        // Compute reliable Lottie duration
        val startFrame = composition.startFrame
        val endFrame = composition.endFrame
        val lottieFps = composition.frameRate
        val lottieDurationMs =
            ((endFrame - startFrame) / lottieFps * 1000).toLong().coerceAtLeast(1L)

        val targetDurationMs = 10_000L
        val targetDurationUs = targetDurationMs * 1000
        val totalFrames = (targetDurationMs / 1000f * fps).toInt().coerceAtLeast(1)

        // Encoder setup
        val configFormat =
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(configFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = codec.createInputSurface()
        codec.start()

        val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false
        val bufferInfo = MediaCodec.BufferInfo()

        CoroutineScope(Dispatchers.IO)
            .launch {
                try {
                    for (frame in 0 until totalFrames) {
                        val tMs = (frame.toLong() * targetDurationMs) / totalFrames
                        val progress = when (fitMode) {
                            DurationFitMode.LOOP_TRIM -> {
                                val tInLottieMs =
                                    if (lottieDurationMs > 0) (tMs % lottieDurationMs) else 0L
                                tInLottieMs.toFloat() / lottieDurationMs.toFloat()
                            }

                            DurationFitMode.STRETCH -> {
                                (tMs.toDouble() / targetDurationMs.toDouble()).coerceIn(0.0, 1.0)
                                    .toFloat()
                            }
                        }
                        drawable.progress = progress

                        val canvas = inputSurface.lockCanvas(null)
                        canvas.drawColor(Color.BLACK, PorterDuff.Mode.CLEAR)
                        drawable.draw(canvas)
                        inputSurface.unlockCanvasAndPost(canvas)

                        // Drain encoder
                        var draining = true
                        while (draining) {
                            val outIndex = codec.dequeueOutputBuffer(bufferInfo, 0)
                            when {
                                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                    draining = false
                                }

                                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                    if (!muxerStarted) {
                                        val newFormat = codec.outputFormat
                                        trackIndex = muxer.addTrack(newFormat)
                                        muxer.start()
                                        muxerStarted = true
                                    }
                                }

                                outIndex >= 0 -> {
                                    val encodedData = codec.getOutputBuffer(outIndex)
                                    if (encodedData != null) {
                                        bufferInfo.presentationTimeUs =
                                            (frame.toLong() * targetDurationUs) / totalFrames
                                        if (bufferInfo.size > 0 && muxerStarted) {
                                            encodedData.position(bufferInfo.offset)
                                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                            muxer.writeSampleData(
                                                trackIndex,
                                                encodedData,
                                                bufferInfo
                                            )
                                        }
                                    }
                                    codec.releaseOutputBuffer(outIndex, false)
                                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                        draining = false
                                    }
                                }
                            }
                        }
                    }

                    codec.signalEndOfInputStream()

                    // Final drain
                    var draining = true
                    while (draining) {
                        val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                        when {
                            outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                draining = false
                            }

                            outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                if (!muxerStarted) {
                                    val newFormat = codec.outputFormat
                                    trackIndex = muxer.addTrack(newFormat)
                                    muxer.start()
                                    muxerStarted = true
                                }
                            }

                            outIndex >= 0 -> {
                                val encodedData = codec.getOutputBuffer(outIndex)
                                if (encodedData != null) {
                                    bufferInfo.presentationTimeUs =
                                        bufferInfo.presentationTimeUs.coerceAtMost(targetDurationUs)
                                    if (bufferInfo.size > 0 && muxerStarted) {
                                        encodedData.position(bufferInfo.offset)
                                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                        muxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                                    }
                                }
                                codec.releaseOutputBuffer(outIndex, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    draining = false
                                }
                            }
                        }
                    }
                } finally {
                    try {
                        codec.stop()
                        codec.release()
                        if (muxerStarted) muxer.stop()
                        muxer.release()
                    } catch (th: Throwable) {
                        th.printStackTrace()
                    }
                    onComplete(outputFile)
                }
            }
            .start()
    }


    fun bitmapToFile(context: Context, bitmap: Bitmap, fileName: String): File {
        val file = File(context.cacheDir, "$fileName.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        return file
    }

    fun uriToFile(context: Context, uri: Uri, fileName: String): File {
        val file = File(context.cacheDir, fileName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(file).use { output ->
                input.copyTo(output)
            }
        }
        return file
    }

    fun copyAssetToFile(context: Context, assetName: String, fileName: String): File {
        val file = File(context.cacheDir, fileName)
        context.assets.open(assetName).use { input ->
            FileOutputStream(file).use { output ->
                input.copyTo(output)
            }
        }
        return file
    }

    fun lottieJsonToFile(context: Context, jsonString: String, fileName: String): File {
        val file = File(context.cacheDir, fileName)
        FileOutputStream(file).use { output ->
            output.write(jsonString.toByteArray())
        }
        return file
    }

}