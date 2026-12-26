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
            R.drawable.frame_3,
            R.drawable.frame_4,
            R.drawable.frame_5,
            R.drawable.frame_6,
            R.drawable.frame_7,
            R.drawable.frame_8,
            R.drawable.frame_9
        )

        private var frames: List<Bitmap> = emptyList()
        private var scaledFrames: List<Bitmap> = emptyList()
        private var lastSurfaceW = 0
        private var lastSurfaceH = 0

        // Плавный разгон к выстрелу; для последнего кадра (frame_9) fade не используется,
        // так как он остаётся финальным статичным состоянием.
        private val frameHoldDurationsMs = longArrayOf(
            320L, // frame_0: тишина до заряда
            140L, // frame_1: пульсация низа
            130L, // frame_2: волна по спине
            120L, // frame_3: пик пульсации пластин
            110L, // frame_4: искра у клыков
            100L, // frame_5: первый выброс
            100L, // frame_6: разгон луча
            110L, // frame_7: луч 3/4
            120L, // frame_8: выстрел в край
            0L    // frame_9: финальный кадр
        )

        private val frameFadeDurationsMs = longArrayOf(
            120L, // 0 -> 1
            100L, // 1 -> 2
            90L,  // 2 -> 3
            90L,  // 3 -> 4
            80L,  // 4 -> 5
            80L,  // 5 -> 6
            80L,  // 6 -> 7
            90L,  // 7 -> 8
            160L, // 8 -> 9 (плавный выход на финальный кадр)
            0L    // после 9 зацикливания нет
        )

        private val frameIntervalMs = 16L

        private var activationStartTimeMs = 0L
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
            resetActivationCycle()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            handler.removeCallbacks(drawRunnable)
            if (visible) {
                resetActivationCycle()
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

        private fun resetActivationCycle() {
            activationStartTimeMs = SystemClock.uptimeMillis()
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

            val count = scaledFrames.size
            val lastIndex = count - 1
            if (count == 1) {
                animationFinished = true
                postBitmap(holder, scaledFrames[0], null, 0)
                return
            }

            // Суммируем переходы 0->1 ... (lastIndex-1)->lastIndex
            val transitionCount = count - 1
            val stepDurations = LongArray(transitionCount) { i ->
                val hold = frameHoldDurationsMs.getOrElse(i) { 140L }
                val fade = frameFadeDurationsMs.getOrElse(i) { 100L }
                hold + fade
            }
            val totalRunMs = stepDurations.sum()
            val elapsed = (SystemClock.uptimeMillis() - activationStartTimeMs).coerceAtLeast(0L)

            if (elapsed >= totalRunMs) {
                animationFinished = true
                postBitmap(holder, scaledFrames[lastIndex], null, 0)
                return
            }

            var acc = 0L
            var currentIndex = 0
            var intoStep = 0L
            for (i in 0 until transitionCount) {
                val dur = stepDurations[i]
                if (elapsed < acc + dur) {
                    currentIndex = i
                    intoStep = elapsed - acc
                    break
                }
                acc += dur
            }

            val holdMs = frameHoldDurationsMs.getOrElse(currentIndex) { 140L }
            val fadeMs = frameFadeDurationsMs.getOrElse(currentIndex) { 100L }.coerceAtLeast(1L)
            val nextIndex = (currentIndex + 1).coerceAtMost(lastIndex)

            val alpha = if (intoStep <= holdMs) {
                0
            } else {
                val t = (intoStep - holdMs).toFloat() / fadeMs.toFloat()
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
