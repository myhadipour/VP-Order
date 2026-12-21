package ir.videoplugins.order
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

// ready-made messages; {name} {order} {product} {amount} are filled in for each order
object Templates {
  class Tpl(val title: String, val text: String)

  val defaults = listOf(
    Tpl("تکمیل نشد", Store.DEFAULT_SMS),
    Tpl("تشکر از خرید", "سلام {name}\nاز خرید شما از Video-Plugins.ir سپاسگزاریم 🌹\nلینک دانلود به ایمیل شما ارسال شده است. اگر به کمک نیاز داشتید، پشتیبانی سایت در خدمت شماست."),
    Tpl("یادآوری پرداخت", "سلام {name}\nسفارش شماره {order} در Video-Plugins.ir هنوز در انتظار پرداخت است. اگر در پرداخت مشکلی پیش آمد، همین‌جا بنویسید تا کمک کنیم 🌹"),
    Tpl("کمک برای نصب", "سلام {name}\nبرای نصب {product} اگر به راهنمایی نیاز داشتید، همین پیام را جواب بدهید تا مرحله به مرحله کمک کنیم 🌹")
  )

  fun load(ctx: Context): List<Tpl> {
    val raw = Store(ctx).templates
    if (raw.isEmpty()) return defaults
    return try {
      val a = JSONArray(raw); val out = (0 until a.length()).map { Tpl(a.getJSONObject(it).getString("t"), a.getJSONObject(it).getString("x")) }
      out.ifEmpty { defaults }
    } catch (e: Exception) { defaults }
  }

  fun save(ctx: Context, list: List<Tpl>) {
    val a = JSONArray(); list.forEach { a.put(JSONObject().put("t", it.title).put("x", it.text)) }
    Store(ctx).templates = a.toString()
  }

  fun fill(text: String, o: Order) = text
    .replace("{name}", o.name.ifEmpty { "دوست عزیز" }).replace("{order}", o.number.fa())
    .replace("{product}", o.items.firstOrNull() ?: "محصول").replace("{amount}", o.amount.fa())

  // which ready-made message suits an order: unfinished, waiting for payment, or paid
  fun forKind(kind: String) = when (kind) { "muted", "bad" -> 0; "info" -> 2; else -> 1 }
}
