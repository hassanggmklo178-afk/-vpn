package com.gamevpn.app

import android.app.*
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import java.io.FileInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

class GameVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    @Volatile private var running = false
    private var overlay: TextView? = null
    private var wm: WindowManager? = null
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var pingMs = -2
    @Volatile private var pinging = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stop(); return START_NOT_STICKY }
            ACTION_OVERLAY -> { updateOverlay(); return START_STICKY }
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("vpn", "Game VPN", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "vpn")
            .setContentTitle("Game VPN يعمل")
            .setContentText("الإنترنت مفتوح للألعاب المختارة فقط")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        startForeground(1, n)
        val apps = intent?.getStringArrayListExtra("apps")
            ?: getSharedPreferences("p", MODE_PRIVATE).getStringSet("sel", emptySet())!!.toList()
        start(apps)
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
            "com.google.android.webview", "com.android.chrome", packageName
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
        updateOverlay()
    }

    private fun stop() {
        running = false
        removeOverlay()
        tun?.close(); tun = null
        getSharedPreferences("p", MODE_PRIVATE).edit().putBoolean("on", false).apply()
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    // ---------- العرض فوق اللعبة ----------
    private fun updateOverlay() {
        val p = getSharedPreferences("p", MODE_PRIVATE)
        val want = (p.getBoolean("show_temp", false) || p.getBoolean("show_ping", false)) &&
            Settings.canDrawOverlays(this) && running
        if (!want) { removeOverlay(); return }
        if (overlay == null) createOverlay()
        ui.removeCallbacks(tick)
        tick.run()
    }

    private fun createOverlay() {
        val tv = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.argb(170, 0, 0, 0))
                cornerRadius = dp(12).toFloat()
            }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(8); y = dp(24) }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        try { wm?.addView(tv, lp); overlay = tv } catch (_: Exception) { overlay = null }
    }

    private fun removeOverlay() {
        ui.removeCallbacks(tick)
        try { overlay?.let { wm?.removeView(it) } } catch (_: Exception) {}
        overlay = null
    }

    private fun batteryTemp(): Float {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
    }

    private fun throttled(): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val pm = getSystemService(PowerManager::class.java)
        return pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
    }

    private fun measurePing() {
        pinging = true
        Thread {
            val t0 = System.nanoTime()
            pingMs = try {
                Socket().use { it.connect(InetSocketAddress("1.1.1.1", 443), 1500) }
                ((System.nanoTime() - t0) / 1_000_000).toInt()
            } catch (e: Exception) { -1 }
            pinging = false
        }.start()
    }

    private val tick = object : Runnable {
        override fun run() {
            val tv = overlay ?: return
            val p = getSharedPreferences("p", MODE_PRIVATE)
            val sb = SpannableStringBuilder()
            fun add(text: String, color: Int) {
                val s = sb.length
                sb.append(text)
                sb.setSpan(ForegroundColorSpan(color), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (p.getBoolean("show_temp", false)) {
                val t = batteryTemp()
                val hot = t >= 42f || throttled()
                val c = when { hot -> RED; t >= 40f -> ORANGE; else -> GREEN }
                add("🌡 " + String.format(Locale.US, "%.1f", t) + "°C" + (if (hot) " ⚠" else ""), c)
            }
            if (p.getBoolean("show_ping", false)) {
                if (sb.isNotEmpty()) add("   ", Color.WHITE)
                val ms = pingMs
                val txt = when { ms == -2 -> "…"; ms < 0 -> "—"; else -> "${ms}ms" }
                val c = when { ms < 0 -> RED; ms < 60 -> GREEN; ms < 120 -> ORANGE; else -> RED }
                add("📶 $txt", c)
                if (!pinging) measurePing()
            }
            tv.text = sb
            ui.postDelayed(this, 2000)
        }
    }

    override fun onRevoke() { stop() }
    override fun onDestroy() { running = false; removeOverlay(); tun?.close(); super.onDestroy() }

    companion object {
        const val ACTION_STOP = "stop"
        const val ACTION_OVERLAY = "overlay"
        val GREEN = Color.parseColor("#00E5A0")
        val ORANGE = Color.parseColor("#FFB020")
        val RED = Color.parseColor("#FF4D4D")
    }
}
