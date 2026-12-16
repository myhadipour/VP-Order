package ir.videoplugins.order
import android.content.Context
import android.graphics.Color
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
  val bg = k(if (dark) "#0E0E10" else "#F5F6F8")
  val card = k(if (dark) "#1A1A1E" else "#FFFFFF")
  val text = k(if (dark) "#F3F4F6" else "#1F2937")
  val sub = k(if (dark) "#9CA3AF" else "#6B7280")
  val line = k(if (dark) "#2A2A30" else "#E5E7EB")
  val field = k(if (dark) "#242429" else "#F3F4F6")
  val accent = k("#FFCC00")
  val onAccent = k("#1A1A1A")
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

fun money(o: Order): String {
  val cur = when (o.currency.uppercase()) { "IRR" -> "ریال"; "IRT" -> "تومان"; "USD" -> "$"; else -> o.currency }
  return (String.format(Locale.US, "%,.0f", o.total) + " " + cur).fa()
}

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
