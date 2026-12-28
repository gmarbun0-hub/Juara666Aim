package com.juara666.aimbot

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast

class MainActivity : Activity() {
    private val REQ_CAP = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 120, 40, 40)
        }
        root.addView(Button(this).apply {
            text = "1. Aktifkan Accessibility"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        })
        root.addView(Button(this).apply {
            text = "2. Izinkan Screen Capture"
            setOnClickListener {
                val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(mgr.createScreenCaptureIntent(), REQ_CAP)
            }
        })
        root.addView(Button(this).apply {
            text = "3. Buka Game (atau buka manual)"
            setOnClickListener {
                Toast.makeText(this@MainActivity, "Buka game tembak ikan manual dari home screen", Toast.LENGTH_LONG).show()
            }
        })
        setContentView(root)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAP && resultCode == RESULT_OK && data != null) {
            AimbotService.captureCode = resultCode
            AimbotService.captureData = data
            Toast.makeText(this, "Capture OK", Toast.LENGTH_LONG).show()
        }
    }
}
