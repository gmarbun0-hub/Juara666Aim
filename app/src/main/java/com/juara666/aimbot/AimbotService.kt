package com.juara666.aimbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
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
    @Volatile var fastShoot = true
    @Volatile var multiTarget = false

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
    private lateinit var prefs: SharedPreferences

    private val mainHandler = Handler(Looper.getMainLooper())
    private val workerThread = HandlerThread("aim-worker").apply { start() }
    private val worker = Handler(workerThread.looper)

    private val counts = IntArray(gridN * gridN)
    private val sumW = FloatArray(gridN * gridN)
    private val sumWX = FloatArray(gridN * gridN)
    private val sumWY = FloatArray(gridN * gridN)

    @Volatile private var gestureActive = false
    private var lastFire = 0L

    data class Target(val x: Float, val y: Float, val score: Float)

    private val loop = object : Runnable {
        override fun run() {
            try { doAim() } catch (_: Throwable) {}
            worker.postDelayed(this, loopIntervalMs)
        }
    }

    override fun onServiceConnected() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences("aim", MODE_PRIVATE)
        aimEnabled = prefs.getBoolean("aim", true)
        autoFire = prefs.getBoolean("fire", true)
        fastShoot = prefs.getBoolean("fast", true)
        multiTarget = prefs.getBoolean("multi", false)
        setupOverlay()
        setupPanel()
        worker.post(loop)
    }

    private fun savePrefs() {
        try {
            prefs.edit()
                .putBoolean("aim", aimEnabled)
                .putBoolean("fire", autoFire)
                .putBoolean("fast", fastShoot)
                .putBoolean("multi", multiTarget)
                .apply()
        } catch (_: Throwable) {}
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

    private fun smallBtn(label: String, bg: Int, fg: Int, onClick: (Button) -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 9f
            isAllCaps = false
            setTextColor(fg)
            setBackgroundColor(bg)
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

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val row3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val bgNormal = Color.parseColor("#E2E8F0")
        val bgActive = Color.parseColor("#22C55E")
        val bgOff = Color.parseColor("#E2E8F0")
        val fgNormal = Color.BLACK
        val fgActive = Color.WHITE

        val btnAim = smallBtn(if (aimEnabled) "AIM ON" else "AIM OFF",
            if (aimEnabled) bgActive else bgOff, if (aimEnabled) fgActive else fgNormal) { b ->
            aimEnabled = !aimEnabled
            b.text = if (aimEnabled) "AIM ON" else "AIM OFF"
            b.setBackgroundColor(if (aimEnabled) bgActive else bgOff)
            b.setTextColor(if (aimEnabled) fgActive else fgNormal)
            savePrefs()
        }

        val btnFire = smallBtn(if (autoFire) "FIRE ON" else "FIRE OFF",
            if (autoFire) bgActive else bgOff, if (autoFire) fgActive else fgNormal) { b ->
            autoFire = !autoFire
            b.text = if (autoFire) "FIRE ON" else "FIRE OFF"
            b.setBackgroundColor(if (autoFire) bgActive else bgOff)
            b.setTextColor(if (autoFire) fgActive else fgNormal)
            savePrefs()
        }

        val btnFast = smallBtn(if (fastShoot) "FAST ON" else "FAST OFF",
            if (fastShoot) bgActive else bgOff, if (fastShoot) fgActive else fgNormal) { b ->
            fastShoot = !fastShoot
            b.text = if (fastShoot) "FAST ON" else "FAST OFF"
            b.setBackgroundColor(if (fastShoot) bgActive else bgOff)
            b.setTextColor(if (fastShoot) fgActive else fgNormal)
            savePrefs()
        }

        val btnMulti = smallBtn(if (multiTarget) "MULTI ON" else "MULTI OFF",
            if (multiTarget) bgActive else bgOff, if (multiTarget) fgActive else fgNormal) { b ->
            multiTarget = !multiTarget
            b.text = if (multiTarget) "MULTI ON" else "MULTI OFF"
            b.setBackgroundColor(if (multiTarget) bgActive else bgOff)
            b.setTextColor(if (multiTarget) fgActive else fgNormal)
            savePrefs()
        }

        val btnStop = smallBtn("STOP", Color.parseColor("#EF4444"), Color.WHITE) { _ ->
            stopEverything()
        }

        val btnRecap = smallBtn("RE-CAP", Color.parseColor("#F59E0B"), Color.WHITE) { _ ->
            requestRecapture()
        }

        row1.addView(btnAim)
        row1.addView(btnFire)
        row2.addView(btnFast)
        row2.addView(btnMulti)
        row3.addView(btnStop)
        row3.addView(btnRecap)
        grid.addView(row1)
        grid.addView(row2)
        grid.addView(row3)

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

    private fun requestRecapture() {
        try {
            val i = Intent(this, MainActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            i.putExtra("auto_capture", true)
            startActivity(i)
        } catch (_: Throwable) {}
    }

    private fun stopEverything() {
        aimEnabled = false
        autoFire = false
        fastShoot = false
        multiTarget = false
        savePrefs()
        try { stopService(Intent(this, CaptureService::class.java)) } catch (_: Throwable) {}
        disableSelf()
    }

    private fun doAim() {
        val reader = CaptureService.imageReader
        if (reader == null) {
            mainHandler.post {
                overlay.captureOk = false
                overlay.captureLost = CaptureService.lost
                overlay.targetX = -1f
                overlay.targetY = -1f
                overlay.targetCount = 0
                overlay.invalidate()
            }
            return
        }

        val img = try { reader.acquireLatestImage() } catch (_: Throwable) { null }
        if (img == null) {
            mainHandler.post {
                overlay.captureOk = CaptureService.ready
                overlay.captureLost = CaptureService.lost
                overlay.invalidate()
            }
            return
        }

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

            val targets = mutableListOf<Target>()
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
                    targets.add(Target(px, py, score))
                }
            }
            targets.sortByDescending { it.score }

            if (autoFire && targets.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val interval = if (fastShoot) fastIntervalMs else fireIntervalMs
                if (now - lastFire >= interval && !gestureActive) {
                    lastFire = now
                    val dur = if (fastShoot) fastTapDurationMs else tapDurationMs
                    if (multiTarget && targets.size > 1) {
                        multiTapAsync(targets.take(4), dur)
                    } else {
                        tapAsync(targets[0].x, targets[0].y, dur)
                    }
                }
            }

            val best = targets.firstOrNull()
            mainHandler.post {
                overlay.targetX = best?.x ?: -1f
                overlay.targetY = best?.y ?: -1f
                overlay.targetCount = targets.size
                overlay.captureOk = CaptureService.ready
                overlay.captureLost = CaptureService.lost
                overlay.fastMode = fastShoot
                overlay.multiMode = multiTarget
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

    private fun multiTapAsync(targets: List<Target>, durationMs: Long) {
        mainHandler.post {
            if (gestureActive) return@post
            gestureActive = true
            val builder = GestureDescription.Builder()
            for (t in targets) {
                val path = Path().apply {
                    moveTo(t.x, t.y)
                    lineTo(t.x + 1f, t.y + 1f)
                }
                builder.addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            }
            val cb = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { gestureActive = false }
                override fun onCancelled(gestureDescription: GestureDescription?) { gestureActive = false }
            }
            val ok = try { dispatchGesture(builder.build(), cb, null) } catch (_: Throwable) { false }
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
    var captureLost = false
    var fastMode = false
    var multiMode = false
    var targetCount = 0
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
        val statusText = when {
            captureOk -> "CAPTURE OK"
            captureLost -> "CAPTURE LOST - TAP RE-CAP"
            else -> "CAPTURE OFF"
        }
        p.color = when {
            captureOk -> Color.argb(210, 0, 255, 0)
            captureLost -> Color.argb(210, 255, 200, 0)
            else -> Color.argb(210, 255, 80, 80)
        }
        canvas.drawText(statusText, 40f, 150f, p)

        var ty = 186f
        if (fastMode) {
            p.color = Color.argb(230, 255, 215, 0)
            p.textSize = 22f
            canvas.drawText("FAST SHOOT", 40f, ty, p)
            ty += 30f
        }
        if (multiMode) {
            p.color = Color.argb(230, 96, 165, 250)
            p.textSize = 22f
            canvas.drawText("MULTI TARGET", 40f, ty, p)
            ty += 30f
        }
        if (targetCount > 0) {
            p.color = Color.argb(200, 255, 255, 255)
            p.textSize = 20f
            canvas.drawText("Targets: $targetCount", 40f, ty, p)
        }

        if (targetX >= 0) {
            p.style = Paint.Style.STROKE
            p.color = if (multiMode) Color.CYAN else if (fastMode) Color.YELLOW else Color.WHITE
            p.strokeWidth = 4f
            canvas.drawCircle(targetX, targetY, 30f, p)
            canvas.drawLine(targetX - 40, targetY, targetX + 40, targetY, p)
            canvas.drawLine(targetX, targetY - 40, targetX, targetY + 40, p)
        }
    }
}
