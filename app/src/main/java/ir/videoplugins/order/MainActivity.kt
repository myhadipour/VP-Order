package ir.videoplugins.order
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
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
  private var listBox: LinearLayout? = null
  private var chipBox: LinearLayout? = null
  private var swipe: SwipeRefreshLayout? = null
  private var stamp: TextView? = null
  private var pendingSms: Pair<String, String>? = null
  private val tick = object : Runnable {
    override fun run() { if (listBox != null) load(false); ui.postDelayed(this, 10_000) }
  }

  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    s = Store(this)
    p = Palette(resources.configuration.uiMode and 48 == 32)
    window.statusBarColor = p.bg; window.navigationBarColor = p.bg
    if (!p.dark) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
    Notifier.channels(this)
    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
      requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    if (s.token == null) showLogin() else {
      showMain()
      if (s.watch && !WatchService.running) try { WatchService.set(this, true) } catch (e: Exception) { }
    }
    if (b == null) showSplash()
  }

  override fun onResume() { super.onResume(); ui.removeCallbacks(tick); ui.postDelayed(tick, 10_000); if (listBox != null) load(false) }
  override fun onPause() { super.onPause(); ui.removeCallbacks(tick) }

  private fun root(content: View): View = FrameLayout(this).apply {
    setBackgroundColor(p.bg); fitsSystemWindows = true; layoutDirection = View.LAYOUT_DIRECTION_RTL
    addView(content, FrameLayout.LayoutParams(-1, -1))
  }

  private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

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
    val loginPage = input("صفحه ورود سایت (اختیاری)", false, s.loginUrl)
    val err = tv("", 12f, p.red).apply { gravity = Gravity.CENTER }
    lateinit var go: Button
    go = btn("ورود", p.accent, p.onAccent) {
      val u = user.text.toString().trim(); val pw = pass.text.toString(); val b = site.text.toString().trim().trimEnd('/')
      if (u.isEmpty() || pw.isEmpty()) { err.text = "نام کاربری و رمز عبور را وارد کنید"; return@btn }
      go.isEnabled = false; go.text = "در حال ورود…"; err.text = ""
      io.execute {
        try {
          Site.login(this, b, u, pw, loginPage.text.toString().trim())
          ui.post {
            PollWorker.schedule(this); s.watch = true
            try { WatchService.set(this, true) } catch (e: Exception) { }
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
      addView(tv("با همان نام کاربری و رمز مدیریت سایت وارد شوید", 13f, p.sub).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(28)) })
      for (v in listOf(user, pass, site, loginPage)) addView(v, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(12) })
      addView(err, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
      addView(go, LinearLayout.LayoutParams(-1, dp(52)))
      addView(tv("فقط یک بار وارد می‌شوید و دیگر لازم نیست دوباره وارد شوید.", 11f, p.sub).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) })
    }
    setContentView(root(ScrollView(this).apply { addView(col) }))
  }

  // ---------- main list ----------
  private fun showMain() {
    val header = LinearLayout(this).apply {
      gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(6))
      addView(ImageView(context).apply { setImageResource(R.drawable.logo) }, LinearLayout.LayoutParams(dp(34), dp(34)))
      addView(tv("VP Order", 18f, p.text, true).apply { setPadding(dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
      addView(iconBtn(R.drawable.i_refresh, p.text, p.card) { load(true) }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) })
      addView(iconBtn(R.drawable.i_gear, p.text, p.card) { showSettings() }, LinearLayout.LayoutParams(dp(40), dp(40)))
    }
    chipBox = LinearLayout(this).apply { setPadding(dp(12), dp(4), dp(12), dp(8)) }
    listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(20)) }
    swipe = SwipeRefreshLayout(this).apply {
      addView(ScrollView(context).apply { addView(listBox) }); setOnRefreshListener { load(true) }; setColorSchemeColors(0xFFFFCC00.toInt())
    }
    stamp = tv("", 11f, p.sub).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(6)) }
    val col = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      addView(header); addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(chipBox) })
      addView(swipe, LinearLayout.LayoutParams(-1, 0, 1f)); addView(stamp)
    }
    setContentView(root(col))
    if (orders.isEmpty()) orders = s.loadOrders()
    renderChips(); render()
    load(true)
  }

  private fun load(manual: Boolean) {
    val sw = swipe ?: return
    if (manual) sw.isRefreshing = true
    io.execute {
      try {
        val l = Checker.run(this, notify = false)
        ui.post {
          if (l != null) { orders = l; enrich(l) }
          sw.isRefreshing = false
          stamp?.text = ("آخرین به‌روزرسانی: " + fmtDate(System.currentTimeMillis())).let { it }
          renderChips(); render()
        }
      } catch (e: Api.Fail) {
        ui.post {
          sw.isRefreshing = false
          if (e.code == 401) { s.logout(); showLogin() } else if (manual || orders.isEmpty()) toast(e.message ?: "خطا")
        }
      }
    }
  }

  private val enriching = java.util.concurrent.atomic.AtomicBoolean(false)

  // phone numbers are on each order's own page: fetch the newest ones that are still unknown, a few at a time
  private fun enrich(l: List<Order>) {
    val todo = l.filter { it.phone.isEmpty() && it.items.isEmpty() }.take(14)
    if (todo.isEmpty() || !enriching.compareAndSet(false, true)) return
    io.execute {
      try { for (o in todo) { try { Site.detail(this, o) } catch (e: Api.Fail) { if (e.code == 401) break } ; ui.post { render() } } }
      finally { enriching.set(false) }
    }
  }

  private val filters = listOf("all" to "همه", "ok" to "موفق", "info" to "در حال پرداخت", "muted" to "ناتمام", "bad" to "ناموفق")

  private fun renderChips() {
    val box = chipBox ?: return
    box.removeAllViews()
    for ((key, name) in filters) {
      val n = if (key == "all") orders.size else orders.count { it.kind == key }
      val on = filter == key
      val chip = tv("$name ${n.toString().fa()}", 12f, if (on) p.onAccent else p.text, on).apply {
        background = pill(if (on) p.accent else p.card, 18, 1, if (on) p.accent else p.line); setPadding(dp(14), dp(7), dp(14), dp(7))
        setOnClickListener { filter = key; renderChips(); render() }
      }
      box.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
    }
  }

  private fun render() {
    val box = listBox ?: return
    box.removeAllViews()
    val shown = orders.filter { filter == "all" || it.kind == filter }
    if (shown.isEmpty()) box.addView(tv("سفارشی پیدا نشد", 14f, p.sub).apply { gravity = Gravity.CENTER; setPadding(0, dp(60), 0, 0) })
    shown.forEach { box.addView(card(it), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }) }
  }

  private fun statusChip(o: Order): TextView {
    val (fg, bg) = p.chip(o.kind)
    return tv(o.label, 11f, fg, true).apply { background = pill(bg, 12); setPadding(dp(10), dp(3), dp(10), dp(3)) }
  }

  private fun card(o: Order): View {
    val first = o.items.firstOrNull() ?: ""
    val more = if (o.items.size > 1) " و ${(o.items.size - 1).toString().fa()} مورد دیگر" else ""
    val row1 = LinearLayout(this).apply {
      gravity = Gravity.CENTER_VERTICAL
      addView(tv("#" + o.number.fa(), 15f, p.text, true), LinearLayout.LayoutParams(0, -2, 1f))
      addView(statusChip(o))
    }
    val row3 = LinearLayout(this).apply {
      gravity = Gravity.CENTER_VERTICAL
      addView(tv(o.amount.fa(), 13f, p.text, true), LinearLayout.LayoutParams(0, -2, 1f))
      addView(tv(o.date.fa(), 12f, p.sub))
    }
    val row4 = LinearLayout(this).apply {
      gravity = Gravity.CENTER_VERTICAL
      addView(tv(if (o.phone.isNotEmpty()) o.phone.fa() else "بدون شماره", 13f, if (o.phone.isNotEmpty()) p.text else p.sub), LinearLayout.LayoutParams(0, -2, 1f))
      if (o.phone.isNotEmpty()) {
        addView(iconBtn(R.drawable.i_sms, p.onAccent, p.accent, 36) { sendSmsDialog(o) }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(8) })
        addView(iconBtn(R.drawable.i_phone, p.onAccent, p.accent, 36) { Actions.call(this@MainActivity, o.phone) }, LinearLayout.LayoutParams(dp(36), dp(36)))
      }
    }
    return LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; background = pill(p.card, 18, 1, p.line); setPadding(dp(16), dp(14), dp(16), dp(14)); elevation = 0f
      addView(row1)
      addView(tv(o.name.ifEmpty { o.email }, 14f, p.text).apply { setPadding(0, dp(6), 0, 0) })
      addView(tv(first + more, 12f, p.sub, false).apply { maxLines = 1; setPadding(0, dp(2), 0, dp(8)) })
      addView(row3)
      addView(View(context).apply { setBackgroundColor(p.line) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(10) })
      addView(row4)
      setOnClickListener { showOrder(o) }
    }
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
      col.addView(line("موبایل", if (o.phone.isEmpty()) "ثبت نشده" else o.phone.fa()))
      col.addView(line("مبلغ", o.amount.fa()))
      col.addView(line("زمان", o.date.fa()))
      o.items.forEach { col.addView(line("محصول", it)) }
      fun row(vararg b: View) = LinearLayout(this).apply {
        b.forEach { addView(it, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginStart = dp(4); marginEnd = dp(4) }) }
      }
      val gap = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
      if (!o.done) col.addView(btn("تایید سفارش و ارسال لینک دانلود", p.accent, p.onAccent, R.drawable.i_check) { approve(o, d) }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(16) })
      col.addView(row(btn("ارسال مجدد رسید", p.card, p.text, R.drawable.i_mail, 1, p.line) { resend(o) },
        btn("باز کردن در سایت", p.card, p.text, R.drawable.i_globe, 1, p.line) { Actions.web(this, o.adminUrl) }), gap)
      if (o.phone.isNotEmpty()) col.addView(row(btn("تماس", p.card, p.text, R.drawable.i_phone, 1, p.line) { Actions.call(this, o.phone) },
        btn("پیام", p.card, p.text, R.drawable.i_sms, 1, p.line) { sendSmsDialog(o) },
        btn("کپی", p.card, p.text, R.drawable.i_copy, 1, p.line) { copy(o.phone) }), gap)
    }
    build(first)
    io.execute { try { val full = Site.detail(this, first); ui.post { if (d.isShowing) { build(full); render() } } } catch (e: Exception) { } }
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
  private fun sendSmsDialog(o: Order) {
    val edit = EditText(this).apply {
      setText(s.sms); textSize = 14f; setTextColor(p.text); typeface = font(); minLines = 5; gravity = Gravity.TOP or Gravity.START
      background = pill(p.field, 14, 1, p.line); setPadding(dp(14), dp(12), dp(14), dp(12))
    }
    val frame = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(edit) }
    AlertDialog.Builder(this).setTitle("پیام برای " + o.phone.fa()).setView(frame)
      .setPositiveButton("ارسال از سیم‌کارت اول") { _, _ -> s.sms = edit.text.toString(); sendSms(o.phone, edit.text.toString()) }
      .setNegativeButton("انصراف", null).show().also { fontify(it) }
  }

  private fun sendSms(phone: String, text: String) {
    val need = listOf(Manifest.permission.SEND_SMS, Manifest.permission.READ_PHONE_STATE).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    if (need.isNotEmpty()) { pendingSms = phone to text; requestPermissions(need.toTypedArray(), 2); return }
    try { Actions.sendSms(this, phone, text); toast("پیام ارسال شد") }
    catch (e: Exception) { toast("ارسال مستقیم ممکن نشد؛ برنامه پیام باز می‌شود"); Actions.smsApp(this, phone, text) }
  }

  override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
    super.onRequestPermissionsResult(code, perms, res)
    if (code != 2) return
    val job = pendingSms ?: return; pendingSms = null
    if (checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) sendSms(job.first, job.second)
    else Actions.smsApp(this, job.first, job.second)
  }

  // ---------- settings ----------
  private fun showSettings() {
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(24)) }
    val d = sheet(col)
    col.addView(tv("تنظیمات", 17f, p.text, true).apply { setPadding(0, 0, 0, dp(10)) })
    col.addView(Switch(this).apply {
      text = "اعلان فوری سفارش‌ها"; typeface = font(); setTextColor(p.text); isChecked = s.watch; setPadding(0, dp(8), 0, dp(2))
      setOnCheckedChangeListener { _, on ->
        s.watch = on
        try { WatchService.set(this@MainActivity, on) } catch (e: Exception) { toast("روشن نشد") }
        if (on) askBattery()
      }
    })
    col.addView(tv("سایت هر چند ثانیه بررسی می‌شود و برای سفارش جدید یا تغییر وضعیت فوری اعلان می‌آید، حتی با صفحه خاموش. برای سرعت بیشتر بهتر است روشن بماند.", 11f, p.sub).apply { setPadding(0, 0, 0, dp(12)) })
    col.addView(btn("سرعت بررسی: هر ${s.every.toString().fa()} ثانیه", p.card, p.text, R.drawable.i_refresh, 1, p.line) {
      d.dismiss()
      val opts = intArrayOf(10, 15, 30, 60)
      AlertDialog.Builder(this).setTitle("سرعت بررسی سایت")
        .setItems(opts.map { "هر ${it.toString().fa()} ثانیه" + if (it == 15) " (پیشنهادی)" else "" }.toTypedArray()) { _, i ->
          s.every = opts[i]; toast("ذخیره شد")
        }.show().also { fontify(it) }
    }, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(8) })
    col.addView(btn("اجازه اجرا در پس‌زمینه", p.card, p.text, R.drawable.i_bell, 1, p.line) { askBattery() }, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(8) })
    col.addView(btn("ویرایش متن پیام پیش‌فرض", p.card, p.text, R.drawable.i_sms, 1, p.line) { d.dismiss(); editSms() }, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(8) })
    col.addView(btn("گزارش اتصال به سایت", p.card, p.text, R.drawable.i_globe, 1, p.line) {
      d.dismiss()
      val box = EditText(this).apply { setText(Site.report.ifEmpty { "هنوز گزارشی ثبت نشده" }); textSize = 11f; setTextColor(p.text); typeface = font(); setTextIsSelectable(true); isFocusable = true; background = pill(p.field, 14, 1, p.line); setPadding(dp(12), dp(10), dp(12), dp(10)) }
      AlertDialog.Builder(this).setTitle("گزارش اتصال").setView(FrameLayout(this).apply { setPadding(dp(16), dp(8), dp(16), 0); addView(ScrollView(context).apply { addView(box) }) })
        .setPositiveButton("کپی") { _, _ -> copy(Site.report) }.setNegativeButton("بستن", null).show().also { fontify(it) }
    }, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(8) })
    col.addView(btn("خروج از حساب", p.card, p.red, R.drawable.i_lock, 1, p.line) {
      WatchService.set(this, false); Site.logout(this)
      d.dismiss(); showLogin()
    }, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(14) })
    col.addView(tv("VP Order نسخه ۱.۰ · ${s.base.removePrefix("https://")}".fa(), 11f, p.sub).apply { gravity = Gravity.CENTER })
  }

  private fun editSms() {
    val edit = EditText(this).apply {
      setText(s.sms); textSize = 14f; setTextColor(p.text); typeface = font(); minLines = 5; gravity = Gravity.TOP or Gravity.START
      background = pill(p.field, 14, 1, p.line); setPadding(dp(14), dp(12), dp(14), dp(12))
    }
    AlertDialog.Builder(this).setTitle("متن پیام پیش‌فرض").setView(FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(edit) })
      .setPositiveButton("ذخیره") { _, _ -> s.sms = edit.text.toString() }
      .setNeutralButton("بازگشت به متن اول") { _, _ -> s.sms = Store.DEFAULT_SMS }
      .setNegativeButton("انصراف", null).show().also { fontify(it) }
  }

  private fun askBattery() {
    try {
      if (Build.VERSION.SDK_INT >= 23 && !(getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName))
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
      else toast("اجازه قبلا داده شده")
    } catch (e: Exception) { toast("از تنظیمات گوشی، VP Order را از صرفه‌جویی باتری معاف کنید") }
  }
}
