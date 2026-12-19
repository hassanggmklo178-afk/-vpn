package com.gamevpn.app

import android.app.*
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream

class GameVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    @Volatile private var running = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stop(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("vpn", "Game VPN", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "vpn")
            .setContentTitle("Game VPN يعمل")
            .setContentText("الإنترنت مفتوح للألعاب المختارة فقط")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        startForeground(1, n)
        start(intent?.getStringArrayListExtra("apps") ?: arrayListOf())
        return START_STICKY
    }

    private fun start(allowed: List<String>) {
        tun?.close()
        val b = Builder().setSession("GameVPN")
            .addAddress("10.8.0.2", 32).addRoute("0.0.0.0", 0)
            .addAddress("fd00::2", 128).addRoute("::", 0)
            .setBlocking(true)
        val extras = listOf(
    "com.google.android.gms", "com.android.vending", "com.google.android.gsf",
    "com.google.android.play.games", "com.android.providers.downloads",
    "com.google.android.webview", "com.android.chrome"
)
(allowed + extras).distinct().forEach { try { b.addDisallowedApplication(it) } catch (_: Exception) {} }
        tun = b.establish()
        running = true
        val fd = tun ?: return
        Thread {
            val input = FileInputStream(fd.fileDescriptor)
            val buf = ByteArray(32767)
            try { while (running && input.read(buf) >= 0) { } } catch (_: Exception) {}
        }.start()
        getSharedPreferences("p", MODE_PRIVATE).edit().putBoolean("on", true).apply()
    }

    private fun stop() {
        running = false
        tun?.close(); tun = null
        getSharedPreferences("p", MODE_PRIVATE).edit().putBoolean("on", false).apply()
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    override fun onRevoke() { stop() }
    override fun onDestroy() { running = false; tun?.close(); super.onDestroy() }

    companion object { const val ACTION_STOP = "stop" }
}
