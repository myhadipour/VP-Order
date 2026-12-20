package ir.videoplugins.order
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

// one row of the site's orders table; phone, email and products come from the order's own page
class Order(
  val id: Int, val number: String, val label: String, val kind: String, val name: String,
  var email: String, val amount: String, val date: String, var phone: String, var items: List<String>, val adminUrl: String
) {
  fun status() = label
  val done get() = kind == "ok"   // ok = paid, info = in progress, muted = never finished, bad = failed or refunded
}

object Api {
  class Fail(val code: Int, msg: String) : Exception(msg)
}

class Store(ctx: Context) {
  private val p = ctx.applicationContext.getSharedPreferences("vporder", Context.MODE_PRIVATE)
  var base: String get() = p.getString("base", "https://video-plugins.ir")!!; set(v) = p.edit().putString("base", v).apply()
  var user: String get() = p.getString("user", "")!!; set(v) = p.edit().putString("user", v).apply()
  var pass: String get() = p.getString("pass", "")!!; set(v) = p.edit().putString("pass", v).apply()
  var loginUrl: String get() = p.getString("loginUrl", "")!!; set(v) = p.edit().putString("loginUrl", v).apply()
  // "signed in" flag; the saved username and password sign in again when the site session expires
  var token: String? get() = p.getString("token", null); set(v) = p.edit().putString("token", v).apply()
  var cookies: String get() = p.getString("cookies", "[]")!!; set(v) = p.edit().putString("cookies", v).apply()
  var every: Int get() = p.getInt("every", 15); set(v) = p.edit().putInt("every", v).apply()
  var watch: Boolean get() = p.getBoolean("watch", false); set(v) = p.edit().putBoolean("watch", v).apply()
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

  // customer details found once per order are kept so the list does not reload every page
  fun cached(id: Int): JSONObject? = try { JSONObject(p.getString("details", "{}")!!).optJSONObject(id.toString()) } catch (e: Exception) { null }

  fun cache(o: Order) {
    val all = try { JSONObject(p.getString("details", "{}")!!) } catch (e: Exception) { JSONObject() }
    all.put(o.id.toString(), JSONObject().put("phone", o.phone).put("email", o.email).put("items", JSONArray(o.items)))
    val keys = all.keys().asSequence().map { it.toInt() }.sortedDescending().toList()
    keys.drop(250).forEach { all.remove(it.toString()) }
    p.edit().putString("details", all.toString()).apply()
  }

  // the last list is shown at once when the app opens, while the fresh one loads
  fun saveOrders(l: List<Order>) {
    val a = JSONArray()
    l.forEach { a.put(JSONObject().put("id", it.id).put("n", it.number).put("l", it.label).put("k", it.kind).put("c", it.name).put("e", it.email)
      .put("a", it.amount).put("d", it.date).put("p", it.phone).put("i", JSONArray(it.items)).put("u", it.adminUrl)) }
    p.edit().putString("orders", a.toString()).apply()
  }

  fun loadOrders(): List<Order> = try {
    val a = JSONArray(p.getString("orders", "[]")!!)
    (0 until a.length()).map { val o = a.getJSONObject(it); val it2 = o.optJSONArray("i")
      Order(o.getInt("id"), o.optString("n"), o.optString("l"), o.optString("k"), o.optString("c"), o.optString("e"), o.optString("a"), o.optString("d"),
        o.optString("p"), if (it2 == null) emptyList() else (0 until it2.length()).map { j -> it2.getString(j) }, o.optString("u")) }
  } catch (e: Exception) { emptyList() }

  fun logout() {
    p.edit().remove("token").remove("pass").remove("cookies").remove("known").remove("details").remove("orders")
      .putBoolean("baselined", false).putBoolean("watch", false).apply()
  }

  companion object {
    const val DEFAULT_SMS = "سلام\nاز طرف سایت Video-Plugins.ir\nسفارشی داشتید تکمیل نشد\nمشکلی پیش اومد؟\nپشتیبانی سایت در خدمتم 🌹"
  }
}
