package com.gamevpn.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.*

class MainActivity : Activity() {
    private lateinit var apps: List<Pair<String, String>>
    private lateinit var list: ListView
    private lateinit var toggle: Button
    private val dnsPresets = listOf(
        "Cloudflare" to "one.one.one.one", "Google" to "dns.google",
        "AdGuard" to "dns.adguard.com", "إيقاف (تلقائي)" to ""
    )

    private val prefs get() = getSharedPreferences("p", MODE_PRIVATE)

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 0)
        val pm = packageManager
        apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0B1220")); setPadding(24, 48, 24, 24) }
        root.addView(TextView(this).apply { text = "⚡ Game VPN"; textSize = 24f; setTextColor(Color.parseColor("#00E5A0")) })
        root.addView(TextView(this).apply { text = "اختر الألعاب، وسيُقطع الإنترنت عن كل ما سواها"; setTextColor(Color.LTGRAY) })

        toggle = Button(this); root.addView(toggle)
        val dnsBtn = Button(this).apply { text = "تغيير DNS" ; setOnClickListener { pickDns() } }
        root.addView(dnsBtn)

        list = ListView(this).apply {
            choiceMode = ListView.CHOICE_MODE_MULTIPLE
            adapter = object : ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_list_item_multiple_choice, apps.map { it.second }) {
                override fun getView(p: Int, v: android.view.View?, g: android.view.ViewGroup): android.view.View =
                    super.getView(p, v, g).also { (it as TextView).setTextColor(Color.WHITE) }
            }
            val saved = prefs.getStringSet("sel", emptySet())!!
            apps.forEachIndexed { i, a -> setItemChecked(i, a.first in saved) }
            setOnItemClickListener { _, _, _, _ -> save() }
        }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        toggle.setOnClickListener { if (prefs.getBoolean("on", false)) stopVpn() else startVpn() }
    }

    override fun onResume() { super.onResume(); refresh() }
    private fun refresh() { toggle.text = if (prefs.getBoolean("on", false)) "إيقاف" else "تشغيل" }

    private fun selected(): ArrayList<String> {
        val out = ArrayList<String>()
        for (i in apps.indices) if (list.isItemChecked(i)) out.add(apps[i].first)
        return out
    }
    private fun save() { prefs.edit().putStringSet("sel", selected().toSet()).apply() }

    private fun startVpn() {
        save()
        val p = VpnService.prepare(this)
        if (p != null) startActivityForResult(p, 1) else launch()
    }
    private fun launch() {
        startForegroundService(Intent(this, GameVpnService::class.java).putStringArrayListExtra("apps", selected()))
        toggle.postDelayed({ refresh() }, 600)
    }
    private fun stopVpn() {
        startService(Intent(this, GameVpnService::class.java).setAction(GameVpnService.ACTION_STOP))
        toggle.postDelayed({ refresh() }, 600)
    }
    override fun onActivityResult(r: Int, c: Int, d: Intent?) { if (r == 1 && c == RESULT_OK) launch() }

    private fun pickDns() {
        android.app.AlertDialog.Builder(this).setTitle("اختر DNS")
            .setItems(dnsPresets.map { it.first }.toTypedArray()) { _, i -> applyDns(dnsPresets[i].second) }.show()
    }
    private fun applyDns(host: String) {
        try {
            val cr = contentResolver
            if (host.isEmpty()) Settings.Global.putString(cr, "private_dns_mode", "opportunistic")
            else { Settings.Global.putString(cr, "private_dns_specifier", host); Settings.Global.putString(cr, "private_dns_mode", "hostname") }
            Toast.makeText(this, "تم تغيير DNS", Toast.LENGTH_SHORT).show()
        } catch (e: SecurityException) {
            val msg = "لا توجد صلاحية. نفّذ مرة واحدة من حاسوب:\nadb shell pm grant com.gamevpn.app android.permission.WRITE_SECURE_SETTINGS\n\nأو غيّره يدوياً: الإعدادات > DNS الخاص" + (if (host.isNotEmpty()) "\nالقيمة: $host" else "")
            android.app.AlertDialog.Builder(this).setMessage(msg)
                .setPositiveButton("فتح الإعدادات") { _, _ -> startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
                .setNegativeButton("إغلاق", null).show()
        }
    }
}
