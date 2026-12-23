package ir.videoplugins.order
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

// one order as the VP Order API of the site describes it
class Order(
  val id: Int, val number: String, val label: String, val kind: String, val name: String,
  var email: String, val amount: String, val date: String, var phone: String, var items: List<String>, val adminUrl: String,
  val total: Double = 0.0, val created: Long = 0, val cur: String = "", var gateway: String = "", var transaction: String = "", var notes: List<String> = emptyList(),
  val statusKey: String = ""
) {
  // an order the customer started but did not finish paying for
  val unfinished get() = statusKey in setOf("pending", "processing", "abandoned", "failed", "preapproval")
  fun sameCustomer(o: Order) = (FollowRule.phoneKey(phone).isNotEmpty() && FollowRule.phoneKey(phone) == FollowRule.phoneKey(o.phone)) ||
    (email.isNotBlank() && email.trim().equals(o.email.trim(), true))

  fun status() = label
  val done get() = kind == "ok"   // ok = paid, info = in progress, muted = never finished, bad = failed or refunded

  companion object {
    fun kindOf(status: String) = when (status) {
      "complete", "publish" -> "ok"
      "pending", "processing", "preapproval" -> "info"
      "abandoned" -> "muted"
      else -> "bad"
    }

    fun curLabel(c: String) = when (c.uppercase()) { "IRR" -> "ریال"; "IRT" -> "تومان"; "USD" -> "$"; else -> c }

    // everything is shown in Toman; the site may count in Rial
    fun money(v: Double, c: String): String {
      val u = c.uppercase()
      val n = String.format(Locale.US, "%,.0f", if (u == "IRR" || u == "RIAL") v / 10 else v)
      return (n + " " + if (u in setOf("IRR", "RIAL", "IRT", "TOMAN", "")) "تومان" else curLabel(c)).fa()
    }

    fun fromJson(j: JSONObject): Order {
      val c = j.optJSONObject("customer") ?: JSONObject()
      val its = j.optJSONArray("items")
      val items = if (its == null) emptyList() else (0 until its.length()).map { val o = its.getJSONObject(it); o.optString("name") + if (o.optInt("qty", 1) > 1) " × " + o.optInt("qty") else "" }
      val nts = j.optJSONArray("notes")
      val notes = if (nts == null) emptyList() else (0 until nts.length()).map { nts.getJSONObject(it).optString("text") }
      val total = j.optDouble("total", 0.0); val cur = j.optString("currency"); val created = j.optLong("created") * 1000
      return Order(j.getInt("id"), j.optString("number", j.getInt("id").toString()), j.optString("status_label", j.optString("status")), kindOf(j.optString("status")),
        c.optString("name"), c.optString("email"), money(total, cur), fmtDate(created), c.optString("phone"),
        items, j.optString("admin_url"), total, created, cur, j.optString("gateway"), j.optString("transaction_id"), notes, j.optString("status"))
    }
  }
}

object Api {
  class Fail(val code: Int, msg: String) : Exception(msg)

  private class Raw(val code: Int, val json: JSONObject)

  private fun once(url: String, method: String, body: JSONObject?, token: String?, quick: Boolean): Raw {
    val c = URL(url).openConnection() as HttpURLConnection
    c.requestMethod = method; c.connectTimeout = if (quick) 8000 else 12000; c.readTimeout = if (quick) 10000 else 30000
    c.setRequestProperty("Accept", "application/json")
    token?.let { c.setRequestProperty("X-VP-Token", it) }
    if (body != null) {
      c.doOutput = true; c.setRequestProperty("Content-Type", "application/json")
      c.outputStream.use { it.write(body.toString().toByteArray()) }
    }
    val code = c.responseCode
    val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
    return Raw(code, try { JSONObject(text) } catch (e: Exception) { JSONObject() })
  }

  private fun call(base: String, path: String, method: String = "GET", body: JSONObject? = null, token: String? = null, quick: Boolean = false): JSONObject {
    try {
      val b = base.trimEnd('/')
      var r = once("$b/wp-json/vp-order/v1$path", method, body, token, quick)
      // sites with plain permalinks answer on ?rest_route= instead of /wp-json/
      if (r.code == 404 && r.json.optString("code") == "rest_no_route")
        r = once("$b/?rest_route=/vp-order/v1" + path.replace('?', '&'), method, body, token, quick)
      if (r.code == 404 && r.json.optString("code") == "rest_no_route")
        throw Fail(404, "افزونه VP Order API روی سایت نصب یا فعال نیست")
      if (r.code !in 200..299) throw Fail(r.code, r.json.optString("message", "خطا (${r.code})"))
      return r.json
    } catch (e: IOException) {
      throw Fail(0, "اتصال به سایت برقرار نشد")
    }
  }

  fun login(base: String, user: String, pass: String): JSONObject =
    call(base, "/login", "POST", JSONObject().put("username", user).put("password", pass).put("device", android.os.Build.MODEL))

  fun orders(base: String, token: String, n: Int = 50, quick: Boolean = false): List<Order> {
    val a = call(base, "/orders?per_page=$n", token = token, quick = quick).getJSONArray("orders")
    return (0 until a.length()).map { Order.fromJson(a.getJSONObject(it)) }
  }

  fun detail(base: String, token: String, id: Int) = Order.fromJson(call(base, "/orders/$id", token = token).getJSONObject("order"))
  fun approve(base: String, token: String, id: Int) = Order.fromJson(call(base, "/orders/$id/approve", "POST", token = token).getJSONObject("order"))
  fun resend(base: String, token: String, id: Int) { call(base, "/orders/$id/resend", "POST", token = token) }
  fun logout(base: String, token: String) { try { call(base, "/logout", "POST", token = token) } catch (e: Exception) { } }
}

// thin layer the screens talk to
object Site {
  @Volatile var report = ""

  private fun note(s: String) { report = (report + s + "\n").takeLast(4000) }

  fun login(ctx: Context, base: String, user: String, pwd: String, ignored: String) {
    val b = base.trim().trimEnd('/').let { if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(it)) it else "https://$it" }
    val r = Api.login(b, user, pwd)
    val s = Store(ctx); s.base = b; s.user = user; s.token = r.getString("token")
    note("login ok: $b")
  }

  fun orders(ctx: Context, quick: Boolean = false): List<Order> {
    val s = Store(ctx); val t = s.token ?: throw Api.Fail(401, "وارد نشده اید")
    return try { Api.orders(s.base, t, 50, quick).also { note("orders: ${it.size}") } }
    catch (e: Api.Fail) { note("orders error ${e.code}: ${e.message}"); throw e }
  }

  fun detail(ctx: Context, o: Order): Order {
    val s = Store(ctx); val full = Api.detail(s.base, s.token ?: return o, o.id)
    o.gateway = full.gateway; o.transaction = full.transaction; o.notes = full.notes; if (full.phone.isNotEmpty()) o.phone = full.phone
    return o
  }

  fun approve(ctx: Context, o: Order) { val s = Store(ctx); Api.approve(s.base, s.token ?: throw Api.Fail(401, "وارد نشده اید"), o.id) }
  fun resend(ctx: Context, o: Order) { val s = Store(ctx); Api.resend(s.base, s.token ?: throw Api.Fail(401, "وارد نشده اید"), o.id) }

  fun logout(ctx: Context) {
    val s = Store(ctx); val t = s.token; val b = s.base
    if (t != null) Thread { Api.logout(b, t) }.start()
    s.logout()
  }
}

class Store(ctx: Context) {
  private val p = ctx.applicationContext.getSharedPreferences("vporder", Context.MODE_PRIVATE)
  var base: String get() = p.getString("base", "https://video-plugins.ir")!!; set(v) = p.edit().putString("base", v).apply()
  var user: String get() = p.getString("user", "")!!; set(v) = p.edit().putString("user", v).apply()
  var loginUrl: String get() = p.getString("loginUrl", "")!!; set(v) = p.edit().putString("loginUrl", v).apply()
  var token: String? get() = p.getString("token", null); set(v) = p.edit().putString("token", v).apply()
  var theme: Int get() = p.getInt("theme", 0); set(v) = p.edit().putInt("theme", v).apply()   // 0 = follow the phone, 1 = light, 2 = dark
  var every: Int get() = p.getInt("every", 5); set(v) = p.edit().putInt("every", v).apply()   // minutes between automatic checks
  var sim: Int get() = p.getInt("sim", 0); set(v) = p.edit().putInt("sim", v).apply()         // 0 = first SIM, 1 = second
  var templates: String get() = p.getString("templates", "")!!; set(v) = p.edit().putString("templates", v).apply()
  // automatic follow-up message for orders left unfinished
  var auto: Boolean get() = p.getBoolean("auto", false); set(v) = p.edit().putBoolean("auto", v).apply()
  var autoDelay: Int get() = p.getInt("autoDelay", 10); set(v) = p.edit().putInt("autoDelay", v).apply()   // minutes to wait
  var autoSince: Long get() = p.getLong("autoSince", 0); set(v) = p.edit().putLong("autoSince", v).apply()   // orders older than this moment are never messaged
  // thank-you message after a paid order
  var thanks: Boolean get() = p.getBoolean("thanks", false); set(v) = p.edit().putBoolean("thanks", v).putBoolean("thanksBase", false).apply()
  var thanksBase: Boolean get() = p.getBoolean("thanksBase", false); set(v) = p.edit().putBoolean("thanksBase", v).apply()   // orders already paid when it was switched on are never thanked
  private fun stamp(key: String): JSONObject = try { JSONObject(p.getString(key, "{}")!!) } catch (e: Exception) { JSONObject() }
  fun thanked(id: Int) = stamp("thanked").has(id.toString())
  fun markThanked(id: Int) { p.edit().putString("thanked", stamp("thanked").put(id.toString(), System.currentTimeMillis()).toString()).apply() }
  fun lastThanks(phone: String): Long = stamp("thanksPhones").optLong(phone)
  fun markThanks(phone: String) {
    val day = (System.currentTimeMillis() / 86_400_000L).toString()
    val n = if (p.getString("thanksDay", "") == day) p.getInt("thanksCount", 0) else 0
    p.edit().putString("thanksPhones", stamp("thanksPhones").put(phone, System.currentTimeMillis()).toString()).putString("thanksDay", day).putInt("thanksCount", n + 1).apply()
  }
  fun thanksToday(): Int = if (p.getString("thanksDay", "") == (System.currentTimeMillis() / 86_400_000L).toString()) p.getInt("thanksCount", 0) else 0

  var autoTpl: Int get() = p.getInt("autoTpl", 0); set(v) = p.edit().putInt("autoTpl", v).apply()

  fun autoLog(): List<String> = try { val a = JSONArray(p.getString("autoLog", "[]")!!); (0 until a.length()).map { a.getString(it) } } catch (e: Exception) { emptyList() }

  fun addAutoLog(line: String) {
    val l = (listOf(line) + autoLog()).take(40)
    p.edit().putString("autoLog", JSONArray(l).toString()).apply()
  }

  // phone -> last time it got an automatic message, and a per-day counter as a safety cap
  fun lastAuto(phone: String): Long = try { JSONObject(p.getString("autoPhones", "{}")!!).optLong(phone) } catch (e: Exception) { 0L }

  fun markAuto(phone: String) {
    val j = try { JSONObject(p.getString("autoPhones", "{}")!!) } catch (e: Exception) { JSONObject() }
    j.put(phone, System.currentTimeMillis())
    val day = (System.currentTimeMillis() / 86_400_000L).toString()
    val n = if (p.getString("autoDay", "") == day) p.getInt("autoCount", 0) else 0
    p.edit().putString("autoPhones", j.toString()).putString("autoDay", day).putInt("autoCount", n + 1).apply()
  }

  fun autoToday(): Int = if (p.getString("autoDay", "") == (System.currentTimeMillis() / 86_400_000L).toString()) p.getInt("autoCount", 0) else 0

  fun contacted(id: Int): Boolean = try { JSONObject(p.getString("contacted", "{}")!!).has(id.toString()) } catch (e: Exception) { false }
  fun markContacted(id: Int) { val j = try { JSONObject(p.getString("contacted", "{}")!!) } catch (e: Exception) { JSONObject() }; j.put(id.toString(), System.currentTimeMillis()); p.edit().putString("contacted", j.toString()).apply() }
  var baselined: Boolean get() = p.getBoolean("baselined", false); set(v) = p.edit().putBoolean("baselined", v).apply()
  var sms: String get() = p.getString("sms", DEFAULT_SMS)!!; set(v) = p.edit().putString("sms", v).apply()

  fun known(): MutableMap<Int, String> {
    val j = try { JSONObject(p.getString("known", "{}")!!) } catch (e: Exception) { JSONObject() }
    return j.keys().asSequence().associate { it.toInt() to j.getString(it) }.toMutableMap()
  }

  fun saveKnown(m: Map<Int, String>) {
    val j = JSONObject(); m.entries.sortedByDescending { it.key }.take(300).forEach { j.put(it.key.toString(), it.value) }
    p.edit().putString("known", j.toString()).apply()
  }

  // the last list is shown at once when the app opens, while the fresh one loads
  fun saveOrders(l: List<Order>) {
    val a = JSONArray()
    l.forEach { a.put(JSONObject().put("id", it.id).put("n", it.number).put("l", it.label).put("k", it.kind).put("c", it.name).put("e", it.email)
      .put("a", it.amount).put("d", it.date).put("p", it.phone).put("i", JSONArray(it.items)).put("u", it.adminUrl)
      .put("t", it.total).put("cr", it.created).put("cu", it.cur).put("sk", it.statusKey)) }
    p.edit().putString("orders", a.toString()).apply()
  }

  fun loadOrders(): List<Order> = try {
    val a = JSONArray(p.getString("orders", "[]")!!)
    (0 until a.length()).map {
      val o = a.getJSONObject(it); val ia = o.optJSONArray("i")
      Order(o.getInt("id"), o.optString("n"), o.optString("l"), o.optString("k"), o.optString("c"), o.optString("e"), Order.money(o.optDouble("t"), o.optString("cu")), o.optString("d"),
        o.optString("p"), if (ia == null) emptyList() else (0 until ia.length()).map { j -> ia.getString(j) }, o.optString("u"),
        o.optDouble("t"), o.optLong("cr"), o.optString("cu"), statusKey = o.optString("sk"))
    }
  } catch (e: Exception) { emptyList() }

  fun logout() { p.edit().remove("token").remove("known").remove("orders").putBoolean("baselined", false).apply() }

  companion object {
    const val THANKS_SMS = "از خرید شما در سایت Video-Plugins.ir ممنونیم 🌹\nلینک دانلود فعال و به ایمیلتان ارسال شد\n\nکانال تلگرام ما\nhttps://t.me/video_plugins"
    const val DEFAULT_SMS = "سلام\nاز طرف سایت Video-Plugins.ir\nسفارشی داشتید تکمیل نشد\nمشکلی پیش اومد؟\nپشتیبانی سایت در خدمتم 🌹\nکانال ما در تلگرام:\nt.me/video_plugins"
  }
}
