package com.juara666.aimbot

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val REQ_CAP = 1001
    private lateinit var lblAcc: TextView
    private lateinit var lblCap: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
        }
    }

    private fun makeButton(text: String, bg: Int, textColor: Int = Color.WHITE): Button {
        return Button(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(textColor)
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            background = rounded(bg, 16)
            setPadding(dp(18), dp(14), dp(18), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
    }

    private fun statusRow(label: String): TextView {
        return TextView(this).apply {
            text = "$label : ..."
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(0, dp(4), 0, dp(4))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#0B1220"), Color.parseColor("#111827"))
            )
            setPadding(dp(24), dp(56), dp(24), dp(24))
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val title = TextView(this).apply {
            text = "JUARA666 AIM"
            textSize = 28f
            setTextColor(Color.parseColor("#38BDF8"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        root.addView(title)

        val sub = TextView(this).apply {
            text = "Auto-Aim & Auto-Fire Overlay"
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(24))
        }
        root.addView(sub)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.parseColor("#1E293B"), 20, Color.parseColor("#334155"), 1)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(24) }
        }

        val cardTitle = TextView(this).apply {
            text = "STATUS"
            textSize = 12f
            setTextColor(Color.parseColor("#64748B"))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        }
        card.addView(cardTitle)

        lblAcc = statusRow("Accessibility")
        lblCap = statusRow("Screen Capture")
        card.addView(lblAcc)
        card.addView(lblCap)
        root.addView(card)

        val btnAcc = makeButton("1. AKTIFKAN ACCESSIBILITY", Color.parseColor("#2563EB"))
        btnAcc.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        root.addView(btnAcc)

        val btnCap = makeButton("2. IZINKAN SCREEN CAPTURE", Color.parseColor("#0EA5E9"))
        btnCap.setOnClickListener {
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(mgr.createScreenCaptureIntent(), REQ_CAP)
        }
        root.addView(btnCap)

        val btnGame = makeButton("3. BUKA GAME TEMBAK IKAN", Color.parseColor("#10B981"))
        btnGame.setOnClickListener {
            val pkgs = listOf(
                "com.juara666.app", "com.juara666.fish", "com.juara666.game",
                "com.juara666", "com.juara666.mobile"
            )
            var launched = false
            for (p in pkgs) {
                val i = packageManager.getLaunchIntentForPackage(p)
                if (i != null) { startActivity(i); launched = true; break }
            }
            if (!launched) {
                Toast.makeText(this@MainActivity,
                    "Buka game manual dari home screen (landscape)",
                    Toast.LENGTH_LONG).show()
            }
        }
        root.addView(btnGame)

        val hint = TextView(this).apply {
            text = "Tips: main posisi miring (landscape) biar deteksi ikan maksimal."
            textSize = 12f
            setTextColor(Color.parseColor("#64748B"))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), 0)
        }
        root.addView(hint)

        setContentView(root)
    }

    private fun isAccessibilityOn(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: ""
        return enabled.contains(packageName) || enabled.contains("juara666")
    }

    private fun refreshStatus() {
        val acc = isAccessibilityOn()
        lblAcc.text = "Accessibility : ${if (acc) "AKTIF" else "BELUM"}"
        lblAcc.setTextColor(if (acc) Color.parseColor("#4ADE80") else Color.parseColor("#F87171"))

        val cap = CaptureService.ready
        lblCap.text = "Screen Capture : ${if (cap) "AKTIF" else "BELUM"}"
        lblCap.setTextColor(if (cap) Color.parseColor("#4ADE80") else Color.parseColor("#F87171"))
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAP && resultCode == RESULT_OK && data != null) {
            CaptureService.pendingResultCode = resultCode
            CaptureService.pendingData = data
            startForegroundService(Intent(this, CaptureService::class.java))
            Toast.makeText(this, "Capture OK", Toast.LENGTH_LONG).show()
            lblCap.postDelayed({ refreshStatus() }, 500)
        }
    }
}
