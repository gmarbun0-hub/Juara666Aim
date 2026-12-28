package com.juara666.aimbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.View
import kotlin.math.hypot

class AimbotService : AccessibilityService() {
    companion object {
        var captureCode: Int = 0
        var captureData: Intent? = null
    }

    private lateinit var wm: WindowManager
    private lateinit var overlay: OverlayView
    private var projection: MediaProjection? = null
    private var vdisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null

    var fov        = 320f
    var aimEnabled = true
    var autoFire   = true
    var fireDelay  = 100L
    var minSat     = 0.50f
    var minVal     = 0.55f
    var scanStep   = 6

    private val handler = Handler(Looper.getMainLooper())
    private var lastFire = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (reader == null && captureCode != 0 && captureData != null) {
                startCapture(captureCode, captureData!!)
            }
            if (aimEnabled && reader != null) aim()
            handler.postDelayed(this, 33)
        }
    }

    override fun onServiceConnected() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        setupOverlay()
        handler.post(tick)
    }

    private fun setupOverlay() {
        overlay = OverlayView(this).apply { fovRadius = fov }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        wm.addView(overlay, lp)
    }

    fun startCapture(code: Int, data: Intent) {
        try {
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = mgr.getMediaProjection(code, data) ?: return
            val m = resources.displayMetrics
            reader = ImageReader.newInstance(m.widthPixels, m.heightPixels, PixelFormat.RGBA_8888, 2)
            vdisplay = projection?.createVirtualDisplay(
                "aim", m.widthPixels, m.heightPixels, m.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader!!.surface, null, handler
            )
        } catch (_: Exception) {}
    }

    private fun aim() {
        val img = reader?.acquireLatestImage() ?: return
        val plane = img.planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val w = img.width
        val h = img.height
        val cx = w / 2f
        val cy = h / 2f
        val r2 = fov * fov
        val cap = buf.capacity()
        var bestScore = 0f
        var bestX = -1f
        var bestY = -1f

        var y = (cy - fov).toInt().coerceAtLeast(0)
        val yEnd = (cy + fov).toInt().coerceAtMost(h - 1)
        while (y < yEnd) {
            val rowOff = y * rowStride
            var x = (cx - fov).toInt().coerceAtLeast(0)
            val xEnd = (cx + fov).toInt().coerceAtMost(w - 1)
            while (x < xEnd) {
                val dx = x - cx
                val dy = y - cy
                if (dx * dx + dy * dy <= r2) {
                    val idx = rowOff + x * pixelStride
                    if (idx + 2 < cap) {
                        val r = buf.get(idx).toInt() and 0xFF
                        val g = buf.get(idx + 1).toInt() and 0xFF
                        val b = buf.get(idx + 2).toInt() and 0xFF
                        val mx = maxOf(r, g, b).toFloat()
                        val mn = minOf(r, g, b).toFloat()
                        val sat = if (mx == 0f) 0f else (mx - mn) / mx
                        val v = mx / 255f
                        if (sat >= minSat && v >= minVal) {
                            val dist = hypot(dx.toFloat(), dy.toFloat())
                            val score = (sat * v * 1000f) / (dist + 10f)
                            if (score > bestScore) {
                                bestScore = score
                                bestX = x.toFloat()
                                bestY = y.toFloat()
                            }
                        }
                    }
                }
                x += scanStep
            }
            y += scanStep
        }
        img.close()

        if (bestX >= 0 && autoFire) {
            val now = System.currentTimeMillis()
            if (now - lastFire >= fireDelay) {
                lastFire = now
                tap(bestX, bestY)
            }
        }
        overlay.targetX = bestX
        overlay.targetY = bestY
        overlay.invalidate()
    }

    private fun tap(x: Float, y: Float) {
        val p = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(p, 0, 40)
        val g = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(g, null, null)
    }

    override fun onAccessibilityEvent(event: android.view.accessibility.AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        vdisplay?.release()
        reader?.close()
        projection?.stop()
        try { wm.removeView(overlay) } catch (_: Exception) {}
        super.onDestroy()
    }
}

class OverlayView(ctx: Context) : View(ctx) {
    var fovRadius = 320f
    var targetX = -1f
    var targetY = -1f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        p.style = Paint.Style.STROKE
        p.color = Color.argb(160, 0, 255, 0)
        p.strokeWidth = 3f
        canvas.drawCircle(cx, cy, fovRadius, p)
        canvas.drawLine(cx - 18, cy, cx + 18, cy, p)
        canvas.drawLine(cx, cy - 18, cx, cy + 18, p)
        if (targetX >= 0) {
            p.color = Color.RED
            canvas.drawCircle(targetX, targetY, 28f, p)
            canvas.drawLine(targetX - 36, targetY, targetX + 36, targetY, p)
            canvas.drawLine(targetX, targetY - 36, targetX, targetY + 36, p)
        }
    }
}
