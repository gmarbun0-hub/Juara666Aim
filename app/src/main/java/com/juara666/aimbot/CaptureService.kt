package com.juara666.aimbot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager

class CaptureService : Service() {

    companion object {
        const val CHANNEL = "capture_ch"
        const val NOTIF_ID = 2
        var pendingResultCode: Int = 0
        var pendingData: Intent? = null
        @Volatile var imageReader: ImageReader? = null
        @Volatile var ready = false
        @Volatile var lost = false
    }

    private var projection: MediaProjection? = null
    private var vdisplay: VirtualDisplay? = null
    private var mpCallback: MediaProjection.Callback? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Screen capture", NotificationManager.IMPORTANCE_LOW)
        )
        startForegroundWithType()
    }

    private fun buildNotification(): Notification {
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("Juara666Aim")
            .setContentText(if (ready) "Screen capture aktif" else "Menunggu capture...")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
    }

    private fun startForegroundWithType() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun screenSize(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val b = wm.currentWindowMetrics.bounds
        return b.width() to b.height()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundWithType()
        val code = pendingResultCode
        val data = pendingData
        if (code != 0 && data != null && !ready) {
            Handler(Looper.getMainLooper()).postDelayed({
                startProjection(code, data)
            }, 300)
        }
        return START_NOT_STICKY
    }

    private fun startProjection(code: Int, data: Intent) {
        try {
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = mgr.getMediaProjection(code, data) ?: run {
                lost = true
                updateNotification()
                return
            }
            val cb = object : MediaProjection.Callback() {
                override fun onStop() {
                    lost = true
                    releaseViews()
                    updateNotification()
                }
            }
            mp.registerCallback(cb, Handler(Looper.getMainLooper()))
            mpCallback = cb
            projection = mp

            val (w, h) = screenSize()
            val dpi = resources.displayMetrics.densityDpi
            val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            vdisplay = mp.createVirtualDisplay(
                "aim-capture", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface, null, Handler(Looper.getMainLooper())
            )
            imageReader = reader
            ready = true
            lost = false
            pendingResultCode = 0
            pendingData = null
            updateNotification()
        } catch (e: Throwable) {
            ready = false
            imageReader = null
            lost = true
            updateNotification()
        }
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification())
        } catch (_: Throwable) {}
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (ready && projection != null) {
            try {
                val (w, h) = screenSize()
                val dpi = resources.displayMetrics.densityDpi
                val oldReader = imageReader
                val newReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
                vdisplay?.surface = newReader.surface
                vdisplay?.resize(w, h, dpi)
                imageReader = newReader
                try { oldReader?.close() } catch (_: Throwable) {}
            } catch (_: Throwable) {}
        }
    }

    private fun releaseViews() {
        ready = false
        try { vdisplay?.release() } catch (_: Throwable) {}
        vdisplay = null
        try { imageReader?.close() } catch (_: Throwable) {}
        imageReader = null
    }

    override fun onDestroy() {
        releaseViews()
        try { mpCallback?.let { projection?.unregisterCallback(it) } } catch (_: Throwable) {}
        try { projection?.stop() } catch (_: Throwable) {}
        projection = null
        mpCallback = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
