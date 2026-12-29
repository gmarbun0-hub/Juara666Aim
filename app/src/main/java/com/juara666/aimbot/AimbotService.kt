package com.juara666.aimbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot

class AimbotService : AccessibilityService() {

    @Volatile var aimEnabled = true
    @Volatile var autoFire = true
    @Volatile var fastShoot = false

    var fovRadius = 2000f
    var scanStep = 6
    var cellSize = 40
    var gridN = 64
    var minBlobPixels = 4

    var fireIntervalMs = 80L
    var tapDurationMs = 80L
    var fastIntervalMs = 25L
    var fastTapDurationMs = 30L
    var loopIntervalMs = 33L

    private lateinit var wm: WindowManager
    private lateinit var overlay: OverlayView
    private var panel: LinearLayout? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val workerThread = HandlerThread("aim-worker").apply { start() }
    private val worker = Handler(workerThread.looper)

    private val counts = IntArray(gridN * gridN)
    private val sumW = FloatArray(gridN * gridN)
    private val sumWX = FloatArray(gridN * gridN)
    private val sumWY = FloatArray(gridN * gridN)

    @Volatile private var gestureActive = false
    private var lastFire = 0L

    private val loop = object : Runnable {
        override fun run() {
            try { doAim() } catch (_: Throwable) {}
            worker.postDelayed(this, loopIntervalMs)
        }
    }

    override fun onServiceConnected() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        setupOverlay()
        setupPanel()
        worker.post(loop)
    }

    private fun setupOverlay() {
        overlay = OverlayView(this).apply { fovRadius = this@AimbotService.fovRadius }
        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        wm.addView(overlay, lp)
    }

    private fun smallBtn(label: String, onClick: (Button) -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 9f
            isAllCaps = false
            setTextColor(Color.BLACK)
            setBackgroundColor(Color.parseColor("#E2E8F0"))
            minWidth = 0
            minHeight = 0
            setPadding(14, 6, 14, 6)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(4, 3, 4, 3) }
            setOnClickListener { onClick(this) }
        }
    }

    private fun setupPanel() {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#88000000"))
            setPadding(8, 6, 10, 6)
            gravity = Gravity.CENTER_VERTICAL
        }

        val handle = TextView(this).apply {
            text = "≡"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(18, 12, 18, 12)
        }

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val btnAim = smallBtn("AIM ON") { b ->
            aimEnabled = !aimEnabled
            b.text = if (aimEnabled) "AIM ON" else "AIM OFF"
        }
        val btnFire = smallBtn("FIRE ON") { b ->
            autoFire = !autoFire
            b.text = if (autoFire) "FIRE ON" else "FIRE OFF"
        }
        val btnFast = smallBtn("FAST OFF") { b ->
            fastShoot = !fastShoot
            b.text = if (fastShoot) "FAST ON" else "FAST OFF"
        }
        val btnStop = smallBtn("STOP") { _ -> stopEverything() }.apply {
            setBackgroundColor(Color.parseColor("#EF4444"))
            setTextColor(Color.WHITE)
        }

        row1.addView(btnAim)
        row1.addView(btnFire)
        row2.addView(btnFast)
        row2.addView(btnStop)
        grid.addView(row1)
        grid.addView(row2)

        outer.addView(handle)
        outer.addView(grid)

        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 180
        }

        handle.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var touchX = 0
            private var touchY = 0
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        touchX = event.rawX.toInt()
                        touchY = event.rawY.toInt()
                        startX = lp.x
                        startY = lp.y
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = startX + (event.rawX.toInt() - touchX)
                        lp.y = startY + (event.rawY.toInt() - touchY)
                        try { wm.updateViewLayout(outer, lp) } catch (_: Throwable) {}
                        return true
                    }
                    MotionEvent.ACTION_UP -> return true
                }
                return false
            }
        })

        panel = outer
        wm.addView(outer, lp)
    }

    private fun stopEverything() {
        aimEnabled = false
        autoFire = false
        fastShoot = false
        try { stopService(Intent(this, CaptureService::class.java)) } catch (_: Throwable) {}
        disableSelf()
    }

    private fun doAim() {
        val reader = CaptureService.imageReader
        if (reader == null) {
            mainHandler.post {
                overlay.captureOk = false
                overlay.targetX = -1f
                overlay.targetY = -1f
                overlay.invalidate()
            }
            return
        }

        val img = try { reader.acquireLatestImage() } catch (_: Throwable) { null } ?: return
        try {
            val plane = img.planes[0]
            val buf = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            val w = img.width
            val h = img.height
            val cx = w / 2f
            val cy = h / 2f
            val fov = fovRadius
            val r2 = fov * fov
            val cap = buf.capacity()

            val n = gridN * gridN
            counts.fill(0)
            sumW.fill(0f)
            sumWX.fill(0f)
            sumWY.fill(0f)

            val x0 = (cx - fov).toInt().coerceAtLeast(0)
            val x1 = (cx + fov).toInt().coerceAtMost(w - 1)
            val y0 = (cy - fov).toInt().coerceAtLeast(0)
            val y1 = (cy + fov).toInt().coerceAtMost(h - 1)

            val step = scanStep
            var y = y0
            while (y <= y1) {
                val rowOff = y * rowStride
                var x = x0
                while (x <= x1) {
                    val dx = x - cx
                    val dy = y - cy
                    if (dx * dx + dy * dy <= r2) {
                        val idx = rowOff + x * pixelStride
                        if (idx + 2 < cap) {
                            val r = buf.get(idx).toInt() and 0xFF
                            val g = buf.get(idx + 1).toInt() and 0xFF
                            val b = buf.get(idx + 2).toInt() and 0xFF

                            val isWarm = (r > 135 && r > b + 35 && g > 25) ||
                                         (r > 170 && g > 130 && b < 100)

                            if (isWarm) {
                                val gx = (x - x0) / cellSize
                                val gy = (y - y0) / cellSize
                                if (gx in 0 until gridN && gy in 0 until gridN) {
                                    val ci = gy * gridN + gx
                                    counts[ci]++
                                    val wgt = ((r - b).coerceAtLeast(1)) / 255f
                                    sumW[ci] += wgt
                                    sumWX[ci] += wgt * x
                                    sumWY[ci] += wgt * y
                                }
                            }
                        }
                    }
                    x += step
                }
                y += step
            }

            var bestScore = 0f
            var bestX = -1f
            var bestY = -1f
            for (i in 0 until n) {
                val c = counts[i]
                if (c >= minBlobPixels) {
                    val sw = sumW[i]
                    if (sw <= 0f) continue
                    val px = sumWX[i] / sw
                    val py = sumWY[i] / sw
                    if (px < 0f || px > w || py < 0f || py > h) continue
                    val dist = hypot(px - cx, py - cy)
                    val score = sw / (dist + 20f)
                    if (score > bestScore) {
                        bestScore = score
                        bestX = px
                        bestY = py
                    }
                }
            }

            if (bestX >= 0f && autoFire) {
                val now = System.currentTimeMillis()
                val interval = if (fastShoot) fastIntervalMs else fireIntervalMs
                if (now - lastFire >= interval && !gestureActive) {
                    lastFire = now
                    val dur = if (fastShoot) fastTapDurationMs else tapDurationMs
                    tapAsync(bestX, bestY, dur)
                }
            }

            mainHandler.post {
                overlay.targetX = bestX
                overlay.targetY = bestY
                overlay.captureOk = CaptureService.ready
                overlay.fastMode = fastShoot
                overlay.invalidate()
            }
        } finally {
            try { img.close() } catch (_: Throwable) {}
        }
    }

    private fun tapAsync(x: Float, y: Float, durationMs: Long) {
        mainHandler.post {
            if (gestureActive) return@post
            gestureActive = true
            val path = Path().apply {
                moveTo(x, y)
                lineTo(x + 1f, y + 1f)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
            val g = GestureDescription.Builder().addStroke(stroke).build()
            val cb = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { gestureActive = false }
                override fun onCancelled(gestureDescription: GestureDescription?) { gestureActive = false }
            }
            val ok = try { dispatchGesture(g, cb, null) } catch (_: Throwable) { false }
            if (!ok) gestureActive = false
            mainHandler.postDelayed({
                if (gestureActive) gestureActive = false
            }, durationMs + 40L)
        }
    }

    override fun onAccessibilityEvent(event: android.view.accessibility.AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        worker.removeCallbacksAndMessages(null)
        try { workerThread.quitSafely() } catch (_: Throwable) {}
        try { if (::wm.isInitialized) wm.removeView(overlay) } catch (_: Throwable) {}
        try { panel?.let { wm.removeView(it) } } catch (_: Throwable) {}
        try { stopService(Intent(this, CaptureService::class.java)) } catch (_: Throwable) {}
        super.onDestroy()
    }
}

class OverlayView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : View(ctx, attrs) {
    var fovRadius = 2000f
    var targetX = -1f
    var targetY = -1f
    var captureOk = false
    var fastMode = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f

        p.style = Paint.Style.STROKE
        p.color = Color.argb(140, 255, 255, 255)
        p.strokeWidth = 3f

        val maxVisible = minOf(width, height) / 2f
        if (fovRadius <= maxVisible * 0.95f) {
            canvas.drawCircle(cx, cy, fovRadius, p)
        }

        canvas.drawLine(cx - 16, cy, cx + 16, cy, p)
        canvas.drawLine(cx, cy - 16, cx, cy + 16, p)

        p.style = Paint.Style.FILL
        p.textSize = 26f
        p.color = if (captureOk) Color.argb(210, 0, 255, 0) else Color.argb(210, 255, 80, 80)
        canvas.drawText(if (captureOk) "CAPTURE OK" else "CAPTURE OFF", 40f, 150f, p)

        if (fastMode) {
            p.color = Color.argb(230, 255, 215, 0)
            p.textSize = 22f
            canvas.drawText("FAST SHOOT", 40f, 186f, p)
        }

        if (targetX >= 0) {
            p.style = Paint.Style.STROKE
            p.color = if (fastMode) Color.YELLOW else Color.WHITE
            p.strokeWidth = 4f
            canvas.drawCircle(targetX, targetY, 30f, p)
            canvas.drawLine(targetX - 40, targetY, targetX + 40, targetY, p)
            canvas.drawLine(targetX, targetY - 40, targetX, targetY + 40, p)
        }
    }
}
