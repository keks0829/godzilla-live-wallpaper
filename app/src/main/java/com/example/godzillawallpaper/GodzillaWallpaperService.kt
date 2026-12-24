package com.example.godzillawallpaper

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import kotlin.math.max

class GodzillaWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = BeamEngine()

    private inner class BeamEngine : Engine() {

        private val handler = Handler(Looper.getMainLooper())
        private var visible = false

        private val frameResIds = listOf(
            R.drawable.frame_0,
            R.drawable.frame_1,
            R.drawable.frame_2,
            R.drawable.frame_3
        )

        private var frames: List<Bitmap> = emptyList()
        private var scaledFrames: List<Bitmap> = emptyList()
        private var lastSurfaceW = 0
        private var lastSurfaceH = 0

        private val holdDurationMs = 420L
        private val fadeDurationMs = 260L
        private val frameIntervalMs = 33L
        private val maxCycles = 2

        private var cycleStartTimeMs = 0L
        private var animationFinished = false

        private val basePaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val overlayPaint = Paint(Paint.FILTER_BITMAP_FLAG)

        private val drawRunnable = object : Runnable {
            override fun run() {
                if (!visible) return
                drawFrame()
                if (!animationFinished) {
                    handler.postDelayed(this, frameIntervalMs)
                }
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            frames = frameResIds.mapNotNull { resId ->
                BitmapFactory.decodeResource(resources, resId, opts)
            }
            resetAnimationState()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            handler.removeCallbacks(drawRunnable)
            if (visible) {
                resetAnimationState()
                drawFrame()
                if (!animationFinished) {
                    handler.postDelayed(drawRunnable, frameIntervalMs)
                }
            }
        }

        override fun onSurfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int
        ) {
            super.onSurfaceChanged(holder, format, width, height)
            rebuildScaledFrames(width, height)
            if (visible) {
                drawFrame()
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            visible = false
            handler.removeCallbacks(drawRunnable)
            clearScaledFrames()
        }

        override fun onDestroy() {
            super.onDestroy()
            visible = false
            handler.removeCallbacks(drawRunnable)
            clearScaledFrames()
            frames.forEach { it.recycle() }
            frames = emptyList()
        }

        private fun resetAnimationState() {
            cycleStartTimeMs = SystemClock.uptimeMillis()
            animationFinished = false
        }

        private fun rebuildScaledFrames(width: Int, height: Int) {
            if (width <= 0 || height <= 0 || frames.isEmpty()) return
            if (width == lastSurfaceW && height == lastSurfaceH && scaledFrames.size == frames.size) {
                return
            }
            clearScaledFrames()
            lastSurfaceW = width
            lastSurfaceH = height

            scaledFrames = frames.map { src ->
                val scale = max(
                    width.toFloat() / src.width.toFloat(),
                    height.toFloat() / src.height.toFloat()
                )
                val targetW = (src.width * scale).toInt().coerceAtLeast(1)
                val targetH = (src.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(src, targetW, targetH, true)

                val cropLeft = ((targetW - width) / 2).coerceAtLeast(0)
                val cropTop = ((targetH - height) / 2).coerceAtLeast(0)

                val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                val srcRect = Rect(cropLeft, cropTop, cropLeft + width, cropTop + height)
                val dstRect = Rect(0, 0, width, height)
                canvas.drawBitmap(scaled, srcRect, dstRect, basePaint)
                if (scaled != src) scaled.recycle()
                out
            }
        }

        private fun clearScaledFrames() {
            scaledFrames.forEach { it.recycle() }
            scaledFrames = emptyList()
            lastSurfaceW = 0
            lastSurfaceH = 0
        }

        private fun drawFrame() {
            val holder = surfaceHolder
            if (scaledFrames.isEmpty()) return

            val stepDuration = holdDurationMs + fadeDurationMs
            val totalCycle = stepDuration * scaledFrames.size
            val elapsed = (SystemClock.uptimeMillis() - cycleStartTimeMs).coerceAtLeast(0L)

            if (scaledFrames.size == 1 || elapsed >= totalCycle * maxCycles) {
                animationFinished = true
                postBitmap(holder, scaledFrames[0], null, 0)
                return
            }

            val cycleElapsed = elapsed % totalCycle
            val currentIndex = (cycleElapsed / stepDuration).toInt()
            val nextIndex = (currentIndex + 1) % scaledFrames.size
            val intoStep = cycleElapsed % stepDuration

            val alpha = if (intoStep <= holdDurationMs) {
                0
            } else {
                val t = (intoStep - holdDurationMs).toFloat() / fadeDurationMs.toFloat()
                (t * 255f).toInt().coerceIn(0, 255)
            }

            postBitmap(
                holder = holder,
                base = scaledFrames[currentIndex],
                overlay = if (alpha > 0) scaledFrames[nextIndex] else null,
                alpha = alpha
            )
        }

        private fun postBitmap(
            holder: SurfaceHolder,
            base: Bitmap,
            overlay: Bitmap?,
            alpha: Int
        ) {
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas()
                if (canvas != null) {
                    canvas.drawBitmap(base, 0f, 0f, basePaint)
                    if (overlay != null && alpha > 0) {
                        overlayPaint.alpha = alpha
                        canvas.drawBitmap(overlay, 0f, 0f, overlayPaint)
                    }
                }
            } finally {
                if (canvas != null) {
                    holder.unlockCanvasAndPost(canvas)
                }
            }
        }
    }
}

