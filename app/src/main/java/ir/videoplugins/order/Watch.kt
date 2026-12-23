package ir.videoplugins.order
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import java.util.concurrent.TimeUnit

object Notifier {
  const val ORDERS = "orders_v2"
  const val FOLLOW = "follow"
  private var logo: Bitmap? = null

  fun channels(ctx: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val m = ctx.getSystemService(NotificationManager::class.java)
    m.deleteNotificationChannel("orders"); m.deleteNotificationChannel("watch")
    m.createNotificationChannel(NotificationChannel(FOLLOW, "پیام‌های خودکار", NotificationManager.IMPORTANCE_LOW))
    m.createNotificationChannel(NotificationChannel(ORDERS, "سفارش‌ها", NotificationManager.IMPORTANCE_HIGH).apply {
      enableVibration(true); vibrationPattern = longArrayOf(0, 180, 90, 180); setShowBadge(true)
    })
  }

  private fun logo(ctx: Context): Bitmap? {
    if (logo == null) logo = try { Bitmap.createScaledBitmap(BitmapFactory.decodeResource(ctx.resources, R.drawable.logo), 192, 192, true) } catch (e: Exception) { null }
    return logo
  }

  // quiet note that an automatic message was sent
  fun info(ctx: Context, id: Int, title: String, text: String) {
    channels(ctx)
    val n = NotificationCompat.Builder(ctx, FOLLOW).setSmallIcon(R.drawable.ic_stat).setLargeIcon(logo(ctx)).setColor(0xFFFFCC00.toInt()).setContentTitle(title).setContentText(text)
      .setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_LOW).build()
    try { ctx.getSystemService(NotificationManager::class.java).notify(id, n) } catch (e: SecurityException) { }
  }

  // yellow VP tile as the large icon, white mark in the status bar; call and message buttons when the phone number is known
  fun show(ctx: Context, id: Int, title: String, text: String, o: Order? = null) {
    channels(ctx)
    val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val b = NotificationCompat.Builder(ctx, ORDERS).setSmallIcon(R.drawable.ic_stat).setLargeIcon(logo(ctx)).setColor(0xFFFFCC00.toInt())
      .setContentTitle(title).setContentText(text.lines().first()).setStyle(NotificationCompat.BigTextStyle().bigText(text).setSummaryText("VP Order"))
      .setCategory(NotificationCompat.CATEGORY_MESSAGE).setAutoCancel(true).setContentIntent(open).setWhen(System.currentTimeMillis()).setShowWhen(true)
      .setPriority(NotificationCompat.PRIORITY_HIGH).setDefaults(NotificationCompat.DEFAULT_ALL)
    if (o != null && o.phone.isNotEmpty()) {
      val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
      val call = PendingIntent.getActivity(ctx, id * 3 + 1, Intent(Intent.ACTION_DIAL, Uri.parse("tel:${o.phone}")), flags)
      val body = Templates.forOrder(ctx, o)
      val sms = PendingIntent.getActivity(ctx, id * 3 + 2, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${o.phone}")).putExtra("sms_body", body), flags)
      b.addAction(R.drawable.i_phone, "تماس", call).addAction(R.drawable.i_sms, "پیام", sms)
    }
    try { ctx.getSystemService(NotificationManager::class.java).notify(id, b.build()) } catch (e: SecurityException) { }
  }
}

object Checker {
  // looks at the latest orders and notifies about anything new since the last look
  @Synchronized
  fun run(ctx: Context, notify: Boolean = true, quick: Boolean = false): List<Order>? {
    val s = Store(ctx); if (s.token == null) return null
    val list = Site.orders(ctx, quick)
    val known = s.known()
    if (notify && s.baselined) for (o in list.reversed()) {
      val old = known[o.id]
      val product = o.items.firstOrNull().orEmpty()
      if (old == null) Notifier.show(ctx, o.id, "سفارش جدید #${o.number}", "${o.name} · ${o.amount}\n" + (if (product.isNotEmpty()) "$product\n" else "") + o.label, o)
      else if (old != o.status()) Notifier.show(ctx, o.id, "سفارش #${o.number}: ${o.label}", "${o.name} · ${o.amount}" + (if (product.isNotEmpty()) "\n$product" else ""), o)
    }
    for (o in list) known[o.id] = o.status()
    s.saveKnown(known); s.baselined = true; s.saveOrders(list)
    try { AutoFollow.run(ctx, list) } catch (e: Exception) { }
    try { Thanks.run(ctx, list) } catch (e: Exception) { }
    return list
  }
}

// Sends the follow-up SMS to a customer whose order is still unfinished after the waiting time.
// It stays silent when the customer paid (see FollowRule), when the customer was already messaged,
// or when the number got an automatic message in the last 6 hours.
object AutoFollow {
  fun run(ctx: Context, list: List<Order>) {
    val s = Store(ctx); if (!s.auto) return
    val now = System.currentTimeMillis(); val wait = s.autoDelay * 60_000L
    var nextDue: Long? = null
    for (o in list.sortedBy { it.created }) {
      if (!o.unfinished || o.phone.isEmpty() || s.contacted(o.id)) continue
      if (o.created < s.autoSince || now - o.created > 3 * 3_600_000L) continue            // only fresh orders, never a backlog
      if (FollowRule.skip(o, list)) continue                                              // they paid, or tried again later
      if (list.any { it.sameCustomer(o) && s.contacted(it.id) && o.created - it.created < 3 * 3_600_000L }) continue   // already followed up
      val due = o.created + wait
      if (now < due) { nextDue = minOf(nextDue ?: due, due); continue }
      if (now - s.lastAuto(FollowRule.phoneKey(o.phone)) < 6 * 3_600_000L || s.autoToday() >= 30) continue
      try {
        val text = Templates.forOrder(ctx, o)
        Actions.sendSms(ctx, o.phone, text, s.sim)
        s.markContacted(o.id); s.markAuto(FollowRule.phoneKey(o.phone))
        s.addAutoLog(dayLabel(now) + " " + timeOf(now) + " · " + o.name.ifEmpty { "مشتری" } + " · " + o.phone.fa() + " · سفارش " + o.number.fa())
        Notifier.info(ctx, o.id + 700000, "پیام پیگیری ارسال شد", "${o.name.ifEmpty { "مشتری" }} · سفارش #${o.number.fa()}")
      } catch (e: Exception) { }
    }
    nextDue?.let { Alarms.scheduleAt(ctx, it + 3000L) }
  }
}

// Sends the thank-you SMS once for each order that gets paid after the switch was turned on.
// A customer with several orders in a few minutes gets one message, and a few messages go out per check with a pause between them.
object Thanks {
  fun run(ctx: Context, list: List<Order>) {
    val s = Store(ctx); if (!s.thanks) return
    if (!s.thanksBase) { list.filter { it.done }.forEach { s.markThanked(it.id) }; s.thanksBase = true; return }
    val now = System.currentTimeMillis(); var sent = 0
    for (o in list.sortedBy { it.created }) {
      if (!o.done || s.thanked(o.id)) continue
      val key = FollowRule.phoneKey(o.phone)
      if (key.isEmpty() || o.total <= 0.0 || now - o.created > 24 * 3_600_000L) { s.markThanked(o.id); continue }   // no number, a free order, or an old one
      if (now - s.lastThanks(key) < 10 * 60_000L) { s.markThanked(o.id); continue }                              // same customer just thanked
      if (sent >= 3 || s.thanksToday() >= 40) break
      s.markThanked(o.id)   // marked first, so a crash can never send it twice
      try {
        Actions.sendSms(ctx, o.phone, Store.THANKS_SMS, s.sim)
        s.markThanks(key); sent++
        s.addAutoLog("تشکر · " + dayLabel(now) + " " + timeOf(now) + " · " + o.name.ifEmpty { "مشتری" } + " · " + o.phone.fa() + " · سفارش " + o.number.fa())
        Thread.sleep(2500)
      } catch (e: Exception) { }
    }
  }
}

// a chain of exact alarms: each one sets the next, then looks at the site for a few seconds
object Alarms {
  const val ACTION = "ir.videoplugins.order.CHECK"
  const val FOLLOW = "ir.videoplugins.order.FOLLOW"

  private fun intent(ctx: Context) = PendingIntent.getBroadcast(ctx, 11, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

  fun schedule(ctx: Context) {
    val s = Store(ctx); if (s.token == null) return
    val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val at = System.currentTimeMillis() + s.every.coerceAtLeast(1) * 60_000L
    val pi = intent(ctx)
    try {
      if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
      else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    } catch (e: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
  }

  // one extra alarm exactly when the next unfinished order reaches its waiting time
  fun scheduleAt(ctx: Context, at: Long) {
    val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val pi = PendingIntent.getBroadcast(ctx, 12, Intent(ctx, AlarmReceiver::class.java).setAction(FOLLOW), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    try {
      if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
      else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    } catch (e: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
  }

  fun cancel(ctx: Context) { (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(intent(ctx)) }
}

class AlarmReceiver : BroadcastReceiver() {
  override fun onReceive(c: Context, i: Intent) {
    if (i.action != Alarms.FOLLOW) Alarms.schedule(c)   // the regular chain continues first, so it never breaks
    if (Store(c).token == null) return
    val pending = goAsync()
    Thread {
      try { Checker.run(c, quick = true) }
      catch (e: Api.Fail) { if (e.code == 401) { Store(c).token = null; Notifier.show(c, 1, "VP Order", "نشست ورود تمام شد؛ دوباره وارد شوید") } }
      catch (e: Exception) { }
      finally { pending.finish() }
    }.start()
  }
}

// restarts the chain after a reboot or an update
class BootReceiver : BroadcastReceiver() {
  override fun onReceive(c: Context, i: Intent) { if (Store(c).token != null) { PollWorker.schedule(c); Alarms.schedule(c) } }
}

// slow backup (every 15 minutes) that also brings the alarm chain back if the phone dropped it
class PollWorker(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
  override fun doWork(): Result {
    val c = applicationContext
    try { Checker.run(c) } catch (e: Api.Fail) { if (e.code == 401) Store(c).token = null } catch (e: Exception) { }
    Alarms.schedule(c)
    return Result.success()
  }
  companion object {
    fun schedule(ctx: Context) {
      val req = PeriodicWorkRequestBuilder<PollWorker>(15, TimeUnit.MINUTES).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
      WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("poll", ExistingPeriodicWorkPolicy.KEEP, req)
    }
  }
}
