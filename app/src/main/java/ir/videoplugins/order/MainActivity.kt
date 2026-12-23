package ir.videoplugins.order
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import java.util.concurrent.Executors

class MainActivity : Activity() {
  private lateinit var s: Store
  private lateinit var p: Palette
  private val io = Executors.newFixedThreadPool(3)
  private val ui = Handler(Looper.getMainLooper())
  private var orders = listOf<Order>()
  private var filter = "all"
  private var query = ""
  private var tab = 0
  private var shell = false
  private var content: FrameLayout? = null
  private var navBar: LinearLayout? = null
  private var swipe: SwipeRefreshLayout? = null
  private var homeBox: LinearLayout? = null
  private var listBox: LinearLayout? = null
  private var chipBox: LinearLayout? = null
  private var searchBox: EditText? = null
  private var pendingSms: Triple<String, String, Int>? = null
  private val tick = object : Runnable {
    override fun run() { if (shell) load(false); ui.postDelayed(this, 20_000) }
  }

  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    s = Store(this)
    // dialogs, lists and switches take their text colours from the theme, so it must match day or night
    setTheme(if (isNight(this, s.theme)) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
    p = Palette(isNight(this, s.theme))
    window.statusBarColor = p.bg; window.navigationBarColor = p.card
    if (!p.dark) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or (if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
    Notifier.channels(this)
    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
      requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    if (s.token == null) showLogin() else { showMain(); Alarms.schedule(this) }
    if (b == null) showSplash()
  }

  override fun onResume() { super.onResume(); if (isNight(this, s.theme) != p.dark) recreate(); ui.removeCallbacks(tick); ui.postDelayed(tick, 20_000); if (shell) load(false) }
  override fun onPause() { super.onPause(); ui.removeCallbacks(tick) }

  private fun root(content: View): View = FrameLayout(this).apply {
    setBackgroundColor(p.bg); fitsSystemWindows = true; layoutDirection = View.LAYOUT_DIRECTION_RTL
    addView(content, FrameLayout.LayoutParams(-1, -1))
  }

  private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

  private fun circle(size: Int, bg: Int, inner: View) = FrameLayout(this).apply {
    background = pill(bg, size / 2); addView(inner, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)); layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
  }

  private fun glyph(res: Int, tint: Int) = ImageView(this).apply { setImageResource(res); setColorFilter(tint) }

  // ---------- splash ----------
  private fun showSplash() {
    val logo = ImageView(this).apply { setImageResource(R.drawable.logo) }
    val splash = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; isClickable = true; setBackgroundColor(getColor(R.color.ink))
      addView(logo, LinearLayout.LayoutParams(dp(150), dp(150)))
      addView(tv("VP Order", 26f, Color.WHITE, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) })
      addView(tv("مدیریت سفارش‌های ویدیو پلاگین", 13f, 0xFFFFCC00.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) })
    }
    addContentView(splash, ViewGroup.LayoutParams(-1, -1))
    logo.alpha = 0f; logo.scaleX = .8f; logo.scaleY = .8f
    logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(800).start()
    splash.postDelayed({ splash.animate().alpha(0f).setDuration(350).withEndAction { (splash.parent as ViewGroup).removeView(splash) }.start() }, 1700)
  }

  // ---------- login ----------
  private fun input(hint: String, secret: Boolean, value: String = "") = EditText(this).apply {
    this.hint = hint; setText(value); textSize = 15f; setTextColor(p.text); setHintTextColor(p.sub); typeface = font()
    background = pill(p.field, 14, 1, p.line); setPadding(dp(16), 0, dp(16), 0); layoutDirection = View.LAYOUT_DIRECTION_LTR; gravity = Gravity.START or Gravity.CENTER_VERTICAL
    inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
    setSingleLine()
  }

  private fun showLogin() {
    listBox = null; swipe = null
    val user = input("نام کاربری یا ایمیل", false, s.user)
    val pass = input("رمز عبور", true)
    val site = input("آدرس سایت", false, s.base)
    val err = tv("", 12f, p.red).apply { gravity = Gravity.CENTER }
    lateinit var go: Button
    go = btn("ورود", p.accent, p.onAccent) {
      val u = user.text.toString().trim(); val pw = pass.text.toString(); val b = site.text.toString().trim().trimEnd('/')
      if (u.isEmpty() || pw.isEmpty()) { err.text = "نام کاربری و رمز عبور را وارد کنید"; return@btn }
      go.isEnabled = false; go.text = "در حال ورود…"; err.text = ""
      io.execute {
        try {
          Site.login(this, b, u, pw, "")
          ui.post {
            PollWorker.schedule(this); Alarms.schedule(this)
            showMain(); askBattery()
          }
        } catch (e: Api.Fail) { ui.post { err.text = e.message; go.isEnabled = true; go.text = "ورود" } }
      }
    }
    go.textSize = 15f
    val col = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(28), dp(48), dp(28), dp(24))
      addView(ImageView(context).apply { setImageResource(R.drawable.logo) }, LinearLayout.LayoutParams(dp(96), dp(96)))
      addView(tv("VP Order", 24f, p.text, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
      addView(tv("با نام کاربری و رمز مدیریت سایت وارد شوید", 13f, p.sub).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(28)) })
      for (v in listOf(user, pass, site)) addView(v, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(12) })
      addView(err, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
      addView(go, LinearLayout.LayoutParams(-1, dp(52)))
      addView(tv("فقط یک بار وارد می‌شوید و دیگر لازم نیست دوباره وارد شوید.", 11f, p.sub).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) })
    }
    setContentView(root(ScrollView(this).apply { addView(col) }))
  }

  // ---------- shell: three tabs, like a payment app ----------
  private fun showMain() {
    shell = true
    val area = FrameLayout(this); content = area
    navBar = nav()
    val col = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      addView(area, LinearLayout.LayoutParams(-1, 0, 1f)); addView(navBar)
    }
    setContentView(root(col))
    if (orders.isEmpty()) orders = s.loadOrders()
    selectTab(tab)
    load(true)
  }

  private fun nav(): LinearLayout = LinearLayout(this).apply {
    setBackgroundColor(p.card); setPadding(0, dp(8), 0, dp(8))
    listOf(Triple("خانه", R.drawable.i_home, 0), Triple("سفارش‌ها", R.drawable.i_list, 1), Triple("تنظیمات", R.drawable.i_gear, 2)).forEach { (name, res, i) ->
      val holder = FrameLayout(context).apply { addView(glyph(res, p.sub), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)) }
      val item = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; tag = i
        addView(holder, LinearLayout.LayoutParams(dp(60), dp(32)))
        addView(tv(name, 10f, p.sub).apply { gravity = Gravity.CENTER })
        setOnClickListener { selectTab(i) }
      }
      addView(item, LinearLayout.LayoutParams(0, -2, 1f))
    }
  }

  private fun refreshNav() {
    val bar = navBar ?: return
    for (k in 0 until bar.childCount) {
      val item = bar.getChildAt(k) as LinearLayout; val on = item.tag == tab
      val holder = item.getChildAt(0) as FrameLayout; val label = item.getChildAt(1) as TextView
      holder.background = if (on) pill(p.accent, 16) else null
      (holder.getChildAt(0) as ImageView).setColorFilter(if (on) p.onAccent else p.sub)
      label.setTextColor(if (on) p.text else p.sub)
    }
  }

  private fun selectTab(i: Int) {
    tab = i; swipe = null; homeBox = null; listBox = null; chipBox = null; searchBox = null
    val area = content ?: return
    area.removeAllViews()
    area.addView(when (i) { 0 -> homeView(); 1 -> ordersView(); else -> settingsView() }, FrameLayout.LayoutParams(-1, -1))
    refreshNav()
  }

  private fun refreshViews() { when (tab) { 0 -> fillHome(); 1 -> { renderChips(); renderOrders() } } }

  private fun load(manual: Boolean) {
    if (manual) swipe?.isRefreshing = true
    io.execute {
      try {
        val l = Checker.run(this, notify = false)
        ui.post { if (l != null) orders = l; swipe?.isRefreshing = false; refreshViews() }
      } catch (e: Api.Fail) {
        ui.post {
          swipe?.isRefreshing = false
          if (e.code == 401) { s.logout(); shell = false; showLogin() } else if (manual || orders.isEmpty()) toast(e.message ?: "خطا")
        }
      }
    }
  }

  private fun openOrders(f: String, search: Boolean = false) {
    filter = f; query = ""; selectTab(1)
    if (search) searchBox?.let { it.requestFocus(); (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(it, 0) }
  }

  private fun kindIcon(kind: String) = when (kind) { "ok" -> R.drawable.i_done; "info" -> R.drawable.i_clock; else -> R.drawable.i_x }

  private fun tile(res: Int, name: String, color: Int, f: () -> Unit) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; background = pill(p.card, 18, 1, p.line); setPadding(dp(4), dp(12), dp(4), dp(10))
    addView(circle(42, color, glyph(res, if (color == p.accent) p.onAccent else Color.WHITE)))
    addView(tv(name, 11f, p.text, true).apply { gravity = Gravity.CENTER; maxLines = 1; setPadding(0, dp(7), 0, 0) })
    setOnClickListener { f() }
  }

  private fun tiles(vararg b: View) = LinearLayout(this).apply {
    b.forEach { addView(it, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(4); marginEnd = dp(4) }) }
  }

  private fun statusChip(o: Order, size: Float = 11f): TextView {
    val (fg, bg) = p.chip(o.kind)
    return tv(o.label, size, fg, true).apply { background = pill(bg, 12); setPadding(dp(10), dp(3), dp(10), dp(3)) }
  }

  private val photo get() = java.io.File(filesDir, "avatar.jpg")

  private fun avatar() = ImageView(this).apply {
    val b = if (photo.exists()) android.graphics.BitmapFactory.decodeFile(photo.path) else null
    if (b != null) { setImageBitmap(b); scaleType = ImageView.ScaleType.CENTER_CROP } else setImageResource(R.drawable.logo)
    background = pill(p.navy, 23); clipToOutline = true
    setOnClickListener {
      AlertDialog.Builder(context).setTitle("عکس پروفایل")
        .setItems(arrayOf("انتخاب از گالری", "دریافت از سایت", "حذف عکس")) { _, i ->
          when (i) {
            0 -> startActivityForResult(android.content.Intent(android.content.Intent.ACTION_GET_CONTENT).setType("image/*"), 71)
            1 -> sitePhoto()
            else -> { photo.delete(); recreate() }
          }
        }.show().also { fontify(it) }
    }
  }

  // shrinks the picture before keeping it, so a large camera photo cannot exhaust memory
  private fun savePhoto(bytes: ByteArray): Boolean {
    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    o.inSampleSize = maxOf(1, minOf(o.outWidth, o.outHeight) / 256); o.inJustDecodeBounds = false
    val b = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) ?: return false
    photo.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
    return true
  }

  // the public WordPress profile of the signed-in user
  private fun sitePhoto() {
    Thread {
      val ok = try {
        val name = java.net.URLEncoder.encode(s.user.substringBefore('@'), "UTF-8")
        val a = org.json.JSONArray(java.net.URL("${s.base}/wp-json/wp/v2/users?slug=$name").readText())
        savePhoto(java.net.URL(a.getJSONObject(0).getJSONObject("avatar_urls").getString("96")).readBytes())
      } catch (e: Exception) { false }
      runOnUiThread { if (ok) recreate() else toast("عکس سایت در دسترس نیست؛ از گالری انتخاب کنید") }
    }.start()
  }

  @Deprecated("Deprecated in Java")
  override fun onActivityResult(code: Int, result: Int, data: android.content.Intent?) {
    super.onActivityResult(code, result, data)
    val uri = data?.data ?: return
    if (code != 71 || result != RESULT_OK) return
    val ok = try { contentResolver.openInputStream(uri)?.use { savePhoto(it.readBytes()) } == true } catch (e: Exception) { false }
    if (ok) recreate() else toast("این عکس باز نشد")
  }

  private fun orderCard(o: Order): View = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL; background = pill(p.card, 18, 1, p.line); setPadding(dp(16), dp(14), dp(16), dp(12))
    fun line(a: TextView, b: View) = LinearLayout(context).apply {
      gravity = Gravity.CENTER_VERTICAL
      a.maxLines = 1; a.ellipsize = android.text.TextUtils.TruncateAt.END; a.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
      addView(a, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })
      addView(b)
    }
    addView(line(tv(o.name.ifEmpty { "مشتری" }, 14f, p.text, true), tv(o.amount, 14f, p.text, true)))
    addView(line(tv(o.items.joinToString("، ").ifEmpty { "محصول نامشخص" }, 12f, p.sub), statusChip(o, 10f)),
      LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    addView(View(context).apply { setBackgroundColor(p.line) }, LinearLayout.LayoutParams(-1, 1).apply { topMargin = dp(12); bottomMargin = dp(8) })
    addView(LinearLayout(context).apply {
      gravity = Gravity.CENTER_VERTICAL
      addView(tv("#" + o.number.fa() + "  ·  " + timeOf(o.created) + if (s.contacted(o.id)) "  ·  پیگیری شد" else "", 11f, p.sub), LinearLayout.LayoutParams(0, -2, 1f))
      if (o.phone.isNotEmpty()) {
        val size = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(10) }
        addView(iconBtn(R.drawable.i_sms, p.text, p.field) { sendSmsDialog(o) }, size)
        addView(iconBtn(R.drawable.i_phone, p.text, p.field) { Actions.call(context, o.phone) }, LinearLayout.LayoutParams(size))
      }
    })
    setOnClickListener { showOrder(o) }
  }

  private fun group(rows: List<Order>): View = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    rows.forEach { addView(orderCard(it), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }) }
  }

  private fun scroller(box: LinearLayout): SwipeRefreshLayout {
    val sw = SwipeRefreshLayout(this).apply {
      addView(ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(box) })
      setOnRefreshListener { load(true) }; setColorSchemeColors(0xFFFFCC00.toInt())
    }
    swipe = sw; return sw
  }

  // ---------- home ----------
  private fun homeView(): View {
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(24)) }
    homeBox = box; fillHome(); return scroller(box)
  }

  private fun fillHome() {
    val box = homeBox ?: return
    box.removeAllViews()
    val cur = orders.firstOrNull()?.cur.orEmpty()
    val sums = DoubleArray(7)
    var paid = 0; var waiting = 0; var unfinished = 0
    for (o in orders) {
      val d = daysAgo(o.created); if (d < 0 || d > 6) continue
      if (o.kind == "ok") sums[d] += o.total
      if (d == 0) when (o.kind) { "ok" -> paid++; "info" -> waiting++; else -> unfinished++ }
    }
    val header = LinearLayout(this).apply {
      gravity = Gravity.CENTER_VERTICAL
      background = pill(p.bg, 0); setPadding(dp(2), dp(4), dp(2), dp(8))
      addView(avatar(), LinearLayout.LayoutParams(dp(46), dp(46)))
      addView(LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0)
        addView(tv("Video Plugins", 17f, p.text, true))
      }, LinearLayout.LayoutParams(0, -2, 1f))
      addView(iconBtn(R.drawable.i_bell, p.text, p.card) { toast("بررسی خودکار سفارش‌ها هر ${s.every.toString().fa()} دقیقه") }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(8) })
      addView(iconBtn(R.drawable.i_refresh, p.text, p.card) { load(true) }, LinearLayout.LayoutParams(dp(42), dp(42)))
    }
    box.addView(header)
    // sales card
    fun mini(n: Int, t: String, kind: String) = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = pill(0x22000000, 14); setPadding(dp(6), dp(9), dp(6), dp(9))
      addView(tv(n.toString().fa(), 18f, Color.WHITE, true).apply { gravity = Gravity.CENTER })
      addView(tv(t, 10f, Color.WHITE).apply { gravity = Gravity.CENTER })
      setOnClickListener { openOrders(kind) }
    }
    val trend: View? = if (sums[1] > 0) {
      val pct = Math.round((sums[0] - sums[1]) / sums[1] * 100).toInt()
      LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; background = pill(0x22000000, 12); setPadding(dp(8), dp(3), dp(10), dp(3))
        addView(glyph(if (pct >= 0) R.drawable.i_up else R.drawable.i_down, Color.WHITE), LinearLayout.LayoutParams(dp(16), dp(16)))
        addView(tv("${Math.abs(pct)}٪".fa() + " نسبت به دیروز", 10f, Color.WHITE, true).apply { setPadding(dp(4), 0, 0, 0) })
      }
    } else null
    box.addView(LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; background = pill(p.green, 26).apply { orientation = GradientDrawable.Orientation.TL_BR; colors = intArrayOf(0xFF07925A.toInt(), 0xFF035C37.toInt()) }; setPadding(dp(18), dp(16), dp(18), dp(16))
      addView(LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(tv("فروش امروز", 12f, Color.WHITE), LinearLayout.LayoutParams(0, -2, 1f)); if (trend != null) addView(trend)
      })
      addView(tv(moneyText(sums[0], cur), 30f, p.accent, true).apply { setPadding(0, dp(4), 0, dp(14)) })
      addView(LinearLayout(context).apply {
        addView(mini(paid, "موفق", "ok"), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        addView(mini(waiting, "در حال پرداخت", "info"), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        addView(mini(unfinished, "ناتمام", "muted"), LinearLayout.LayoutParams(0, -2, 1f))
      })
    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
    box.addView(tiles(
      tile(R.drawable.i_list, "همه", p.navy) { openOrders("all") },
      tile(R.drawable.i_x, "ناتمام", 0xFFE5484D.toInt()) { openOrders("muted") },
      tile(R.drawable.i_clock, "در پرداخت", 0xFF2F6FED.toInt()) { openOrders("info") },
      tile(R.drawable.i_search, "جستجو", p.green) { openOrders("all", true) }), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16); marginStart = -dp(4); marginEnd = -dp(4) })
    // seven-day chart
    val labels = (0..6).map { d -> weekLetter(System.currentTimeMillis() - d * 86_400_000L) }
    box.addView(LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; background = pill(p.card, 22, 1, p.line); setPadding(dp(16), dp(14), dp(16), dp(10))
      addView(LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(tv("فروش ۷ روز اخیر", 13f, p.text, true), LinearLayout.LayoutParams(0, -2, 1f))
        addView(tv(moneyText(sums.sum(), cur), 12f, p.sub))
      })
      addView(WeekChart(context, sums, labels, p.accent, if (p.dark) 0xFF3A3A40.toInt() else 0xFFE8E9EC.toInt(), p.sub), LinearLayout.LayoutParams(-1, dp(130)).apply { topMargin = dp(10) })
    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
    // latest orders
    box.addView(LinearLayout(this).apply {
      gravity = Gravity.CENTER_VERTICAL
      addView(tv("آخرین سفارش‌ها", 15f, p.text, true), LinearLayout.LayoutParams(0, -2, 1f))
      addView(tv("مشاهده همه", 12f, if (p.dark) p.accent else 0xFF8A6A00.toInt(), true).apply { setOnClickListener { openOrders("all") }; setPadding(dp(8), dp(4), 0, dp(4)) })
    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22); bottomMargin = dp(8) })
    if (orders.isEmpty()) box.addView(tv("هنوز سفارشی ثبت نشده", 13f, p.sub).apply { gravity = Gravity.CENTER; setPadding(0, dp(24), 0, dp(24)) })
    else box.addView(group(orders.take(5)))
  }

  // ---------- orders ----------
  private val filters = listOf("all" to "همه", "ok" to "موفق", "info" to "در حال پرداخت", "muted" to "ناتمام", "bad" to "ناموفق")

  private fun ordersView(): View {
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(24)) }
    listBox = box
    val edit = EditText(this).apply {
      hint = "جستجو: نام، شماره سفارش، موبایل یا محصول"; textSize = 13f; setTextColor(p.text); setHintTextColor(p.sub); typeface = font(); setSingleLine()
      background = null; setPadding(dp(8), 0, dp(8), 0); setText(query); inputType = InputType.TYPE_CLASS_TEXT
      addTextChangedListener(object : TextWatcher {
        override fun afterTextChanged(e: Editable?) { query = e?.toString().orEmpty(); renderOrders() }
        override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
        override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
      })
    }
    searchBox = edit
    chipBox = LinearLayout(this).apply { setPadding(dp(12), dp(4), dp(12), dp(10)) }
    val top = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      addView(LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(14), dp(16), dp(10))
        addView(tv("سفارش‌ها", 22f, p.text, true), LinearLayout.LayoutParams(0, -2, 1f))
        addView(iconBtn(R.drawable.i_share, p.text, p.card) { shareCsv() }, LinearLayout.LayoutParams(dp(42), dp(42)))
      })
      addView(LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; background = pill(p.card, 16, 1, p.line); setPadding(dp(14), 0, dp(10), 0)
        addView(glyph(R.drawable.i_search, p.sub), LinearLayout.LayoutParams(dp(20), dp(20)))
        addView(edit, LinearLayout.LayoutParams(0, dp(46), 1f))
        addView(glyph(R.drawable.i_close, p.sub).apply { setOnClickListener { edit.setText("") } }, LinearLayout.LayoutParams(dp(20), dp(20)))
      }, LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(16); marginEnd = dp(16) })
      addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; setPadding(0, dp(12), 0, 0); addView(chipBox) })
    }
    renderChips(); renderOrders()
    return LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(top); addView(scroller(box), LinearLayout.LayoutParams(-1, 0, 1f)) }
  }

  private fun renderChips() {
    val box = chipBox ?: return
    box.removeAllViews()
    for ((key, name) in filters) {
      val n = if (key == "all") orders.size else orders.count { it.kind == key }
      val on = filter == key
      val chip = tv("$name ${n.toString().fa()}", 12f, if (on) p.onAccent else p.text, on).apply {
        background = pill(if (on) p.accent else p.card, 18, 1, if (on) p.accent else p.line); setPadding(dp(14), dp(7), dp(14), dp(7))
        setOnClickListener { filter = key; renderChips(); renderOrders() }
      }
      box.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
    }
  }

  private fun renderOrders() {
    val box = listBox ?: return
    box.removeAllViews()
    val shown = visibleOrders()
    if (shown.isEmpty()) {
      box.addView(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, dp(70), 0, 0)
        addView(circle(72, p.card, glyph(R.drawable.i_bag, p.sub)))
        addView(tv(if (orders.isEmpty()) "هنوز سفارشی نیست" else "سفارشی پیدا نشد", 14f, p.sub).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0) })
      })
      return
    }
    var label = ""; var bucket = mutableListOf<Order>()
    fun flush() { if (bucket.isEmpty()) return
      box.addView(tv(label, 12f, p.sub, true).apply { setPadding(dp(6), dp(14), 0, dp(8)) })
      box.addView(group(bucket)); bucket = mutableListOf() }
    for (o in shown) { val d = dayLabel(o.created); if (d != label) { flush(); label = d }; bucket.add(o) }
    flush()
  }

  // ---------- settings ----------
  private fun settingsView(): View {
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(28)) }
    box.addView(tv("تنظیمات", 22f, p.text, true).apply { setPadding(dp(4), dp(6), 0, dp(12)) })
    box.addView(LinearLayout(this).apply {
      gravity = Gravity.CENTER_VERTICAL; background = pill(p.card, 22, 1, p.line); setPadding(dp(16), dp(16), dp(16), dp(16))
      addView(circle(52, p.accent, tv(s.user.take(1).uppercase().ifEmpty { "V" }, 20f, p.onAccent, true)))
      addView(LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0)
        addView(tv(s.user.ifEmpty { "مدیر سایت" }, 15f, p.text, true)); addView(tv(s.base.removePrefix("https://").removePrefix("http://"), 12f, p.sub))
      }, LinearLayout.LayoutParams(0, -2, 1f))
    })
    box.addView(section("اعلان‌ها"))
    box.addView(card(listOf(
      setRow(R.drawable.i_bell, "بررسی خودکار سفارش‌ها", "هر ${s.every.toString().fa()} دقیقه؛ اعلان سفارش جدید و تغییر وضعیت") {
        val opts = intArrayOf(2, 5, 10, 15)
        AlertDialog.Builder(this).setTitle("هر چند دقیقه بررسی شود؟").setItems(opts.map { "هر ${it.toString().fa()} دقیقه" + if (it == 5) " (پیشنهادی)" else "" }.toTypedArray()) { _, i ->
          s.every = opts[i]; Alarms.schedule(this); toast("ذخیره شد"); selectTab(2)
        }.show().also { fontify(it) }
      },
      setRow(R.drawable.i_lock, "اجازه اجرا در پس‌زمینه", "برای رسیدن به‌موقع اعلان‌ها با صفحه خاموش") { askBattery() })))
    box.addView(section("پیام خودکار برای سفارش ناتمام"))
    box.addView(card(listOf(
      switchRow(R.drawable.i_send, "ارسال خودکار پیام پیگیری", if (s.auto) "روشن · بعد از ${s.autoDelay.toString().fa()} دقیقه" else "خاموش", s.auto) { on ->
        if (!on) { s.auto = false; toast("ارسال خودکار خاموش شد"); selectTab(2) }
        else if (needSms().isNotEmpty()) { requestPermissions(needSms().toTypedArray(), 4); toast("اجازه پیامک را بدهید") }
        else enableAuto()
      },
      switchRow(R.drawable.i_sms, "پیام تشکر بعد از خرید", if (s.thanks) "روشن · برای هر سفارش تکمیل‌شده" else "خاموش", s.thanks) { on ->
        if (!on) { s.thanks = false; toast("پیام تشکر خاموش شد"); selectTab(2) }
        else if (needSms().isNotEmpty()) { requestPermissions(needSms().toTypedArray(), 5); toast("اجازه پیامک را بدهید") }
        else enableThanks()
      },
      setRow(R.drawable.i_clock, "زمان انتظار", "${s.autoDelay.toString().fa()} دقیقه بعد از ثبت سفارش") {
        val opts = intArrayOf(5, 10, 15, 20, 30)
        AlertDialog.Builder(this).setTitle("چند دقیقه صبر کند؟").setItems(opts.map { "${it.toString().fa()} دقیقه" + if (it == 10) " (پیشنهادی)" else "" }.toTypedArray()) { _, i -> s.autoDelay = opts[i]; toast("ذخیره شد"); selectTab(2) }.show().also { fontify(it) }
      },
      setRow(R.drawable.i_list, "گزارش پیام‌های خودکار", "${s.autoLog().size.toString().fa()} پیام ارسال شده") {
        val log = s.autoLog()
        AlertDialog.Builder(this).setTitle("پیام‌های خودکار").setMessage(if (log.isEmpty()) "هنوز پیامی ارسال نشده است" else log.joinToString("\n\n")).setPositiveButton("باشه", null).show().also { fontify(it) }
      })))
    box.addView(tv("اگر سفارش تکمیل شود، یا همان مشتری بعدش سفارش دیگری را تکمیل کند، پیام ارسال نمی‌شود. به هر شماره حداکثر هر ۶ ساعت یک پیام می‌رود و فقط سفارش‌های بعد از روشن شدن این گزینه پیام می‌گیرند.", 11f, p.sub).apply { setPadding(dp(6), dp(8), dp(6), 0) })
    box.addView(section("پیام‌ها"))
    box.addView(card(listOf(
      setRow(R.drawable.i_edit, "قالب‌های پیام", "${Templates.load(this).size.toString().fa()} قالب آماده؛ متغیرها: نام، سفارش، محصول") { showTemplates() },
      setRow(R.drawable.i_sms, "سیم‌کارت ارسال پیامک", "سیم‌کارت ${(s.sim + 1).toString().fa()}") {
        AlertDialog.Builder(this).setTitle("پیامک از کدام سیم‌کارت؟").setItems(arrayOf("سیم‌کارت ۱", "سیم‌کارت ۲")) { _, i -> s.sim = i; toast("ذخیره شد"); selectTab(2) }.show().also { fontify(it) }
      })))
    box.addView(section("ظاهر و عیب‌یابی"))
    box.addView(card(listOf(
      setRow(R.drawable.i_moon, "حالت نمایش", listOf("خودکار با ساعت گوشی", "روز", "شب", "مثل تنظیم گوشی")[s.theme]) {
        AlertDialog.Builder(this).setTitle("حالت نمایش").setItems(arrayOf("خودکار با ساعت گوشی", "روز", "شب", "مثل تنظیم گوشی")) { _, i -> s.theme = i; recreate() }.show().also { fontify(it) }
      },
      setRow(R.drawable.i_info, "گزارش اتصال به سایت", "برای عیب‌یابی") { showReport() })))
    box.addView(section("درباره"))
    box.addView(card(listOf(
      setRow(R.drawable.i_globe, "وب‌سایت سازنده", "myhadipour.ir") { Actions.web(this, "https://www.myhadipour.ir") },
      setRow(R.drawable.i_heart, "حمایت از سازنده", "donito.me/hadipour") { Actions.web(this, "https://donito.me/hadipour") },
      setRow(R.drawable.i_info, "VP Order", "نسخه ۱.۰ · ساخته حسین هادی‌پور", false, null))))
    box.addView(card(listOf(setRow(R.drawable.i_logout, "خروج از حساب", "", true) {
      AlertDialog.Builder(this).setTitle("خروج از حساب").setMessage("برای دیدن سفارش‌ها باید دوباره وارد شوید.")
        .setPositiveButton("خروج") { _, _ -> Site.logout(this); shell = false; orders = emptyList(); showLogin() }.setNegativeButton("انصراف", null).show().also { fontify(it) }
    })), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
    return ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(box) }
  }

  private fun enableThanks() { s.thanks = true; Alarms.schedule(this); toast("پیام تشکر روشن شد"); selectTab(2) }

  private fun enableAuto() { s.auto = true; s.autoSince = System.currentTimeMillis(); Alarms.schedule(this); toast("ارسال خودکار روشن شد"); selectTab(2) }

  private fun switchRow(res: Int, title: String, sub: String, on: Boolean, f: (Boolean) -> Unit): View = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12))
    addView(circle(38, p.field, glyph(res, p.text)))
    addView(LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0)
      addView(tv(title, 14f, p.text, true)); addView(tv(sub, 11f, p.sub).apply { setPadding(0, dp(2), 0, 0) })
    }, LinearLayout.LayoutParams(0, -2, 1f))
    addView(Switch(context).apply { isChecked = on; setOnCheckedChangeListener { _, v -> f(v) } })
  }

  private fun section(t: String) = tv(t, 12f, p.sub, true).apply { setPadding(dp(6), dp(18), 0, dp(8)) }

  private fun card(rows: List<View>): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL; background = pill(p.card, 20, 1, p.line)
    rows.forEachIndexed { i, r ->
      if (i > 0) addView(View(context).apply { setBackgroundColor(p.line) }, LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(62); marginEnd = dp(14) })
      addView(r)
    }
  }

  private fun setRow(res: Int, title: String, sub: String = "", danger: Boolean = false, f: (() -> Unit)? = null): View = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12))
    val fg = if (danger) p.red else p.text
    addView(circle(38, if (danger) p.chip("bad").second else p.field, glyph(res, fg)))
    addView(LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0)
      addView(tv(title, 14f, fg, true))
      if (sub.isNotEmpty()) addView(tv(sub, 11f, p.sub).apply { setPadding(0, dp(2), 0, 0) })
    }, LinearLayout.LayoutParams(0, -2, 1f))
    if (f != null) { addView(glyph(R.drawable.i_chevron, p.sub), LinearLayout.LayoutParams(dp(18), dp(18))); setOnClickListener { f() } }
  }

  private fun showReport() {
    val box = EditText(this).apply { setText(Site.report.ifEmpty { "هنوز گزارشی ثبت نشده" }); textSize = 11f; setTextColor(p.text); typeface = font(); setTextIsSelectable(true); background = pill(p.field, 14, 1, p.line); setPadding(dp(12), dp(10), dp(12), dp(10)) }
    AlertDialog.Builder(this).setTitle("گزارش اتصال").setView(FrameLayout(this).apply { setPadding(dp(16), dp(8), dp(16), 0); addView(ScrollView(context).apply { addView(box) }) })
      .setPositiveButton("کپی") { _, _ -> copy(Site.report) }.setNegativeButton("بستن", null).show().also { fontify(it) }
  }

  // ---------- order sheet ----------
  private fun sheet(content: View): Dialog {
    val d = Dialog(this, android.R.style.Theme_Material_Dialog_NoActionBar)
    val box = FrameLayout(this).apply {
      layoutDirection = View.LAYOUT_DIRECTION_RTL
      background = GradientDrawable().apply { setColor(p.bg); cornerRadii = floatArrayOf(dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), 0f, 0f, 0f, 0f) }
      addView(ScrollView(context).apply { addView(content) })
    }
    d.setContentView(box)
    d.window?.apply {
      setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); setGravity(Gravity.BOTTOM)
      setWindowAnimations(android.R.style.Animation_InputMethod)
    }
    d.show()
    d.window?.setLayout(-1, -2)
    return d
  }

  private fun line(k: String, v: String): View = LinearLayout(this).apply {
    setPadding(0, dp(6), 0, dp(6))
    addView(tv(k, 12f, p.sub), LinearLayout.LayoutParams(dp(92), -2))
    addView(tv(v, 13f, p.text).apply { setTextIsSelectable(true) }, LinearLayout.LayoutParams(0, -2, 1f))
  }

  private fun showOrder(first: Order) {
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(24)) }
    val d = sheet(col)
    fun build(o: Order) {
      col.removeAllViews()
      col.addView(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(tv("سفارش #" + o.number.fa(), 17f, p.text, true), LinearLayout.LayoutParams(0, -2, 1f)); addView(statusChip(o))
      })
      col.addView(View(this).apply { setBackgroundColor(p.line) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(12); bottomMargin = dp(6) })
      col.addView(line("مشتری", o.name.ifEmpty { "—" }))
      col.addView(line("ایمیل", o.email.ifEmpty { "—" }))
      val same = orders.count { it.email.isNotEmpty() && it.email == o.email }
      if (same > 1) col.addView(line("سابقه", "${same.toString().fa()} سفارش از این مشتری"))
      col.addView(line("موبایل", if (o.phone.isEmpty()) "ثبت نشده" else o.phone.fa()))
      col.addView(line("مبلغ", o.amount))
      col.addView(line("زمان", o.date.fa()))
      if (o.gateway.isNotEmpty()) col.addView(line("درگاه", o.gateway))
      if (o.transaction.isNotEmpty()) col.addView(line("شناسه پرداخت", o.transaction.fa()))
      o.items.forEach { col.addView(line("محصول", it)) }
      if (o.notes.isNotEmpty()) {
        col.addView(tv("یادداشت‌ها", 12f, p.sub).apply { setPadding(0, dp(10), 0, dp(2)) })
        o.notes.forEach { col.addView(tv("• $it", 12f, p.text).apply { setPadding(0, dp(2), 0, dp(2)) }) }
      }
      if (!o.done) col.addView(btn("تایید سفارش و ارسال لینک دانلود", p.accent, p.onAccent) { approve(o, d) }, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(16) })
      val gap = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); marginStart = -dp(4); marginEnd = -dp(4) }
      if (o.phone.isNotEmpty()) col.addView(tiles(
        tile(R.drawable.i_phone, "تماس", p.green) { Actions.call(this, o.phone) },
        tile(R.drawable.i_sms, "پیامک", p.accent) { sendSmsDialog(o) },
        tile(R.drawable.i_send, "واتساپ", 0xFF25A55F.toInt()) { whatsapp(o) },
        tile(R.drawable.i_copy, "کپی شماره", p.navy) { copy(o.phone) }), gap)
      col.addView(tiles(
        tile(R.drawable.i_mail, "ایمیل", 0xFF2F6FED.toInt()) { if (o.email.isNotEmpty()) mailTo(o) else toast("ایمیل ثبت نشده") },
        tile(R.drawable.i_refresh, "ارسال رسید", 0xFF7C5CDB.toInt()) { resend(o) },
        tile(R.drawable.i_globe, "در سایت", p.navy) { Actions.web(this, o.adminUrl) }), LinearLayout.LayoutParams(gap))
    }
    build(first)
    io.execute { try { val full = Site.detail(this, first); ui.post { if (d.isShowing) { build(full); refreshViews() } } } catch (e: Exception) { } }
  }

  private fun copy(t: String) {
    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("VP", t)); toast("کپی شد")
  }

  private fun approve(o: Order, d: Dialog) {
    AlertDialog.Builder(this).setTitle("تایید سفارش #" + o.number.fa()).setMessage("سفارش کامل می‌شود و لینک دانلود برای مشتری ایمیل می‌شود.")
      .setPositiveButton("تایید") { _, _ ->
        toast("در حال تایید…")
        io.execute {
          try { Site.approve(this, o); ui.post { toast("سفارش تایید شد"); d.dismiss(); load(true) } }
          catch (e: Api.Fail) { ui.post { toast(e.message ?: "خطا") } }
        }
      }.setNegativeButton("انصراف", null).show().also { fontify(it) }
  }

  private fun resend(o: Order) {
    io.execute {
      try { Site.resend(this, o); ui.post { toast("رسید دوباره ارسال شد") } }
      catch (e: Api.Fail) { ui.post { toast(e.message ?: "خطا") } }
    }
  }

  private fun fontify(d: AlertDialog) {
    d.window?.setBackgroundDrawable(android.graphics.drawable.InsetDrawable(pill(p.card, 24), dp(16)))
    fun walk(v: View) { if (v is TextView) { v.typeface = font(); v.setTextColor(p.text) }; if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }
    walk(d.window!!.decorView)
    d.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(0xFFB48A00.toInt())
  }

  // ---------- SMS ----------
  private fun inputBox(init: String, lines: Int = 1) = EditText(this).apply {
    setText(init); textSize = 14f; setTextColor(p.text); setHintTextColor(p.sub); typeface = font(); minLines = lines
    gravity = Gravity.TOP or Gravity.START; background = pill(p.field, 14, 1, p.line); setPadding(dp(14), dp(12), dp(14), dp(12))
  }

  // pick a ready-made message (filled with this order's details), edit it, then send by SMS or WhatsApp
  private fun sendSmsDialog(o: Order) {
    val tpls = Templates.load(this)
    var pick = 0
    val edit = inputBox(Templates.forOrder(this, o), 5)
    val chips = LinearLayout(this)
    fun paint() { for (i in 0 until chips.childCount) { val c = chips.getChildAt(i) as TextView; val on = i == pick; c.setTextColor(if (on) p.onAccent else p.text); c.background = pill(if (on) p.accent else p.field, 16) } }
    tpls.forEachIndexed { i, t ->
      chips.addView(tv(t.title, 12f, p.text).apply { setPadding(dp(12), dp(6), dp(12), dp(6)); setOnClickListener { pick = i; edit.setText(Templates.fill(t.text, o)); paint() } }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
    }
    val body = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0)
      addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
      addView(edit)
      addView(tv("ارسال از سیم‌کارت ${(s.sim + 1).toString().fa()} · تغییر در تنظیمات", 11f, p.sub).apply { setPadding(0, dp(8), 0, 0) })
    }
    AlertDialog.Builder(this).setTitle("پیام برای " + o.name.ifEmpty { o.phone.fa() }).setView(body)
      .setPositiveButton("ارسال پیامک") { _, _ -> sendSms(o, edit.text.toString()) }
      .setNeutralButton("واتساپ") { _, _ -> Actions.whatsapp(this, o.phone, edit.text.toString()); s.markContacted(o.id); refreshViews() }
      .setNegativeButton("انصراف", null).show().also { fontify(it); paint() }
  }

  private fun whatsapp(o: Order) {
    Actions.whatsapp(this, o.phone, Templates.forOrder(this, o)); s.markContacted(o.id); refreshViews()
  }

  private fun mailTo(o: Order) {
    val tpl = Templates.load(this)
    Actions.email(this, o.email, "Video-Plugins.ir · سفارش ${o.number}", Templates.forOrder(this, o))
  }

  private fun needSms() = listOf(Manifest.permission.SEND_SMS, Manifest.permission.READ_PHONE_STATE).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

  private fun sendSms(o: Order, text: String) {
    val need = needSms()
    if (need.isNotEmpty()) { pendingSms = Triple(o.phone, text, o.id); requestPermissions(need.toTypedArray(), 2); return }
    try { Actions.sendSms(this, o.phone, text, s.sim); s.markContacted(o.id); toast("پیام ارسال شد"); refreshViews() }
    catch (e: Exception) { toast("ارسال مستقیم ممکن نشد؛ برنامه پیام باز می‌شود"); Actions.smsApp(this, o.phone, text) }
  }

  override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
    super.onRequestPermissionsResult(code, perms, res)
    if (code == 5) {
      if (checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) enableThanks() else { toast("بدون اجازه پیامک، ارسال خودکار ممکن نیست"); selectTab(2) }
      return
    }
    if (code == 4) {
      if (checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) enableAuto() else { toast("بدون اجازه پیامک، ارسال خودکار ممکن نیست"); selectTab(2) }
      return
    }
    if (code != 2) return
    val job = pendingSms ?: return; pendingSms = null
    val o = orders.firstOrNull { it.id == job.third }
    if (checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED && o != null) sendSms(o, job.second)
    else Actions.smsApp(this, job.first, job.second)
  }

  private fun visibleOrders(): List<Order> {
    val q = en(query.trim())
    return orders.filter { o ->
      (filter == "all" || o.kind == filter) &&
        (q.isEmpty() || en(o.name + " " + o.number + " " + o.phone + " " + o.email + " " + o.items.joinToString(" ")).contains(q))
    }
  }

  // the list on screen as a CSV text, shared to any app (Telegram, email, notes)
  private fun shareCsv() {
    val rows = visibleOrders()
    if (rows.isEmpty()) { toast("سفارشی برای خروجی نیست"); return }
    fun q(v: String) = "\"" + v.replace("\"", "\"\"") + "\""
    val csv = StringBuilder("order,status,name,email,phone,amount,date,products\n")
    rows.forEach { csv.append(listOf(it.number, it.label, it.name, it.email, it.phone, it.amount, dayLabel(it.created) + " " + timeOf(it.created), it.items.joinToString(" | ")).joinToString(",") { v -> q(v) }).append("\n") }
    startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
      .putExtra(android.content.Intent.EXTRA_SUBJECT, "VP Order").putExtra(android.content.Intent.EXTRA_TEXT, csv.toString()), "اشتراک‌گذاری سفارش‌ها"))
  }

  // ---------- message templates ----------
  private fun showTemplates() {
    val list = Templates.load(this).toMutableList()
    AlertDialog.Builder(this).setTitle("قالب‌های پیام").setItems((list.map { it.title } + "+ قالب جدید").toTypedArray()) { _, i -> editTemplate(list, if (i == list.size) -1 else i) }
      .setNegativeButton("بستن", null).show().also { fontify(it) }
  }

  private fun editTemplate(list: MutableList<Templates.Tpl>, idx: Int) {
    val title = inputBox(if (idx >= 0) list[idx].title else "").apply { hint = "عنوان قالب" }
    val text = inputBox(if (idx >= 0) list[idx].text else "", 6).apply { hint = "متن پیام" }
    val body = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0)
      addView(title, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }); addView(text)
      addView(tv("متغیرها: {name} نام مشتری · {order} شماره سفارش · {product} محصول · {amount} مبلغ", 11f, p.sub).apply { setPadding(0, dp(8), 0, 0) })
    }
    val b = AlertDialog.Builder(this).setTitle(if (idx >= 0) "ویرایش قالب" else "قالب جدید").setView(body)
      .setPositiveButton("ذخیره") { _, _ ->
        val t = Templates.Tpl(title.text.toString().ifBlank { "قالب" }, text.text.toString())
        if (idx >= 0) list[idx] = t else list.add(t); Templates.save(this, list); selectTab(2)
      }.setNegativeButton("انصراف", null)
    if (idx >= 0 && list.size > 1) b.setNeutralButton("حذف") { _, _ -> list.removeAt(idx); Templates.save(this, list); selectTab(2) }
    b.show().also { fontify(it) }
  }

  private fun askBattery() {
    try {
      if (!(getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(packageName))
        startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName")))
      else toast("اجازه قبلا داده شده")
    } catch (e: Exception) { toast("از تنظیمات گوشی، VP Order را از محدودیت باتری معاف کنید") }
  }
}
