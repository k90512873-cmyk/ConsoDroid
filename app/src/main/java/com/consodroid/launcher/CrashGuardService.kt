package com.consodroid.launcher

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

class CrashGuardService : Service() {

    companion object {
        const val ACTION_START_GUARD = "com.consodroid.START_GUARD"
        const val ACTION_STOP_GUARD = "com.consodroid.STOP_GUARD"
        const val EXTRA_TARGET_PACKAGE = "target_package"
        const val EXTRA_GAME_TITLE = "game_title"
        private const val CHANNEL_ID = "consodroid_crash_guard"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var targetPackage: String = ""
    private var gameTitle: String = ""
    private var isMonitoring = false

    private val checkRunnable = object : Runnable {
        override fun run() {
            if (!isMonitoring) return

            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)

            val availMb = memInfo.availMem / (1024 * 1024)
            val tempC = readBatteryTemperatureCelsius()

            if (memInfo.lowMemory || availMb < 420L || tempC >= 44.0f) {
                isMonitoring = false
                triggerPreCrashSaveAlert(availMb, tempC)
                stopSelf()
                return
            }

            handler.postDelayed(this, 4500L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_GUARD -> {
                targetPackage = intent.getStringExtra(EXTRA_TARGET_PACKAGE) ?: ""
                gameTitle = intent.getStringExtra(EXTRA_GAME_TITLE) ?: "Game"
                startForegroundGuard()
                isMonitoring = true
                handler.removeCallbacks(checkRunnable)
                handler.postDelayed(checkRunnable, 8000L)
            }
            ACTION_STOP_GUARD -> {
                isMonitoring = false
                handler.removeCallbacks(checkRunnable)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundGuard() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ConsoDroid Anti-Crash Guard",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = builder
            .setContentTitle("ConsoDroid • Session Guard")
            .setContentText("Monitoring RAM & Temp: $gameTitle")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .build()

        startForeground(101, notification)
    }

    private fun readBatteryTemperatureCelsius(): Float {
        val batteryIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
        return tenths / 10f
    }

    private fun triggerPreCrashSaveAlert(availMb: Long, tempC: Float) {
        val returnIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            putExtra("PRE_CRASH_ALERT", true)
            putExtra("ALERT_AVAIL_MB", availMb)
            putExtra("ALERT_TEMP_C", tempC)
            putExtra("ALERT_TARGET_PKG", targetPackage)
            putExtra("ALERT_GAME_TITLE", gameTitle)
        }
        startActivity(returnIntent)
    }

    override fun onDestroy() {
        isMonitoring = false
        handler.removeCallbacks(checkRunnable)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
