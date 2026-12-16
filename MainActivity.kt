package com.winlauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*

class AppInfo(val label: String, val pkg: String, val icon: Drawable)

fun arrowPath(s: Float) = Path().apply {
    moveTo(0f, 0f); lineTo(0f, 17f * s); lineTo(4f * s, 13.3f * s); lineTo(7f * s, 19.6f * s)
    lineTo(9.7f * s, 18.4f * s); lineTo(6.8f * s, 12.2f * s); lineTo(12f * s, 12.2f * s); close()
}

class WinLogo(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4DA3FF.toInt() }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val g = w * 0.07f; val s = (w - g) / 2f
        cv.drawRect(0f, 0f, s, s, p); cv.drawRect(s + g, 0f, w, s, p)
        cv.drawRect(0f, s + g, s, w, p); cv.drawRect(s + g, s + g, w, w, p)
    }
}

class ArrowIcon(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    override fun onDraw(cv: Canvas) {
        val s = height / 21f
        cv.translate((width - 12f * s) / 2f, 0f)
        cv.drawPath(arrowPath(s), p)
    }
}

class CursorView(
    ctx: Context,
    private val onClick: (Float, Float) -> Unit,
    private val onLong: (Float, Float) -> Unit,
    private val onMove: (Float, Float) -> Unit,
    private val onScroll: (Float, Float, Float) -> Unit
) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private var cx = -1f
    private var cy = -1f
    private var lx = 0f; private var ly = 0f; private var sx = 0f; private var sy = 0f
    private var lcy = 0f; private var t0 = 0L
    private var moved = false; private var multi = false; private var fired = false
    private val speed = 1.7f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val path = arrowPath(1.25f * d)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 1.6f * d; strokeJoin = Paint.Join.ROUND
    }
    private val longRun = Runnable { if (!moved && !multi) { fired = true; onLong(cx, cy) } }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (cx < 0) { cx = w / 2f; cy = h / 2f } else { cx = cx.coerceIn(0f, w.toFloat()); cy = cy.coerceIn(0f, h.toFloat()) }
    }

    override fun onDraw(c: Canvas) {
        if (cx < 0) return
        c.save(); c.translate(cx, cy); c.drawPath(path, fill); c.drawPath(path, line); c.restore()
    }

    private fun centerY(e: MotionEvent): Float { var s = 0f; for (i in 0 until e.pointerCount) s += e.getY(i); return s / e.pointerCount }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lx = e.x; ly = e.y; sx = e.x; sy = e.y; t0 = e.eventTime
                moved = false; multi = false; fired = false
                postDelayed(longRun, 500)
            }
            MotionEvent.ACTION_POINTER_DOWN -> { multi = true; removeCallbacks(longRun); lcy = centerY(e) }
            MotionEvent.ACTION_MOVE -> {
                if (multi) {
                    val c = centerY(e); onScroll(cx, cy, c - lcy); lcy = c
                } else {
                    if (!moved && Math.hypot((e.x - sx).toDouble(), (e.y - sy).toDouble()) > slop) { moved = true; removeCallbacks(longRun) }
                    if (moved) {
                        cx = (cx + (e.x - lx) * speed).coerceIn(0f, width.toFloat())
                        cy = (cy + (e.y - ly) * speed).coerceIn(0f, height.toFloat())
                        onMove(cx, cy); invalidate()
                    }
                    lx = e.x; ly = e.y
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longRun)
                if (!moved && !multi && !fired && e.eventTime - t0 < 500) onClick(cx, cy)
            }
            MotionEvent.ACTION_CANCEL -> removeCallbacks(longRun)
        }
        return true
    }
}

class MainActivity : Activity() {
    private val dm get() = resources.displayMetrics
    private fun dp(v: Int) = (v * dm.density + 0.5f).toInt()
    private fun dpf(v: Float) = v * dm.density
    private val taskbarH get() = dp(52)
    private val WHITE = Color.WHITE

    private lateinit var prefs: SharedPreferences
    private var apps: List<AppInfo> = emptyList()
    private var lastCount = -1
    private var cursorMode = true
    private var hovered: View? = null

    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var desktopGrid: GridLayout
    private lateinit var taskbarApps: LinearLayout
    private lateinit var scrim: View
    private lateinit var panel: LinearLayout
    private lateinit var search: EditText
    private lateinit var menuList: LinearLayout
    private lateinit var ctxLayer: FrameLayout
    private lateinit var cursor: CursorView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = getSharedPreferences("win", MODE_PRIVATE)
        cursorMode = prefs.getBoolean("cursor", true)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        buildUi()
        loadApps(); refreshAll()
        if (!prefs.getBoolean("tip", false)) {
            Toast.makeText(this, "Arraste para mover a setinha, toque para clicar, segure para menu, 2 dedos para rolar", Toast.LENGTH_LONG).show()
            prefs.edit().putBoolean("tip", true).apply()
        }
    }

    override fun onResume() {
        super.onResume()
        val n = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).size
        if (n != lastCount) { loadApps(); refreshAll() }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        hideStart(); hideCtx()
    }

    override fun onBackPressed() {
        if (ctxLayer.visibility == View.VISIBLE) hideCtx() else if (panel.visibility == View.VISIBLE) hideStart()
    }

    // ---------- UI ----------
    private fun buildUi() {
        root = FrameLayout(this)
        root.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.3f, 0.3f)
            gradientRadius = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
            colors = intArrayOf(0xFF8FD3FF.toInt(), 0xFF1F6FEB.toInt(), 0xFF0B1F5C.toInt())
        }
        root.setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins
        }
        content = FrameLayout(this)
        root.addView(content, FrameLayout.LayoutParams(-1, -1))

        val main = LinearLayout(this); main.orientation = LinearLayout.VERTICAL
        val desk = ScrollView(this)
        desktopGrid = GridLayout(this); desktopGrid.columnCount = 4
        desktopGrid.setPadding(0, dp(8), 0, dp(8))
        desk.addView(desktopGrid)
        main.addView(desk, LinearLayout.LayoutParams(-1, 0, 1f))
        main.addView(buildTaskbar(), LinearLayout.LayoutParams(-1, taskbarH))
        content.addView(main, FrameLayout.LayoutParams(-1, -1))

        scrim = View(this); scrim.isClickable = true; scrim.visibility = View.GONE
        scrim.setOnClickListener { hideStart() }
        content.addView(scrim, FrameLayout.LayoutParams(-1, -1).apply { bottomMargin = taskbarH })
        buildPanel()

        ctxLayer = FrameLayout(this); ctxLayer.visibility = View.GONE; ctxLayer.isClickable = true
        ctxLayer.setBackgroundColor(0x66000000); ctxLayer.setOnClickListener { hideCtx() }
        content.addView(ctxLayer, FrameLayout.LayoutParams(-1, -1))

        cursor = CursorView(this, { x, y -> clickAt(x, y) }, { x, y -> longAt(x, y) }, { x, y -> moveTo(x, y) }, { x, y, dy -> scrollAt(x, y, dy) })
        cursor.visibility = if (cursorMode) View.VISIBLE else View.GONE
        root.addView(cursor, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    private fun hoverBg(radius: Int, color: Int = 0x33FFFFFF): Drawable {
        val h = GradientDrawable().apply { setColor(color); cornerRadius = radius.toFloat() }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_hovered), h)
            addState(intArrayOf(android.R.attr.state_pressed), h)
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
    }

    private fun tbButton(inner: View, size: Int, onClick: () -> Unit): FrameLayout {
        val f = FrameLayout(this)
        f.isClickable = true; f.background = hoverBg(dp(6)); f.setOnClickListener { onClick() }
        f.addView(inner, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        f.layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { setMargins(dp(1), 0, dp(1), 0) }
        return f
    }

    private fun buildTaskbar(): View {
        val bar = FrameLayout(this)
        bar.setBackgroundColor(0xE61C1C1C.toInt())
        val center = LinearLayout(this); center.gravity = Gravity.CENTER
        center.addView(tbButton(WinLogo(this), dp(22)) { toggleStart() })
        val lupa = TextView(this).apply { text = "🔍"; textSize = 17f; gravity = Gravity.CENTER }
        center.addView(tbButton(lupa, dp(28)) { showStart(true) })
        center.addView(tbButton(ArrowIcon(this), dp(24)) { setCursorMode(!cursorMode) })
        taskbarApps = LinearLayout(this)
        center.addView(taskbarApps)
        bar.addView(center, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        val clk = TextClock(this)
        clk.format12Hour = "HH:mm\ndd/MM/yyyy"; clk.format24Hour = "HH:mm\ndd/MM/yyyy"
        clk.setTextColor(WHITE); clk.textSize = 11f; clk.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        clk.setPadding(0, 0, dp(10), 0)
        bar.addView(clk, FrameLayout.LayoutParams(-2, -1, Gravity.END))
        return bar
    }

    private fun buildPanel() {
        panel = LinearLayout(this); panel.orientation = LinearLayout.VERTICAL
        panel.isClickable = true; panel.visibility = View.GONE
        panel.setPadding(dp(16), dp(16), dp(16), dp(8))
        panel.background = GradientDrawable().apply { setColor(0xF2202020.toInt()); cornerRadius = dpf(14f); setStroke(dp(1), 0x33FFFFFF) }
        search = EditText(this).apply {
            hint = "Pesquisar aplicativos"; setTextColor(WHITE); setHintTextColor(0x99FFFFFF.toInt())
            textSize = 14f; isSingleLine = true; setPadding(dp(16), 0, dp(16), 0)
            background = GradientDrawable().apply { setColor(0x26FFFFFF); cornerRadius = dpf(22f) }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { refreshMenu() }
        })
        panel.addView(search, LinearLayout.LayoutParams(-1, dp(44)))
        val sv = ScrollView(this)
        menuList = LinearLayout(this); menuList.orientation = LinearLayout.VERTICAL
        sv.addView(menuList)
        panel.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12) })
        val foot = LinearLayout(this); foot.gravity = Gravity.CENTER_VERTICAL
        foot.addView(TextView(this).apply { text = "👤  Usuário"; setTextColor(WHITE); textSize = 14f }, LinearLayout.LayoutParams(0, -2, 1f))
        val cfg = TextView(this).apply {
            text = "⚙️"; textSize = 18f; gravity = Gravity.CENTER; isClickable = true; background = hoverBg(dp(8))
            setOnClickListener { startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        foot.addView(cfg, LinearLayout.LayoutParams(dp(44), dp(40)))
        panel.addView(foot, LinearLayout.LayoutParams(-1, dp(48)))
        content.addView(panel, FrameLayout.LayoutParams(-1, dp(520), Gravity.BOTTOM).apply { setMargins(dp(8), 0, dp(8), taskbarH + dp(8)) })
        content.addOnLayoutChangeListener { _, _, t, _, bt, _, _, _, _ ->
            val want = minOf(dp(560), (bt - t) - taskbarH - dp(16))
            if (want > 0 && panel.layoutParams.height != want) { panel.layoutParams.height = want; panel.requestLayout() }
        }
    }

    // ---------- Apps ----------
    private fun loadApps() {
        val list = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        lastCount = list.size
        apps = list.filter { it.activityInfo.packageName != packageName }
            .map { AppInfo(it.loadLabel(packageManager).toString(), it.activityInfo.packageName, it.loadIcon(packageManager)) }
            .distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
    }

    private fun refreshAll() { refreshDesktop(); refreshTaskbarApps(); refreshMenu() }

    private fun icon(a: AppInfo): Drawable = a.icon.constantState?.newDrawable() ?: a.icon

    private fun defaultPins(): MutableList<String> {
        val installed = apps.map { it.pkg }.toSet()
        val out = LinkedHashSet<String>()
        fun add(i: Intent) {
            packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.let { if (it in installed) out.add(it) }
        }
        add(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")))
        add(Intent(Intent.ACTION_DIAL))
        add(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
        if ("com.android.settings" in installed) out.add("com.android.settings")
        for (a in apps) { if (out.size >= 8) break; out.add(a.pkg) }
        return out.toMutableList()
    }

    private fun pins(): MutableList<String> {
        val s = prefs.getString("pins", null)
        if (s == null) { val d = defaultPins(); savePins(d); return d }
        return s.split(",").filter { it.isNotEmpty() }.toMutableList()
    }

    private fun savePins(l: List<String>) { prefs.edit().putString("pins", l.joinToString(",")).apply() }

    private fun togglePin(pkg: String) {
        val l = pins(); if (!l.remove(pkg)) l.add(pkg)
        savePins(l); refreshAll()
    }

    private fun launch(a: AppInfo) {
        val i = packageManager.getLaunchIntentForPackage(a.pkg) ?: return
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        hideStart(); startActivity(i)
    }

    private fun tile(a: AppInfo, desk: Boolean): View {
        val l = LinearLayout(this); l.orientation = LinearLayout.VERTICAL; l.gravity = Gravity.CENTER_HORIZONTAL
        l.setPadding(dp(4), dp(8), dp(4), dp(4)); l.isClickable = true
        l.background = hoverBg(dp(8), if (desk) 0x33FFFFFF else 0x22FFFFFF)
        l.addView(ImageView(this).apply { setImageDrawable(icon(a)) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val tv = TextView(this).apply {
            text = a.label; setTextColor(WHITE); textSize = 11f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(4), 0, 0)
            if (desk) setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        l.addView(tv, LinearLayout.LayoutParams(-1, -2))
        l.setOnClickListener { launch(a) }
        l.setOnLongClickListener { showCtx(a); true }
        return l
    }

    private fun row(a: AppInfo): View {
        val l = LinearLayout(this); l.gravity = Gravity.CENTER_VERTICAL; l.isClickable = true
        l.setPadding(dp(10), dp(6), dp(10), dp(6)); l.background = hoverBg(dp(8), 0x22FFFFFF)
        l.addView(ImageView(this).apply { setImageDrawable(icon(a)) }, LinearLayout.LayoutParams(dp(32), dp(32)))
        l.addView(TextView(this).apply { text = a.label; setTextColor(WHITE); textSize = 15f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(14) })
        l.setOnClickListener { launch(a) }
        l.setOnLongClickListener { showCtx(a); true }
        return l
    }

    private fun header(t: String) = TextView(this).apply {
        text = t; setTextColor(0xCCFFFFFF.toInt()); textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setPadding(dp(6), dp(12), 0, dp(6))
    }

    private fun refreshDesktop() {
        desktopGrid.removeAllViews()
        val by = apps.associateBy { it.pkg }
        val w = dm.widthPixels / 4
        for (p in pins()) {
            val a = by[p] ?: continue
            desktopGrid.addView(tile(a, true), GridLayout.LayoutParams().apply { width = w; height = dp(96) })
        }
    }

    private fun refreshTaskbarApps() {
        taskbarApps.removeAllViews()
        val max = (((dm.widthPixels / dm.density - 140) / 44).toInt() - 3).coerceIn(0, 6)
        val by = apps.associateBy { it.pkg }
        pins().mapNotNull { by[it] }.take(max).forEach { a ->
            val b = tbButton(ImageView(this).apply { setImageDrawable(icon(a)) }, dp(28)) { launch(a) }
            b.setOnLongClickListener { showCtx(a); true }
            taskbarApps.addView(b)
        }
    }

    private fun refreshMenu() {
        menuList.removeAllViews()
        val q = search.text.toString().trim().lowercase()
        if (q.isEmpty()) {
            menuList.addView(header("Fixados"))
            val by = apps.associateBy { it.pkg }
            val g = GridLayout(this); g.columnCount = 4
            val w = (dm.widthPixels - dp(48)) / 4
            for (p in pins()) { val a = by[p] ?: continue; g.addView(tile(a, false), GridLayout.LayoutParams().apply { width = w; height = dp(88) }) }
            menuList.addView(g)
            menuList.addView(header("Todos os aplicativos"))
            apps.forEach { menuList.addView(row(it)) }
        } else {
            menuList.addView(header("Resultados"))
            val r = apps.filter { it.label.lowercase().contains(q) }
            if (r.isEmpty()) menuList.addView(TextView(this).apply { text = "Nenhum resultado"; setTextColor(WHITE); setPadding(dp(6), dp(8), 0, 0) })
            r.forEach { menuList.addView(row(it)) }
        }
    }

    // ---------- Menu iniciar / menu de contexto ----------
    private fun imm() = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    private fun showStart(focus: Boolean) {
        panel.visibility = View.VISIBLE; scrim.visibility = View.VISIBLE
        search.setText(""); refreshMenu()
        if (focus) { search.requestFocus(); imm().showSoftInput(search, 0) }
    }

    private fun hideStart() {
        if (!::panel.isInitialized) return
        panel.visibility = View.GONE; scrim.visibility = View.GONE
        imm().hideSoftInputFromWindow(search.windowToken, 0); search.clearFocus()
    }

    private fun toggleStart() { if (panel.visibility == View.VISIBLE) hideStart() else showStart(false) }

    private fun hideCtx() { if (!::ctxLayer.isInitialized) return; ctxLayer.visibility = View.GONE; ctxLayer.removeAllViews() }

    private fun showCtx(a: AppInfo) {
        ctxLayer.removeAllViews()
        val card = LinearLayout(this); card.orientation = LinearLayout.VERTICAL; card.isClickable = true
        card.setPadding(dp(8), dp(8), dp(8), dp(8))
        card.background = GradientDrawable().apply { setColor(0xFF2B2B2B.toInt()); cornerRadius = dpf(12f); setStroke(dp(1), 0x33FFFFFF) }
        card.addView(TextView(this).apply { text = a.label; setTextColor(WHITE); textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setPadding(dp(14), dp(10), dp(14), dp(10)) })
        fun item(t: String, f: () -> Unit) = card.addView(TextView(this).apply {
            text = t; setTextColor(WHITE); textSize = 15f; setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true; background = hoverBg(dp(8)); setOnClickListener { hideCtx(); f() }
        })
        val pinned = pins().contains(a.pkg)
        item("Abrir") { launch(a) }
        item(if (pinned) "Desafixar da área de trabalho" else "Fixar na área de trabalho") { togglePin(a.pkg) }
        item("Informações do app") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        item("Desinstalar") { startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + a.pkg))) }
        ctxLayer.addView(card, FrameLayout.LayoutParams(minOf(dp(300), dm.widthPixels - dp(48)), -2, Gravity.CENTER))
        ctxLayer.visibility = View.VISIBLE
    }

    // ---------- Mouse virtual ----------
    private fun setCursorMode(on: Boolean) {
        cursorMode = on; prefs.edit().putBoolean("cursor", on).apply()
        cursor.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) { hovered?.isHovered = false; hovered = null }
        Toast.makeText(this, if (on) "Modo mouse ligado" else "Modo toque (sem setinha)", Toast.LENGTH_SHORT).show()
    }

    private fun hit(v: View, x: Float, y: Float, pred: (View) -> Boolean): View? {
        if (v.visibility != View.VISIBLE) return null
        if (x < 0 || y < 0 || x >= v.width || y >= v.height) return null
        if (v is ViewGroup) {
            for (i in v.childCount - 1 downTo 0) {
                val c = v.getChildAt(i)
                val r = hit(c, x + v.scrollX - c.left, y + v.scrollY - c.top, pred)
                if (r != null) return r
            }
        }
        return if (pred(v)) v else null
    }

    private val clickable: (View) -> Boolean = { it.isClickable || it.isLongClickable || it is EditText }

    private fun moveTo(x: Float, y: Float) {
        val t = hit(content, x, y, clickable)
        if (t !== hovered) { hovered?.isHovered = false; t?.isHovered = true; hovered = t }
    }

    private fun clickAt(x: Float, y: Float) {
        val t = hit(content, x, y, clickable) ?: return
        if (t is EditText) { t.requestFocus(); imm().showSoftInput(t, 0) } else t.performClick()
        hovered?.isHovered = false; hovered = null
        root.post { moveTo(x, y) }
    }

    private fun longAt(x: Float, y: Float) {
        val t = hit(content, x, y) { it.isLongClickable } ?: return
        t.performLongClick()
        hovered?.isHovered = false; hovered = null
    }

    private fun scrollAt(x: Float, y: Float, dy: Float) {
        (hit(content, x, y) { it is ScrollView } as? ScrollView)?.scrollBy(0, (-dy).toInt())
    }
}
