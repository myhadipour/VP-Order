package ir.videoplugins.order
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

// ready-made messages; {name} {order} {product} {amount} are filled in for each order
object Templates {
  private const val OLD = "سلام\nاز طرف سایت Video-Plugins.ir\nسفارشی داشتید تکمیل نشد\nمشکلی پیش اومد؟\nپشتیبانی سایت در خدمتم 🌹"
  class Tpl(val title: String, val text: String)

  // the only ready-made message: the order was not finished
  val defaults = listOf(Tpl("تکمیل نشد", Store.DEFAULT_SMS))
  private val removed = setOf("تشکر از خرید", "یادآوری پرداخت", "کمک برای نصب")

  fun load(ctx: Context): List<Tpl> {
    val raw = Store(ctx).templates
    if (raw.isEmpty()) return defaults
    return try {
      val a = JSONArray(raw); val out = (0 until a.length()).map { Tpl(a.getJSONObject(it).getString("t"), a.getJSONObject(it).getString("x")) }
      out.filter { it.title !in removed }.map { if (it.text == OLD) Tpl(it.title, Store.DEFAULT_SMS) else it }.ifEmpty { defaults }
    } catch (e: Exception) { defaults }
  }

  fun save(ctx: Context, list: List<Tpl>) {
    val a = JSONArray(); list.forEach { a.put(JSONObject().put("t", it.title).put("x", it.text)) }
    Store(ctx).templates = a.toString()
  }

  fun fill(text: String, o: Order) = text
    .replace("{name}", o.name.ifEmpty { "دوست عزیز" }).replace("{order}", o.number.fa())
    .replace("{product}", o.items.firstOrNull() ?: "محصول").replace("{amount}", o.amount.fa())

  // a paid order gets no ready-made text
  fun forOrder(ctx: Context, o: Order) = if (o.done) "" else fill(load(ctx)[0].text, o)
}
