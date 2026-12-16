package ir.videoplugins.order
import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class Order(val j: JSONObject) {
  val id = j.getInt("id")
  val number: String = j.optString("number", id.toString())
  val status: String = j.optString("status")
  val label: String = j.optString("status_label", status)
  val total = j.optDouble("total", 0.0)
  val currency: String = j.optString("currency")
  val gateway: String = j.optString("gateway")
  val created = j.optLong("created") * 1000
  val adminUrl: String = j.optString("admin_url")
  val transaction: String = j.optString("transaction_id")
  private val c = j.optJSONObject("customer") ?: JSONObject()
  val name: String = c.optString("name")
  val email: String = c.optString("email")
  val phone: String = c.optString("phone")
  val items: List<Triple<String, Int, Double>>
    get() {
      val a = j.optJSONArray("items") ?: return emptyList()
      return (0 until a.length()).map { val o = a.getJSONObject(it); Triple(o.optString("name"), o.optInt("qty", 1), o.optDouble("total")) }
    }
  val notes: List<String>
    get() {
      val a = j.optJSONArray("notes") ?: return emptyList()
      return (0 until a.length()).map { a.getJSONObject(it).optString("text") }
    }
  val done get() = status == "complete" || status == "publish"
  // ok = paid, info = in progress, muted = never finished, bad = failed or refunded
  val kind get() = when (status) {
    "complete", "publish" -> "ok"
    "pending", "processing", "preapproval" -> "info"
    "abandoned" -> "muted"
    else -> "bad"
  }
}

object Api {
  class Fail(val code: Int, msg: String) : Exception(msg)

  private class Raw(val code: Int, val json: JSONObject)

  private fun once(url: String, method: String, body: JSONObject?, token: String?): Raw {
    val c = URL(url).openConnection() as HttpURLConnection
    c.requestMethod = method; c.connectTimeout = 15000; c.readTimeout = 30000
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

  private fun call(base: String, path: String, method: String = "GET", body: JSONObject? = null, token: String? = null): JSONObject {
    try {
      val b = base.trimEnd('/')
      var r = once("$b/wp-json/vp-order/v1$path", method, body, token)
      // sites with plain permalinks answer on ?rest_route= instead of /wp-json/
      if (r.code == 404 && r.json.optString("code") == "rest_no_route")
        r = once("$b/?rest_route=/vp-order/v1" + path.replace('?', '&'), method, body, token)
      if (r.code == 404 && r.json.optString("code") == "rest_no_route")
        throw Fail(404, "کد VP Order روی سایت فعال نیست. قطعه کد را آخر functions.php قالب فعال سایت بگذارید.")
      if (r.code !in 200..299) throw Fail(r.code, r.json.optString("message", "خطا (${r.code})"))
      return r.json
    } catch (e: IOException) {
      throw Fail(0, "اتصال به سایت برقرار نشد")
    }
  }

  fun login(base: String, user: String, pass: String): JSONObject =
    call(base, "/login", "POST", JSONObject().put("username", user).put("password", pass).put("device", android.os.Build.MODEL))

  fun orders(base: String, token: String, n: Int = 50): List<Order> {
    val a = call(base, "/orders?per_page=$n", token = token).getJSONArray("orders")
    return (0 until a.length()).map { Order(a.getJSONObject(it)) }
  }

  fun detail(base: String, token: String, id: Int) = Order(call(base, "/orders/$id", token = token).getJSONObject("order"))
  fun approve(base: String, token: String, id: Int) = Order(call(base, "/orders/$id/approve", "POST", token = token).getJSONObject("order"))
  fun resend(base: String, token: String, id: Int) { call(base, "/orders/$id/resend", "POST", token = token) }
  fun logout(base: String, token: String) { try { call(base, "/logout", "POST", token = token) } catch (e: Exception) { } }
}

class Store(ctx: Context) {
  private val p = ctx.applicationContext.getSharedPreferences("vporder", Context.MODE_PRIVATE)
  var base: String get() = p.getString("base", "https://video-plugins.ir")!!; set(v) = p.edit().putString("base", v).apply()
  var token: String? get() = p.getString("token", null); set(v) = p.edit().putString("token", v).apply()
  var user: String get() = p.getString("user", "")!!; set(v) = p.edit().putString("user", v).apply()
  var watch: Boolean get() = p.getBoolean("watch", false); set(v) = p.edit().putBoolean("watch", v).apply()
  var baselined: Boolean get() = p.getBoolean("baselined", false); set(v) = p.edit().putBoolean("baselined", v).apply()
  var sms: String
    get() = p.getString("sms", DEFAULT_SMS)!!
    set(v) = p.edit().putString("sms", v).apply()

  fun known(): MutableMap<Int, String> {
    val j = try { JSONObject(p.getString("known", "{}")!!) } catch (e: Exception) { JSONObject() }
    return j.keys().asSequence().associate { it.toInt() to j.getString(it) }.toMutableMap()
  }

  fun saveKnown(m: Map<Int, String>) {
    val j = JSONObject(); m.entries.sortedByDescending { it.key }.take(300).forEach { j.put(it.key.toString(), it.value) }
    p.edit().putString("known", j.toString()).apply()
  }

  fun logout() { p.edit().remove("token").remove("known").putBoolean("baselined", false).putBoolean("watch", false).apply() }

  companion object {
    const val DEFAULT_SMS = "سلام\nاز طرف سایت Video-Plugins.ir\nسفارشی داشتید تکمیل نشد\nمشکلی پیش اومد؟\nپشتیبانی سایت در خدمتم 🌹"
  }
}
