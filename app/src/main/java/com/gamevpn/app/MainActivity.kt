package com.gamevpn.app

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

class PowerIconView(ctx: Context) : View(ctx) {
    var color: Int = Color.WHITE
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val s = minOf(w, h)
        p.color = color
        p.strokeWidth = s * 0.09f
        val r = s * 0.36f
        val cx = w / 2
        val cy = h / 2 + s * 0.03f
        c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -60f, 300f, false, p)
        c.drawLine(cx, cy - r * 1.05f, cx, cy - r * 0.1f, p)
    }
}

class MainActivity : Activity() {
    data class App(val pkg: String, val label: String, val icon: Drawable)

    private val GREEN = Color.parseColor("#00E5A0")
    private val CYAN = Color.parseColor("#00B8FF")
    private val CARD = Color.parseColor("#131D33")
    private val CARD_SEL = Color.parseColor("#0F2E33")
    private val MUTED = Color.parseColor("#8392AD")
    private val OFF = Color.parseColor("#2A3858")
    private val DARK = Color.parseColor("#06251C")

    private var all: List<App> = emptyList()
    private var shown: List<App> = emptyList()
    private val selected = mutableSetOf<String>()

    private lateinit var glow: View
    private lateinit var ring: View
    private lateinit var core: View
    private lateinit var powerIcon: PowerIconView
    private lateinit var statusTitle: TextView
    private lateinit var statusSub: TextView
    private lateinit var statCount: TextView
    private lateinit var statDns: TextView
    private val chips = mutableListOf<Pair<String, TextView>>()
    private var pulse: ValueAnimator? = null
    private val handler = Handler(Looper.getMainLooper())
    private val prefs get() = getSharedPreferences("p", Context.MODE_PRIVATE)

    private val dnsPresets = listOf(
        "Cloudflare" to "one.one.one.one",
        "Google" to "dns.google",
        "AdGuard" to "dns.adguard.com",
        "تلقائي" to ""
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, r: Int, stroke: Int = 0, strokeColor: Int = 0) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(r).toFloat()
            if (stroke > 0) setStroke(dp(stroke), strokeColor)
        }

    private fun lp(w: Int = -1, h: Int = -2, top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top); bottomMargin = dp(bottom) }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(p: Int) = shown[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, v: View?, g: ViewGroup): View {
            val ctx = this@MainActivity
            val a = shown[p]
            val sel = a.pkg in selected

            val outer = LinearLayout(ctx).apply { setPadding(0, 0, 0, dp(8)) }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = if (sel) rounded(CARD_SEL, 16, 1, Color.argb(120, 0, 229, 160)) else rounded(CARD, 16)
            }

            val check = TextView(ctx).apply {
                gravity = Gravity.CENTER
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(DARK)
                text = if (sel) "✓" else ""
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (sel) setColor(GREEN) else { setColor(Color.TRANSPARENT); setStroke(dp(2), OFF) }
                }
            }
            row.addView(check, LinearLayout.LayoutParams(dp(26), dp(26)))

            row.addView(TextView(ctx).apply {
                text = a.label
                textSize = 16f
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(12), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))

            val icon = ImageView(ctx).apply {
                setImageDrawable(a.icon.constantState?.newDrawable() ?: a.icon)
                background = rounded(Color.TRANSPARENT, 11)
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
            }
            row.addView(icon, LinearLayout.LayoutParams(dp(44), dp(44)))

            outer.addView(row, LinearLayout.LayoutParams(-1, -2))
            return outer
        }
    }

    private val reapply = Runnable {
        if (prefs.getBoolean("on", false)) {
            if (selected.isEmpty()) stopVpn() else launch()
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        window.statusBarColor = Color.parseColor("#060B16")
        window.navigationBarColor = Color.parseColor("#0E1A33")
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 0)

        selected.addAll(prefs.getStringSet("sel", emptySet())!!)
        val pm = packageManager
        all = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { App(it.activityInfo.packageName, it.loadLabel(pm).toString(), it.loadIcon(pm)) }
            .filter { it.pkg != packageName }
            .distinctBy { it.pkg }
            .sortedWith(compareByDescending<App> { it.pkg in selected }.thenBy { it.label.lowercase() })
        shown = all

        val root = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#060B16"), Color.parseColor("#0E1A33"))
            )
        }

        val lv = ListView(this)
        lv.divider = null
        lv.dividerHeight = 0
        lv.setBackgroundColor(Color.TRANSPARENT)
        lv.cacheColorHint = Color.TRANSPARENT
        lv.clipToPadding = false
        lv.setPadding(dp(16), dp(28), dp(16), dp(24))
        lv.overScrollMode = View.OVER_SCROLL_NEVER
        lv.isVerticalScrollBarEnabled = false
        lv.addHeaderView(buildHeader(), null, false)
        lv.adapter = adapter
        lv.onItemClickListener = AdapterView.OnItemClickListener { _, _, pos, _ ->
            val idx = pos - lv.headerViewsCount
            if (idx in shown.indices) toggleApp(shown[idx].pkg)
        }
        root.addView(lv, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    private fun section(text: String, top: Int = 22) = TextView(this).apply {
        this.text = text
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        gravity = Gravity.RIGHT
        layoutParams = lp(top = top)
    }

    private fun statCard(label: String, valueView: TextView, marginStart: Int): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(14), dp(12), dp(14))
            background = rounded(CARD, 18)
        }
        c.addView(TextView(this).apply { text = label; textSize = 12f; setTextColor(MUTED); gravity = Gravity.CENTER })
        valueView.apply { textSize = 18f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE); gravity = Gravity.CENTER }
        c.addView(valueView, lp(top = 4))
        c.layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(marginStart) }
        return c
    }

    private fun buildHeader(): View {
        val h = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val title = SpannableString("Game VPN").apply {
            setSpan(ForegroundColorSpan(GREEN), 5, 8, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        h.addView(TextView(this).apply {
            text = title; textSize = 30f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE); gravity = Gravity.CENTER
        }, lp())
        h.addView(TextView(this).apply {
            text = "أطفئ الإنترنت عن كل شيء إلا ألعابك"
            textSize = 13f; setTextColor(MUTED); gravity = Gravity.CENTER
        }, lp(top = 4))

        // زر التشغيل
        val size = dp(220)
        val hero = FrameLayout(this)
        hero.clipChildren = false
        glow = View(this)
        ring = View(this)
        core = View(this)
        powerIcon = PowerIconView(this)
        hero.addView(glow, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        hero.addView(ring, FrameLayout.LayoutParams(dp(156), dp(156), Gravity.CENTER))
        hero.addView(core, FrameLayout.LayoutParams(dp(128), dp(128), Gravity.CENTER))
        hero.addView(powerIcon, FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER))
        hero.setOnClickListener { if (prefs.getBoolean("on", false)) stopVpn() else startVpn() }
        val heroWrap = LinearLayout(this).apply { gravity = Gravity.CENTER }
        heroWrap.addView(hero, LinearLayout.LayoutParams(size, size))
        h.addView(heroWrap, lp(top = 8))

        statusTitle = TextView(this).apply { textSize = 24f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER }
        statusSub = TextView(this).apply { textSize = 13f; setTextColor(MUTED); gravity = Gravity.CENTER }
        h.addView(statusTitle, lp(top = 4))
        h.addView(statusSub, lp(top = 4))

        // بطاقات الإحصاء
        statCount = TextView(this)
        statDns = TextView(this)
        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        stats.addView(statCard("DNS", statDns, 0))
        stats.addView(statCard("الألعاب المختارة", statCount, 10))
        h.addView(stats, lp(top = 20))

        // DNS
        h.addView(section("خادم DNS"))
        h.addView(TextView(this).apply {
            text = "يُطبَّق على النظام كله (أندرويد 9 أو أحدث)"
            textSize = 12f; setTextColor(MUTED); gravity = Gravity.RIGHT
        }, lp(top = 2))
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        dnsPresets.forEach { (name, host) ->
            val chip = TextView(this).apply {
                text = name; textSize = 14f
                setPadding(dp(18), dp(10), dp(18), dp(10))
                setOnClickListener { applyDns(name, host) }
            }
            chips.add(name to chip)
            chipRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }
        h.addView(scroll, lp(top = 10))

        // البحث
        h.addView(section("اختر ألعابك"))
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(2))
            background = rounded(CARD, 16)
        }
        val search = EditText(this).apply {
            hint = "ابحث عن لعبة..."
            setHintTextColor(MUTED); setTextColor(Color.WHITE); textSize = 15f
            setSingleLine(); gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
            background = null
            setPadding(dp(8), dp(12), dp(8), dp(12))
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) {
                val q = e?.toString().orEmpty().trim().lowercase()
                shown = if (q.isEmpty()) all else all.filter { it.label.lowercase().contains(q) }
                adapter.notifyDataSetChanged()
            }
        })
        searchRow.addView(search, LinearLayout.LayoutParams(0, -2, 1f))
        searchRow.addView(TextView(this).apply { text = "🔍"; textSize = 16f })
        h.addView(searchRow, lp(top = 10, bottom = 12))
        return h
    }

    override fun onResume() { super.onResume(); refresh() }
    override fun onPause() { pulse?.cancel(); super.onPause() }

    private fun startPulse() {
        if (pulse?.isRunning == true) return
        pulse = ValueAnimator.ofFloat(0.92f, 1.08f).apply {
            duration = 1300
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                val f = it.animatedValue as Float
                glow.scaleX = f
                glow.scaleY = f
            }
            start()
        }
    }

    private fun refresh() {
        val on = prefs.getBoolean("on", false)

        glow.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = dp(110).toFloat()
            colors = intArrayOf(Color.argb(if (on) 120 else 40, 0, 229, 160), Color.argb(0, 0, 229, 160))
        }
        ring.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
            setStroke(dp(3), if (on) GREEN else OFF)
        }
        core.background = if (on) {
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(GREEN, CYAN)).apply { shape = GradientDrawable.OVAL }
        } else {
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#1B2742")) }
        }
        powerIcon.color = if (on) DARK else Color.WHITE

        if (on) startPulse() else { pulse?.cancel(); glow.scaleX = 1f; glow.scaleY = 1f }

        statusTitle.text = if (on) "متصل" else "غير متصل"
        statusTitle.setTextColor(if (on) GREEN else Color.WHITE)
        statusSub.text = when {
            on -> "الإنترنت مفتوح للألعاب المختارة فقط"
            selected.isEmpty() -> "اختر لعبة من الأسفل ثم اضغط للتشغيل"
            else -> "اضغط الزر للتشغيل"
        }

        statCount.text = selected.size.toString()
        val dns = prefs.getString("dns", "تلقائي") ?: "تلقائي"
        statDns.text = dns
        chips.forEach { (name, chip) ->
            val active = name == dns
            chip.background = if (active) rounded(GREEN, 20) else rounded(CARD, 20)
            chip.setTextColor(if (active) DARK else Color.WHITE)
            chip.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun toggleApp(pkg: String) {
        if (!selected.remove(pkg)) selected.add(pkg)
        prefs.edit().putStringSet("sel", selected.toSet()).apply()
        adapter.notifyDataSetChanged()
        refresh()
        handler.removeCallbacks(reapply)
        handler.postDelayed(reapply, 800)
    }

    private fun startVpn() {
        if (selected.isEmpty()) {
            Toast.makeText(this, "اختر لعبة واحدة على الأقل", Toast.LENGTH_SHORT).show()
            return
        }
        val p = VpnService.prepare(this)
        if (p != null) startActivityForResult(p, 1) else launch()
    }

    private fun launch() {
        startForegroundService(
            Intent(this, GameVpnService::class.java).putStringArrayListExtra("apps", ArrayList(selected))
        )
        handler.postDelayed({ refresh() }, 600)
    }

    private fun stopVpn() {
        startService(Intent(this, GameVpnService::class.java).setAction(GameVpnService.ACTION_STOP))
        handler.postDelayed({ refresh() }, 600)
    }

    override fun onActivityResult(r: Int, c: Int, d: Intent?) {
        if (r == 1 && c == RESULT_OK) launch()
    }

    private fun applyDns(name: String, host: String) {
        try {
            val cr = contentResolver
            if (host.isEmpty()) {
                Settings.Global.putString(cr, "private_dns_mode", "opportunistic")
            } else {
                Settings.Global.putString(cr, "private_dns_specifier", host)
                Settings.Global.putString(cr, "private_dns_mode", "hostname")
            }
            prefs.edit().putString("dns", name).apply()
            refresh()
            Toast.makeText(this, "تم تغيير DNS إلى $name", Toast.LENGTH_SHORT).show()
        } catch (e: SecurityException) {
            val msg = "لا توجد صلاحية. نفّذ مرة واحدة من حاسوب:\nadb shell pm grant com.gamevpn.app android.permission.WRITE_SECURE_SETTINGS\n\nأو غيّره يدوياً: الإعدادات > DNS الخاص" +
                (if (host.isNotEmpty()) "\nالقيمة: $host" else "")
            AlertDialog.Builder(this).setMessage(msg)
                .setPositiveButton("فتح الإعدادات") { _, _ -> startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
                .setNegativeButton("إغلاق", null).show()
        }
    }
}
