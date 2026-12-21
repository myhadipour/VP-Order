package ir.videoplugins.order
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import java.util.Calendar
import java.util.Locale

class Palette(val dark: Boolean) {
  private fun k(s: String) = Color.parseColor(s)
  val bg = k(if (dark) "#1D202A" else "#EEF0F4")
  val card = k(if (dark) "#282C3A" else "#FFFFFF")
  val text = k(if (dark) "#F3F4F6" else "#1F2937")
  val sub = k(if (dark) "#9CA3AF" else "#6B7280")
  val line = k(if (dark) "#3A3F50" else "#E3E6EC")
  val field = k(if (dark) "#333849" else "#F1F3F7")
  val accent = k("#FFCC00")
  val onAccent = k("#1A1A1A")
  val navy = k("#282C3A")
  val green = k("#047C4E")
  val red = k(if (dark) "#F87171" else "#B91C1C")
  fun chip(kind: String): Pair<Int, Int> = when (kind) {   // text color, background
    "ok" -> k(if (dark) "#4ADE80" else "#15803D") to k(if (dark) "#12301E" else "#DCFCE7")
    "info" -> k(if (dark) "#60A5FA" else "#1D4ED8") to k(if (dark) "#12233F" else "#DBEAFE")
    "muted" -> k(if (dark) "#9CA3AF" else "#6B7280") to k(if (dark) "#26262B" else "#F3F4F6")
    else -> k(if (dark) "#F87171" else "#B91C1C") to k(if (dark) "#3A1414" else "#FEE2E2")
  }
}

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

private var face: Typeface? = null
fun Context.font(): Typeface? { if (face == null) face = ResourcesCompat.getFont(this, R.font.vazir); return face }

fun Context.tv(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
  text = t; textSize = size; setTextColor(color); typeface = if (bold) Typeface.create(font(), Typeface.BOLD) else font()
}

fun Context.pill(color: Int, r: Int = 14, stroke: Int = 0, sc: Int = 0) = GradientDrawable().apply {
  setColor(color); cornerRadius = dp(r).toFloat(); if (stroke > 0) setStroke(dp(stroke), sc)
}

fun Context.iconBtn(res: Int, tint: Int, bg: Int, size: Int = 40, f: () -> Unit) = ImageButton(this).apply {
  setImageResource(res); setColorFilter(tint); background = pill(bg, size / 2); setOnClickListener { f() }
}

fun Context.btn(t: String, fill: Int, fg: Int, icon: Int = 0, stroke: Int = 0, sc: Int = 0, f: () -> Unit) = Button(this).apply {
  text = t; isAllCaps = false; textSize = 13f; setTextColor(fg); typeface = font(); stateListAnimator = null
  background = pill(fill, 14, stroke, sc); setOnClickListener { f() }
  if (icon != 0) { setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0); compoundDrawablePadding = dp(6); compoundDrawablesRelative[0]?.mutate()?.setTint(fg) }
}

fun String.fa() = map { if (it in '0'..'9') '۰' + (it - '0') else if (it == ',') '٬' else it }.joinToString("")

fun money(o: Order): String = o.amount.fa()

private fun jalali(gy: Int, gm: Int, gd: Int): Triple<Int, Int, Int> {
  val g = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
  val gy2 = if (gm > 2) gy + 1 else gy
  var days = 355666 + 365 * gy + (gy2 + 3) / 4 - (gy2 + 99) / 100 + (gy2 + 399) / 400 + gd + g[gm - 1]
  var jy = -1595 + 33 * (days / 12053); days %= 12053
  jy += 4 * (days / 1461); days %= 1461
  if (days > 365) { jy += (days - 1) / 365; days = (days - 1) % 365 }
  return if (days < 186) Triple(jy, 1 + days / 31, 1 + days % 31) else Triple(jy, 7 + (days - 186) / 30, 1 + (days - 186) % 30)
}

fun fmtDate(ms: Long): String {
  if (ms <= 0) return ""
  val d = Calendar.getInstance().apply { timeInMillis = ms }; val now = Calendar.getInstance()
  val time = String.format(Locale.US, "%02d:%02d", d.get(Calendar.HOUR_OF_DAY), d.get(Calendar.MINUTE))
  val days = ((now.timeInMillis - ms) / 86_400_000).toInt()
  val sameDay = now.get(Calendar.DAY_OF_YEAR) == d.get(Calendar.DAY_OF_YEAR) && now.get(Calendar.YEAR) == d.get(Calendar.YEAR)
  if (sameDay) return "امروز، $time".fa()
  if (days <= 1 && now.get(Calendar.DAY_OF_YEAR) - d.get(Calendar.DAY_OF_YEAR) == 1) return "دیروز، $time".fa()
  val j = jalali(d.get(Calendar.YEAR), d.get(Calendar.MONTH) + 1, d.get(Calendar.DAY_OF_MONTH))
  return String.format(Locale.US, "%d/%02d/%02d  %s", j.first, j.second, j.third, time).fa()
}

private val months = arrayOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")

fun midnight(ms: Long): Long = Calendar.getInstance().apply {
  timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

fun daysAgo(ms: Long): Int = ((midnight(System.currentTimeMillis()) - midnight(ms)) / 86_400_000L).toInt()

fun dayLabel(ms: Long): String {
  if (ms <= 0) return ""
  return when (val d = daysAgo(ms)) {
    0 -> "امروز"
    1 -> "دیروز"
    else -> { val c = Calendar.getInstance().apply { timeInMillis = ms }; val j = jalali(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH)); "${j.third} ${months[j.second - 1]}".fa() }
  }
}

fun timeOf(ms: Long): String {
  val c = Calendar.getInstance().apply { timeInMillis = ms }
  return String.format(Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)).fa()
}

fun weekLetter(ms: Long): String = when (Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.DAY_OF_WEEK)) {
  Calendar.SATURDAY -> "ش"; Calendar.SUNDAY -> "ی"; Calendar.MONDAY -> "د"; Calendar.TUESDAY -> "س"; Calendar.WEDNESDAY -> "چ"; Calendar.THURSDAY -> "پ"; else -> "ج"
}

fun moneyText(v: Double, cur: String) = (String.format(Locale.US, "%,.0f", v) + " " + Order.curLabel(cur)).fa()
fun en(s: String) = s.map { if (it in '۰'..'۹') '0' + (it - '۰') else if (it in '٠'..'٩') '0' + (it - '٠') else it }.joinToString("").lowercase()

// seven bars, oldest on the right (reading direction), today in the brand colour
class WeekChart(c: Context, private val v: DoubleArray, private val labels: List<String>, private val bar: Int, private val dim: Int, private val ink: Int) : View(c) {
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
  override fun onDraw(cv: Canvas) {
    val d = resources.displayMetrics.density
    val w = width.toFloat(); val h = height.toFloat(); val n = v.size
    val max = (v.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
    val chartH = h - 26 * d; val slot = w / n; val bw = slot * 0.46f
    paint.typeface = context.font(); paint.textSize = 10f * d; paint.textAlign = Paint.Align.CENTER
    for (i in 0 until n) {
      val cx = w - slot * (i + 0.5f)
      val bh = maxOf(4 * d, (chartH * v[i] / max).toFloat())
      paint.color = if (i == 0) bar else dim
      cv.drawRoundRect(RectF(cx - bw / 2, chartH - bh + 6 * d, cx + bw / 2, chartH + 6 * d), 6 * d, 6 * d, paint)
      paint.color = ink; cv.drawText(labels[i], cx, h - 4 * d, paint)
    }
  }
}

// by the phone clock: night from 18:00 until 06:00
fun isNight(ctx: Context, mode: Int): Boolean = when (mode) {
  1 -> false; 2 -> true; 3 -> ctx.resources.configuration.uiMode and 48 == 32
  else -> Calendar.getInstance().get(Calendar.HOUR_OF_DAY).let { it >= 18 || it < 6 }
}
