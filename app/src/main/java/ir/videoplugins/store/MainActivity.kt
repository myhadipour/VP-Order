package ir.videoplugins.store

import android.app.Activity
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Html
import android.util.LruCache
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.concurrent.Executors

const val SITE = "https://www.video-plugins.ir"

class Cat(val id: Int, val name: String, val count: Int, val slug: String)

// the main categories of the site, in the order and colours of its home page
class Spec(val slug: String, val abbr: String, val color: Int)
val SPECS = listOf(
  Spec("after-effects", "Ae", 0xFF5A63D8.toInt()), Spec("davinci-resolve", "Dv", 0xFFC8466A.toInt()),
  Spec("premiere-pro", "Pr", 0xFF9A4FD0.toInt()), Spec("photoshop", "Ps", 0xFF1F8FD1.toInt()),
  Spec("cinema-4d", "C4D", 0xFF3F6AA6.toInt()), Spec("footage", "Fo", 0xFFCC6A5F.toInt()),
  Spec("software", "Sw", 0xFF8D6E63.toInt()), Spec("blender", "Bl", 0xFFD9651A.toInt()),
  Spec("illustrator", "Ai", 0xFFE8891C.toInt()), Spec("ai", "AI", 0xFF1F9D8F.toInt()))

private fun plain(h: String) = Html.fromHtml(h, Html.FROM_HTML_MODE_COMPACT).toString().replace("\uFFFC", "").trim()

class Post(val raw: JSONObject) {
  val id = raw.optInt("id")
  val title = plain(raw.optJSONObject("title")?.optString("rendered") ?: "")
  val link = raw.optString("link")
  val date = raw.optString("date").take(10)
  val body get() = plain((raw.optJSONObject("content")?.optString("rendered") ?: "").replace(Regex("(?s)<(script|style)[^>]*>.*?</\\1>"), ""))
  val image: String get() {
    val m = raw.optJSONObject("_embedded")?.optJSONArray("wp:featuredmedia")?.optJSONObject(0) ?: return ""
    val sizes = m.optJSONObject("media_details")?.optJSONObject("sizes")
    return sizes?.optJSONObject("medium_large")?.optString("source_url") ?: m.optString("source_url")
  }
}

class MainActivity : Activity() {
  private val pool = Executors.newFixedThreadPool(4)
  private val images = object : LruCache<String, Bitmap>(24 * 1024 * 1024) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
  private var cats = listOf<Cat>()
  private var tab = 0
  private val back = ArrayList<() -> Unit>()
  private var current: () -> Unit = {}
  private lateinit var content: LinearLayout
  private lateinit var scroll: ScrollView
  private lateinit var nav: LinearLayout

  // night by the phone clock, 18:00 to 06:00
  private val dark = Calendar.getInstance().get(Calendar.HOUR_OF_DAY).let { it >= 18 || it < 6 }
  private val bg = Color.parseColor(if (dark) "#1D202A" else "#EEF0F4")
  private val card = Color.parseColor(if (dark) "#282C3A" else "#FFFFFF")
  private val ink = Color.parseColor(if (dark) "#F2F3F7" else "#1F2430")
  private val soft = Color.parseColor(if (dark) "#A4A9B8" else "#6B7280")
  private val navy = Color.parseColor("#282C3A")
  private val yellow = Color.parseColor("#FFCC00")
  private val green = Color.parseColor("#047C4E")

  private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
  private fun shape(c: Int, r: Int = 18) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
  private val face by lazy { resources.getFont(R.font.vazir) }
  private fun text(t: String, size: Float, color: Int = ink, bold: Boolean = false) = TextView(this).apply {
    this.text = t; textSize = size; setTextColor(color); typeface = Typeface.create(face, if (bold) Typeface.BOLD else Typeface.NORMAL)
  }
  private fun box(vertical: Boolean = true) = LinearLayout(this).apply { orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
  private fun lp(w: Int = -1, h: Int = -2, top: Int = 0, side: Int = 0) = LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top); marginStart = dp(side); marginEnd = dp(side) }
  private fun button(t: String, fill: Int, fg: Int, f: () -> Unit) = text(t, 14f, fg, true).apply {
    gravity = Gravity.CENTER; background = shape(fill, 16); setPadding(dp(16), dp(12), dp(16), dp(12)); setOnClickListener { f() }
  }

  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    window.statusBarColor = navy; window.navigationBarColor = card
    val root = box().apply { layoutDirection = View.LAYOUT_DIRECTION_RTL; setBackgroundColor(bg) }
    val top = box(false).apply { setBackgroundColor(navy); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(12)) }
    top.addView(ImageView(this).apply { setImageResource(R.drawable.logo) }, lp(dp(42), dp(42)))
    top.addView(EditText(this).apply {
      hint = "جستجو در ویدیو پلاگین…"; textSize = 13f; typeface = face; setSingleLine(); setTextColor(Color.WHITE); setHintTextColor(0x99FFFFFF.toInt())
      background = shape(0x22FFFFFF, 22); setPadding(dp(16), dp(10), dp(16), dp(10)); imeOptions = EditorInfo.IME_ACTION_SEARCH
      setOnEditorActionListener { v, _, _ -> val q = v.text.toString().trim(); if (q.isNotEmpty()) open { list("نتایج «$q»", "&search=" + Uri.encode(q)) }; true }
    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
    content = box().apply { setPadding(0, 0, 0, dp(20)) }
    scroll = ScrollView(this).apply { addView(content) }
    nav = box(false).apply { setBackgroundColor(card) }
    root.addView(top); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f)); root.addView(nav)
    setContentView(root)
    select(0)
  }

  private fun select(i: Int) {
    tab = i; back.clear(); nav.removeAllViews()
    listOf("خانه", "دسته‌بندی‌ها", "نشان‌شده‌ها").forEachIndexed { n, t ->
      nav.addView(text(t, 12f, if (n == i) Color.BLACK else soft, n == i).apply {
        gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10)); if (n == i) background = shape(yellow, 20); setOnClickListener { select(n) }
      }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(8), dp(8), dp(8), dp(8)) })
    }
    show(when (i) { 0 -> ::home; 1 -> ::categories; else -> ::saved })
  }

  private fun show(page: () -> Unit) { current = page; content.removeAllViews(); scroll.scrollTo(0, 0); page() }
  private fun open(page: () -> Unit) { back.add(current); show(page) }

  @Deprecated("Deprecated in Java")
  override fun onBackPressed() {
    if (back.isNotEmpty()) show(back.removeAt(back.size - 1)) else if (tab != 0) select(0) else finish()
  }

  private fun get(path: String): JSONArray {
    val c = URL("$SITE/wp-json/wp/v2/$path").openConnection() as HttpURLConnection
    c.connectTimeout = 12000; c.readTimeout = 20000
    return JSONArray(c.inputStream.bufferedReader().use { it.readText() })
  }

  // loads in the background and fills `into`; offers a retry when the site cannot be reached
  private fun <T> load(into: LinearLayout, work: () -> T, done: (T) -> Unit) {
    val wait = ProgressBar(this)
    into.addView(wait, lp(top = 24))
    pool.execute {
      val r = runCatching(work)
      runOnUiThread {
        into.removeView(wait)
        r.onSuccess(done).onFailure { into.addView(button("اتصال برقرار نشد · تلاش دوباره", card, ink) { show(current) }, lp(top = 20, side = 16)) }
      }
    }
  }

  private fun posts(query: String) = get("posts?_embed=wp:featuredmedia$query").let { a -> (0 until a.length()).map { Post(a.getJSONObject(it)) } }

  private fun categoriesList(): List<Cat> {
    if (cats.isEmpty()) {
      val a = get("categories?per_page=100&orderby=count&order=desc&hide_empty=true&_fields=id,name,count,slug")
      cats = (0 until a.length()).map { val o = a.getJSONObject(it); Cat(o.getInt("id"), plain(o.getString("name")), o.getInt("count"), o.optString("slug")) }
    }
    return cats
  }

  private fun picture(url: String) = ImageView(this).apply {
    scaleType = ImageView.ScaleType.CENTER_CROP; background = shape(0x22808080, 14); clipToOutline = true
    if (url.isEmpty()) return@apply
    val hit = images.get(url)
    if (hit != null) setImageBitmap(hit) else pool.execute {
      runCatching {
        val bytes = URL(url).readBytes()
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        o.inSampleSize = maxOf(1, o.outWidth / 700); o.inJustDecodeBounds = false
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)!!
      }.onSuccess { images.put(url, it); runOnUiThread { setImageBitmap(it) } }
    }
  }

  private fun tile(p: Post) = box().apply {
    background = shape(card); setPadding(dp(8), dp(8), dp(8), dp(10))
    addView(picture(p.image), lp(h = dp(100)))
    addView(text(p.title, 12f, ink, true).apply { setLines(2); ellipsize = android.text.TextUtils.TruncateAt.END }, lp(top = 8))
    addView(text(p.date, 10f, soft), lp(top = 4))
    setOnClickListener { open { detail(p) } }
  }

  private fun grid(into: LinearLayout, list: List<Post>) = list.chunked(2).forEach { pair ->
    val row = box(false)
    pair.forEach { row.addView(tile(it), LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) }) }
    if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(5), 0, dp(5), 0) })
    into.addView(row, lp(side = 9))
  }

  private fun badge(c: Cat, size: Int) = text(SPECS.firstOrNull { it.slug == c.slug }?.abbr ?: c.name.take(1), if (size > 44) 16f else 13f, Color.WHITE, true).apply {
    gravity = Gravity.CENTER; background = shape(SPECS.firstOrNull { it.slug == c.slug }?.color ?: green, size / 3)
  }

  private fun heading(t: String, more: (() -> Unit)? = null, color: Int = yellow) {
    val row = box(false).apply { gravity = Gravity.CENTER_VERTICAL }
    row.addView(View(this).apply { background = shape(color, 3) }, LinearLayout.LayoutParams(dp(5), dp(20)).apply { marginEnd = dp(8) })
    row.addView(text(t, 16f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
    if (more != null) row.addView(text("مشاهده همه", 12f, green, true).apply { setPadding(dp(8), dp(8), dp(8), dp(8)); setOnClickListener { more() } })
    content.addView(row, lp(top = 16, side = 16))
  }

  private fun mains(all: List<Cat>) = SPECS.mapNotNull { sp -> all.firstOrNull { it.slug == sp.slug }?.let { it to sp.color } }

  // Myket-like home: a strip of the main software, then a sideways shelf for the newest posts and one for each category
  private fun home() {
    val holder = box(); content.addView(holder)
    load(holder, { categoriesList() }) { all ->
      val strip = box(false).apply { setPadding(dp(10), dp(14), dp(10), 0) }
      mains(all).forEach { (c, _) ->
        strip.addView(box().apply {
          gravity = Gravity.CENTER_HORIZONTAL
          addView(badge(c, 58), lp(dp(58), dp(58)))
          addView(text(c.name.take(14), 10f, soft).apply { maxLines = 1; gravity = Gravity.CENTER }, lp(top = 6))
          setOnClickListener { open { list(c.name, "&categories=${c.id}", color = SPECS.first { it.slug == c.slug }.color) } }
        }, lp(dp(74), side = 3))
      }
      content.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) })
      shelf("جدیدترین مطالب", "", yellow)
      mains(all).forEach { (c, col) -> shelf(c.name, "&categories=${c.id}", col) }
    }
  }

  private fun shelf(title: String, query: String, color: Int) {
    heading(title, { open { list(title, query, color = color) } }, color)
    val row = box(false).apply { setPadding(dp(10), dp(8), dp(10), 0) }
    content.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) })
    load(row, { posts("$query&per_page=8") }) { l -> l.forEach { row.addView(tile(it), lp(dp(170), side = 5)) } }
  }

  private fun list(title: String, query: String, asc: Boolean = false, color: Int = yellow) {
    heading(title, null, color)
    val chips = box(false)
    listOf("جدیدترین" to false, "قدیمی‌ترین" to true).forEach { (t, a) ->
      chips.addView(text(t, 12f, if (a == asc) Color.BLACK else soft, a == asc).apply {
        background = shape(if (a == asc) yellow else card, 16); setPadding(dp(14), dp(7), dp(14), dp(7)); setOnClickListener { if (a != asc) show { list(title, query, a, color) } }
      }, lp(side = 4))
    }
    content.addView(chips, lp(top = 10, side = 10))
    val holder = box(); content.addView(holder, lp(top = 8))
    fun page(n: Int) {
      load(holder, { posts("$query&orderby=date&order=${if (asc) "asc" else "desc"}&per_page=20&page=$n") }) { l ->
        grid(holder, l)
        if (n == 1 && l.isEmpty()) holder.addView(text("مطلبی پیدا نشد", 13f, soft).apply { gravity = Gravity.CENTER }, lp(top = 30))
        if (l.size == 20) {
          lateinit var more: View
          more = button("نمایش بیشتر", green, Color.WHITE) { holder.removeView(more); page(n + 1) }
          holder.addView(more, lp(top = 12, side = 16))
        }
      }
    }
    page(1)
  }

  private fun categories() {
    heading("دسته‌بندی‌ها")
    val holder = box(); content.addView(holder, lp(top = 8))
    load(holder, { categoriesList() }) { all ->
      val first = mains(all).map { it.first }
      (first + all.filter { c -> first.none { it.id == c.id } }).forEach { c ->
        val row = box(false).apply { background = shape(card); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(10), dp(16), dp(10)); setOnClickListener { open { list(c.name, "&categories=${c.id}", color = SPECS.firstOrNull { it.slug == c.slug }?.color ?: yellow) } } }
        row.addView(badge(c, 42), LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) })
        row.addView(text(c.name, 14f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text("${c.count}", 12f, soft).apply { setPadding(dp(10), dp(2), dp(10), dp(2)) })
        holder.addView(row, lp(top = 8, side = 14))
      }
    }
  }

  private val store get() = getSharedPreferences("saved", MODE_PRIVATE)

  private fun saved() {
    heading("نشان‌شده‌ها")
    val l = store.all.values.mapNotNull { runCatching { Post(JSONObject(it as String)) }.getOrNull() }.sortedByDescending { it.date }
    if (l.isEmpty()) content.addView(text("هنوز مطلبی را نشان نکرده‌اید", 13f, soft).apply { gravity = Gravity.CENTER }, lp(top = 40))
    grid(content, l)
  }

  private fun detail(p: Post) {
    content.addView(picture(p.image), lp(h = dp(210), top = 12, side = 14))
    content.addView(text(p.title, 17f, ink, true), lp(top = 14, side = 16))
    content.addView(text(p.date, 11f, soft), lp(top = 4, side = 16))
    content.addView(button("دریافت از سایت", green, Color.WHITE) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.link))) } }, lp(top = 14, side = 14))
    val row = box(false)
    val key = p.id.toString()
    fun label() = if (store.contains(key)) "حذف نشان" else "نشان کردن"
    lateinit var mark: TextView
    mark = button(label(), yellow, Color.BLACK) {
      if (store.contains(key)) store.edit().remove(key).apply() else store.edit().putString(key, p.raw.toString()).apply()
      mark.text = label()
    }
    row.addView(mark, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
    row.addView(button("اشتراک‌گذاری", card, ink) {
      startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, p.title + "\n" + p.link), "اشتراک"))
    }, LinearLayout.LayoutParams(0, -2, 1f))
    content.addView(row, lp(top = 8, side = 14))
    content.addView(text(p.body, 13f).apply { background = shape(card); setPadding(dp(16), dp(14), dp(16), dp(14)); setLineSpacing(0f, 1.3f) }, lp(top = 14, side = 14))
  }
}
