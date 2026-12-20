package ir.videoplugins.order
import android.content.Context
import android.os.Build
import android.text.Html
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.CookieHandler
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.HttpCookie
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

// Works like a browser: signs in through the site's own login form, keeps the cookies, and reads the EDD pages of wp-admin.
object Site {
  class Page(val url: String, val code: Int, val body: String)
  class Field(val name: String, val type: String, val value: String, val on: Boolean = true, val options: List<Pair<String, String>> = emptyList())
  class Form(val action: String, val method: String, val fields: List<Field>)

  private val jar = CookieManager(null, CookiePolicy.ACCEPT_ALL).also { CookieHandler.setDefault(it) }
  private val DOT = setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
  @Volatile var report = ""   // what the app did and saw, without passwords; shown in settings for troubleshooting

  private fun log(s: String) { report += s + "\n"; if (report.length > 8000) report = report.takeLast(8000) }

  // ---------- http ----------
  private fun fetch(first: String, form: Map<String, String>? = null, referer: String? = null): Page {
    var url = first; var post = form
    try {
      for (hop in 0..8) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false; c.connectTimeout = 12000; c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) VPOrder")
        c.setRequestProperty("Accept-Language", "fa,en;q=0.8")
        referer?.let { c.setRequestProperty("Referer", it) }
        if (post != null) {
          c.requestMethod = "POST"; c.doOutput = true
          c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
          val data = post.entries.joinToString("&") { URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8") }
          c.outputStream.use { it.write(data.toByteArray()) }
        }
        val code = c.responseCode
        val loc = c.getHeaderField("Location")
        if (code in 300..399 && loc != null) {
          url = URL(URL(url), loc).toString()
          if (code != 307 && code != 308) post = null
          continue
        }
        val body = (if (code >= 400) c.errorStream else c.inputStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        return Page(url, code, body)
      }
    } catch (e: IOException) {
      throw Api.Fail(0, "اتصال به سایت برقرار نشد")
    }
    throw Api.Fail(0, "تغییر مسیر بیش از حد در سایت")
  }

  // ---------- tiny html helpers ----------
  private val attrRe = Regex("""([\w:-]+)\s*=\s*("([^"]*)"|'([^']*)'|([^\s>]+))""")
  private fun attrs(tag: String): Map<String, String> =
    attrRe.findAll(tag).associate { m -> m.groupValues[1].lowercase() to unescape(m.groupValues[3].ifEmpty { m.groupValues[4].ifEmpty { m.groupValues[5] } }) }
  private fun unescape(s: String): String =
    if (s.indexOf('&') < 0) s else if (Build.VERSION.SDK_INT >= 24) Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString() else s.replace("&amp;", "&")
  private fun text(html: String) = unescape(html.replace(Regex("<script.*?</script>|<style.*?</style>", DOT), " ").replace(Regex("<[^>]+>"), " ")).replace(Regex("\\s+"), " ").trim()
  private fun has(tag: String, word: String) = Regex("\\b$word\\b", RegexOption.IGNORE_CASE).containsMatchIn(tag)

  private fun collect(inner: String): List<Field> {
    val out = mutableListOf<Field>()
    Regex("<input\\b([^>]*)>", RegexOption.IGNORE_CASE).findAll(inner).forEach { m ->
      val a = attrs(m.groupValues[1]); val n = a["name"] ?: return@forEach
      if (has(m.groupValues[1], "disabled")) return@forEach
      out.add(Field(n, (a["type"] ?: "text").lowercase(), a["value"] ?: "", has(m.groupValues[1], "checked")))
    }
    Regex("<select\\b([^>]*)>(.*?)</select>", DOT).findAll(inner).forEach { m ->
      val a = attrs(m.groupValues[1]); val n = a["name"] ?: return@forEach
      if (has(m.groupValues[1], "disabled")) return@forEach
      val opts = Regex("<option\\b([^>]*)>(.*?)</option>", DOT).findAll(m.groupValues[2]).map { o ->
        val oa = attrs(o.groupValues[1]); Triple(oa["value"] ?: text(o.groupValues[2]), text(o.groupValues[2]), has(o.groupValues[1], "selected"))
      }.toList()
      val chosen = opts.firstOrNull { it.third } ?: opts.firstOrNull()
      out.add(Field(n, "select", chosen?.first ?: "", true, opts.map { it.first to it.second }))
    }
    Regex("<textarea\\b([^>]*)>(.*?)</textarea>", DOT).findAll(inner).forEach { m ->
      val a = attrs(m.groupValues[1]); val n = a["name"] ?: return@forEach
      if (!has(m.groupValues[1], "disabled")) out.add(Field(n, "textarea", unescape(m.groupValues[2].trim())))
    }
    return out
  }

  private fun forms(html: String): List<Form> =
    Regex("<form\\b([^>]*)>(.*?)</form>", DOT).findAll(html).map { m ->
      val a = attrs(m.groupValues[1]); Form(a["action"] ?: "", (a["method"] ?: "get").lowercase(), collect(m.groupValues[2]))
    }.toList()

  private fun postData(f: Form): MutableMap<String, String> {
    val d = LinkedHashMap<String, String>()
    for (x in f.fields) {
      if (x.type in listOf("submit", "button", "image", "file", "reset")) continue
      if (x.type in listOf("checkbox", "radio") && !x.on) continue
      d[x.name] = x.value
    }
    return d
  }

  private fun abs(from: String, link: String) = URL(URL(from), link.replace("&amp;", "&").replace("&#038;", "&")).toString()

  // ---------- login ----------
  private fun loggedIn() = jar.cookieStore.cookies.any { it.name.startsWith("wordpress_logged_in") }

  private fun loginPost(f: Form, user: String, pwd: String): Map<String, String>? {
    val passwords = f.fields.filter { it.type == "password" }
    if (f.method != "post" || passwords.size != 1) return null
    val texts = f.fields.filter { it.type == "text" || it.type == "email" }
    val known = listOf("edd_user_login", "log", "username", "user_login").firstOrNull { n -> texts.any { it.name == n } }
    if (known == null && texts.isEmpty()) return null
    val d = LinkedHashMap<String, String>()
    for (x in f.fields) {
      if (x.type == "hidden" || x.type == "submit") d[x.name] = x.value
      else if (x.name == "rememberme") d[x.name] = x.value.ifEmpty { "forever" }
    }
    d[known ?: texts[0].name] = user; d[passwords[0].name] = pwd
    return d
  }

  private fun looksLikeCaptcha(t: String) = Regex("captcha|کپچا|امنیتی|عدد|ربات|مجموع|جمع|security", RegexOption.IGNORE_CASE).containsMatchIn(t)

  @Synchronized
  fun login(ctx: Context, base: String, user: String, pwd: String, loginUrl: String) {
    report = ""
    val b = base.trim().trimEnd('/').let { if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(it)) it else "https://$it" }
    jar.cookieStore.removeAll()
    val errors = mutableListOf<String>(); var posts = 0
    try {
      fetch("$b/wp-login.php")                       // test cookie
      val pages = mutableListOf<String>()
      if (loginUrl.isNotBlank()) pages += abs("$b/", loginUrl.trim())
      pages += "$b/wp-login.php"
      val host = URL(b).host.removePrefix("www.")
      try {
        Regex("""href\s*=\s*["']([^"']+)["']""").findAll(fetch("$b/").body).forEach { m ->
          val full = try { abs("$b/", m.groupValues[1]) } catch (e: Exception) { return@forEach }
          val low = java.net.URLDecoder.decode(full, "UTF-8").lowercase()
          if (URL(full).host.removePrefix("www.") == host && "logout" !in low && listOf("login", "account", "signin", "ورود", "حساب").any { it in low }) pages += full
        }
      } catch (e: Exception) { }
      pages += listOf("/login/", "/account/", "/my-account/", "/checkout/").map { b + it }
      for (u in pages.distinct().take(10)) {
        if (posts >= 3) break
        val r = fetch(u + (if (u.contains('?')) "&" else "?") + "vpo=" + System.currentTimeMillis())
        val all = forms(r.body)
        val cand = all.mapNotNull { f -> loginPost(f, user, pwd)?.let { f to it } }.sortedBy { "edd_user_pass" !in it.second }
        log("GET ${r.url} -> ${r.code}, forms=${all.size}, login forms=${cand.size}")
        if (cand.isEmpty()) continue
        val (f, data) = cand[0]; posts++
        val target = if (f.action.isBlank()) r.url else abs(r.url, f.action)
        val p = fetch(target, data, r.url)
        log("POST $target -> ${p.code}, fields=${data.keys.joinToString(",")}, logged in=${loggedIn()}")
        if (loggedIn()) break
        val msg = Regex("""id="login_error"[^>]*>(.*?)</div>""", DOT).find(p.body)?.groupValues?.get(1)
          ?: Regex("""class="[^"]*edd[_-](?:errors?|alert-error)[^"]*"[^>]*>(.*?)</div>""", DOT).find(p.body)?.groupValues?.get(1)
        val t = msg?.let { text(it) }.orEmpty()
        log("site message: " + t.ifEmpty { "-" })
        if (t.isNotEmpty()) errors += t
        if (t.isNotEmpty() && !looksLikeCaptcha(t)) break   // wrong password etc.: do not repeat, to avoid locking the account
      }
    } catch (e: Api.Fail) { throw e }
    if (!loggedIn()) throw Api.Fail(401, "ورود ناموفق بود. " + (errors.firstOrNull() ?: "") + "\nاگر سایت فرم ورود جدا دارد، آدرس آن را در کادر «صفحه ورود» بنویسید.")
    val s = Store(ctx); s.base = b; s.user = user; s.pass = pwd; s.loginUrl = loginUrl; s.token = "ok"
    saveCookies(ctx, b)
  }

  private fun saveCookies(ctx: Context, base: String) {
    val a = JSONArray()
    jar.cookieStore.cookies.forEach { a.put(JSONObject().put("n", it.name).put("v", it.value).put("d", it.domain ?: "").put("p", it.path ?: "/").put("s", it.secure)) }
    Store(ctx).cookies = a.toString()
  }

  private fun restore(ctx: Context) {
    val s = Store(ctx)
    try {
      val a = JSONArray(s.cookies); val uri = URI(s.base)
      for (i in 0 until a.length()) {
        val o = a.getJSONObject(i)
        val c = HttpCookie(o.getString("n"), o.getString("v")); c.path = o.optString("p", "/"); c.secure = o.optBoolean("s"); c.version = 0
        o.optString("d").takeIf { it.isNotEmpty() }?.let { c.domain = it }
        c.maxAge = 14L * 86400
        jar.cookieStore.add(uri, c)
      }
    } catch (e: Exception) { }
  }

  private fun relogin(ctx: Context) {
    val s = Store(ctx)
    if (s.user.isEmpty() || s.pass.isEmpty()) throw Api.Fail(401, "نشست منقضی شد؛ دوباره وارد شوید")
    login(ctx, s.base, s.user, s.pass, s.loginUrl)
  }

  private fun isLoginPage(p: Page) = "wp-login.php" in p.url || (!p.body.contains("wpadminbar") && p.body.contains("type=\"password\"", true))

  // GET/POST an admin page; signs in again once if the site session ended
  private fun authed(ctx: Context, url: String, form: Map<String, String>? = null): Page {
    if (!loggedIn()) restore(ctx)
    var p = fetch(url, form)
    if (isLoginPage(p) || !loggedIn()) {
      relogin(ctx); p = fetch(url, form)
      if (isLoginPage(p)) throw Api.Fail(401, "نشست منقضی شد؛ دوباره وارد شوید")
    }
    if (p.code == 403 || p.body.contains("do not have sufficient permissions", true) || p.body.contains("اجازه دسترسی", true))
      throw Api.Fail(403, "این کاربر اجازه دیدن سفارش‌ها را ندارد")
    return p
  }

  fun logout(ctx: Context) { jar.cookieStore.removeAll(); Store(ctx).logout() }

  // ---------- orders ----------
  private fun kindOf(label: String, cls: String): String {
    val t = "$label $cls".lowercase()
    return when {
      Regex("abandon|نشده|ناتمام").containsMatchIn(t) -> "muted"
      Regex("fail|refund|revoke|cancel|ناموفق|مسترد|لغو|خطا").containsMatchIn(t) -> "bad"
      Regex("process|pending|preapproval|در حال|انتظار").containsMatchIn(t) -> "info"
      Regex("complete|publish|موفق|تکمیل|پرداخت شده").containsMatchIn(t) -> "ok"
      else -> "muted"
    }
  }

  private val orderIdRe = Regex("""view=view-order-details(?:&amp;|&|&#038;)id=(\d+)|[?&;]id=(\d+)(?:&amp;|&|&#038;)view=view-order-details""")

  private fun adminOrders(b: String) = "$b/wp-admin/edit.php?post_type=download&page=edd-payment-history"
  private fun detailsUrl(b: String, id: Int) = adminOrders(b) + "&view=view-order-details&id=$id"

  private fun parseOrders(html: String, b: String, store: Store): List<Order> {
    val table = Regex("<table\\b[^>]*wp-list-table[^>]*>(.*?)</table>", DOT).find(html)?.groupValues?.get(1) ?: return emptyList()
    val head = Regex("<thead>(.*?)</thead>", DOT).find(table)?.groupValues?.get(1) ?: ""
    val cols = Regex("<t[dh]\\b([^>]*)>", RegexOption.IGNORE_CASE).findAll(head).map { attrs(it.groupValues[1])["id"] ?: "" }.toList()
    val body = Regex("<tbody\\b[^>]*>(.*?)</tbody>", DOT).find(table)?.groupValues?.get(1) ?: table
    val out = mutableListOf<Order>()
    Regex("<tr\\b[^>]*>(.*?)</tr>", DOT).findAll(body).forEach { m ->
      val row = m.groupValues[1]
      val id = orderIdRe.find(row)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }?.toIntOrNull() ?: return@forEach
      var number = ""; var name = ""; var amount = ""; var date = ""; var label = ""; var cls = ""
      Regex("<t[dh]\\b([^>]*)>(.*?)</t[dh]>", DOT).findAll(row).forEachIndexed { i, c ->
        val a = attrs(c.groupValues[1])
        val key = (Regex("column-([\\w-]+)").find(a["class"] ?: "")?.groupValues?.get(1) ?: cols.getOrNull(i) ?: "").lowercase()
        val t = text(c.groupValues[2])
        when {
          "status" in key -> { label = t; cls = a["class"].orEmpty() + " " + c.groupValues[2].let { h -> Regex("class=\"([^\"]*)\"").findAll(h).joinToString(" ") { it.groupValues[1] } } }
          "amount" in key || "total" in key || "price" in key -> amount = t
          "date" in key -> date = t
          "customer" in key || key == "name" || "email" in key -> name = Regex("<a\\b[^>]*>(.*?)</a>", DOT).find(c.groupValues[2])?.let { text(it.groupValues[1]) }?.takeIf { it.isNotEmpty() } ?: t
          "number" in key || key == "order" || key == "title" || key == "id" -> number = Regex("#?(\\d{3,})").find(t)?.groupValues?.get(1) ?: ""
        }
      }
      val email = Regex("""mailto:([^"'?\s]+)""").find(row)?.groupValues?.get(1).orEmpty()
      val o = Order(id, number.ifEmpty { id.toString() }, label.ifEmpty { "—" }, kindOf(label, cls), name, email, amount, date, "", emptyList(), detailsUrl(b, id))
      store.cached(id)?.let { c ->
        o.phone = c.optString("phone"); if (o.email.isEmpty()) o.email = c.optString("email")
        c.optJSONArray("items")?.let { a -> o.items = (0 until a.length()).map { a.getString(it) } }
      }
      out.add(o)
    }
    return out
  }

  fun orders(ctx: Context): List<Order> {
    val store = Store(ctx); val b = store.base
    val p = authed(ctx, adminOrders(b))
    val list = parseOrders(p.body, b, store)
    log("orders page ${p.url} -> ${p.code}, rows=${list.size}")
    if (list.isEmpty()) {
      val tbl = Regex("wp-list-table", RegexOption.IGNORE_CASE).containsMatchIn(p.body)
      if (!tbl) throw Api.Fail(404, "صفحه سفارش‌های EDD پیدا نشد. «گزارش اتصال» را در تنظیمات ببینید.")
    }
    return list
  }

  private val mobileRe = Regex("""(?<!\d)(?:\+?98|0098|0)9\d{9}(?!\d)""")
  private val labeledRe = Regex("""(?:موبایل|تلفن|شماره|تماس|phone|mobile|tel)[^\d]{0,25}(9\d{9})(?!\d)""", RegexOption.IGNORE_CASE)
  private fun digits(s: String) = s.map { if (it in '۰'..'۹') '0' + (it - '۰') else if (it in '٠'..'٩') '0' + (it - '٠') else it }.joinToString("")

  private fun phoneIn(html: String): String {
    Regex("""tel:([+\d]+)""").findAll(html).forEach { m -> clean(m.groupValues[1]).takeIf { it.isNotEmpty() }?.let { return it } }
    val t = digits(text(html))
    return (mobileRe.find(t)?.let { clean(it.value) } ?: labeledRe.find(t)?.let { clean(it.groupValues[1]) }) ?: ""
  }

  private fun clean(v: String): String {
    var n = digits(v).filter { it.isDigit() }
    if (n.startsWith("0098")) n = "0" + n.substring(4) else if (n.startsWith("98") && n.length == 12) n = "0" + n.substring(2) else if (n.length == 10 && n.startsWith("9")) n = "0$n"
    return if (Regex("^09\\d{9}$").matches(n)) n else ""
  }

  // customer phone, email and products live on the order's own page
  fun detail(ctx: Context, o: Order): Order {
    val b = Store(ctx).base
    val p = authed(ctx, detailsUrl(b, o.id))
    val main = Regex("<div[^>]*class=\"wrap\"[^>]*>(.*)", DOT).find(p.body)?.groupValues?.get(1) ?: p.body
    if (o.email.isEmpty()) o.email = Regex("""mailto:([^"'?\s]+)""").find(main)?.groupValues?.get(1).orEmpty()
    val phone = phoneIn(main); if (phone.isNotEmpty()) o.phone = phone
    val items = Regex("""post\.php\?post=\d+(?:&amp;|&|&#038;)action=edit[^>]*>([^<]+)</a>""").findAll(main).map { text(it.groupValues[1]) }.filter { it.isNotEmpty() }.distinct().toList()
    if (items.isNotEmpty()) o.items = items
    log("detail #${o.id}: phone=${if (o.phone.isEmpty()) "-" else "found"}, email=${if (o.email.isEmpty()) "-" else "found"}, items=${o.items.size}")
    Store(ctx).cache(o)
    return o
  }

  private fun statusForm(html: String): Form? = forms(html).firstOrNull { f -> f.fields.any { it.name == "edd-payment-status" } }

  fun approve(ctx: Context, o: Order) {
    val b = Store(ctx).base
    val p = authed(ctx, detailsUrl(b, o.id))
    val f = statusForm(p.body)
      ?: throw Api.Fail(500, "فرم وضعیت سفارش پیدا نشد. «گزارش اتصال» را در تنظیمات برای پشتیبان بفرستید.")
    val sel = f.fields.first { it.name == "edd-payment-status" }
    val target = sel.options.firstOrNull { it.first == "complete" || it.first == "publish" }?.first
      ?: sel.options.firstOrNull { Regex("complete|موفق|تکمیل شده", RegexOption.IGNORE_CASE).containsMatchIn(it.second) && !it.second.contains("نشده") }?.first
      ?: throw Api.Fail(500, "گزینه «تکمیل شده» در فرم سفارش نبود")
    val data = postData(f); data["edd-payment-status"] = target
    val url = if (f.action.isBlank()) detailsUrl(b, o.id) else abs(p.url, f.action)
    val r = authed(ctx, url, data)
    log("approve #${o.id}: POST -> ${r.code}, status field=$target")
    val after = statusForm(authed(ctx, detailsUrl(b, o.id)).body)?.fields?.firstOrNull { it.name == "edd-payment-status" }?.value
    if (after != "complete" && after != "publish") throw Api.Fail(500, "تایید انجام نشد (وضعیت فعلی: $after)")
  }

  fun resend(ctx: Context, o: Order) {
    val b = Store(ctx).base
    val p = authed(ctx, detailsUrl(b, o.id))
    val link = Regex("""href\s*=\s*["']([^"']*edd-action=email_links[^"']*)["']""").find(p.body)?.groupValues?.get(1)
      ?: throw Api.Fail(404, "دکمه ارسال مجدد رسید در صفحه سفارش نبود")
    val r = authed(ctx, abs(p.url, link))
    log("resend #${o.id}: -> ${r.code}")
  }
}
