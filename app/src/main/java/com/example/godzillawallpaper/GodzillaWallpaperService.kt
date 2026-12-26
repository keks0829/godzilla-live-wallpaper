package com.example.godzillawallpaper

import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.service.wallpaper.WallpaperService
import android.view.Surface
import android.view.SurfaceHolder
import java.util.concurrent.atomic.AtomicBoolean

class GodzillaWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = VideoBeamEngine()

    private inner class VideoBeamEngine : Engine() {

        private var renderThread: Thread? = null
        private val running = AtomicBoolean(false)
        private var currentSurface: Surface? = null
        private var surfaceW = 0
        private var surfaceH = 0

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            currentSurface = holder.surface
        }

        override fun onSurfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int
        ) {
            super.onSurfaceChanged(holder, format, width, height)
            currentSurface = holder.surface
            surfaceW = width
            surfaceH = height
            restartPlayback()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            if (visible) {
                restartPlayback()
            } else {
                stopPlayback()
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            stopPlayback()
            currentSurface = null
        }

        override fun onDestroy() {
            super.onDestroy()
            stopPlayback()
        }

        private fun restartPlayback() {
            stopPlayback()
            val surface = currentSurface ?: return
            if (!surface.isValid) return

            running.set(true)
            renderThread = Thread {
                playOnceAndHold(surface)
            }.apply {
                name = "GodzillaVideoWallpaper"
                isDaemon = true
                start()
            }
        }

        private fun stopPlayback() {
            running.set(false)
            renderThread?.interrupt()
            try {
                renderThread?.join(500L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            renderThread = null
        }

        private fun playOnceAndHold(surface: Surface) {
            val afd = resources.openRawResourceFd(R.raw.beam) ?: return
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null

            try {
                extractor.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()

                var videoTrack = -1
                var format: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val f = extractor.getTrackFormat(i)
                    val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("video/")) {
                        videoTrack = i
                        format = f
                        break
                    }
                }
                if (videoTrack < 0 || format == null) return

                extractor.selectTrack(videoTrack)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: return

                codec = MediaCodec.createDecoderByType(mime).apply {
                    configure(format, surface, null, 0)
                    start()
                }

                val bufferInfo = MediaCodec.BufferInfo()
                val startWallNs = System.nanoTime()
                var firstPtsUs = -1L
                var inputDone = false
                var outputDone = false

                while (running.get() && !outputDone) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)
                            val sampleSize = if (buf != null) extractor.readSampleData(buf, 0) else -1
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inIdx, 0, 0, 0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                val ptsUs = extractor.sampleTime
                                codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    if (outIdx >= 0) {
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (bufferInfo.size > 0) {
                            if (firstPtsUs < 0L) firstPtsUs = bufferInfo.presentationTimeUs
                            val targetElapsedNs = (bufferInfo.presentationTimeUs - firstPtsUs) * 1_000L
                            val actualElapsedNs = System.nanoTime() - startWallNs
                            val sleepNs = targetElapsedNs - actualElapsedNs
                            if (sleepNs > 1_000_000L) {
                                Thread.sleep(sleepNs / 1_000_000L, ((sleepNs % 1_000_000L).toInt()))
                            }
                        }
                        // Рендерим кадр и остаёмся на последнем (при EOS Surface удерживает финальный буфер)
                        codec.releaseOutputBuffer(outIdx, bufferInfo.size > 0)
                        if (isEos) {
                            outputDone = true
                        }
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: Exception) {
                // На случай проблем с кодеком можно fallback-нуть на Canvas с заливкой фона
                drawFallbackBackground()
            } finally {
                try {
                    codec?.stop()
                    codec?.release()
                } catch (_: Exception) {
                }
                extractor.release()
                try {
                    afd.close()
                } catch (_: Exception) {
                }
            }
        }

        private fun drawFallbackBackground() {
            val canvas = surfaceHolder.lockCanvas() ?: return
            try {
                canvas.drawColor(Color.parseColor("#E91E63"))
            } finally {
                surfaceHolder.unlockCanvasAndPost(canvas)
            }
        }
    }
}
