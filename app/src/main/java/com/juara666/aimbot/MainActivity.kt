package com.juara666.aimbot

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast

class MainActivity : Activity() {

    private val REQ_CAP = 1001
    private val REQ_NOTIF = 1002

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }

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
            text = "3. Buka Game (manual dari home)"
            setOnClickListener {
                Toast.makeText(this@MainActivity, "Buka game Tembak Ikan manual dari home screen", Toast.LENGTH_LONG).show()
            }
        })

        setContentView(root)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAP && resultCode == RESULT_OK && data != null) {
            CaptureService.pendingResultCode = resultCode
            CaptureService.pendingData = data
            val svc = Intent(this, CaptureService::class.java)
            startForegroundService(svc)
            Toast.makeText(this, "Capture OK", Toast.LENGTH_LONG).show()
        }
    }
}
