package ir.videoplugins.order
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.work.*
import java.util.concurrent.TimeUnit

object Notifier {
  const val ORDERS = "orders_v2"
  const val WATCH = "watch"
  private var logo: Bitmap? = null

  fun channels(ctx: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val m = ctx.getSystemService(NotificationManager::class.java)
    m.deleteNotificationChannel("orders")
    m.createNotificationChannel(NotificationChannel(ORDERS, "سفارش‌ها", NotificationManager.IMPORTANCE_HIGH).apply {
      enableVibration(true); vibrationPattern = longArrayOf(0, 180, 90, 180); setShowBadge(true)
    })
    m.createNotificationChannel(NotificationChannel(WATCH, "بررسی لحظه‌ای", NotificationManager.IMPORTANCE_MIN))
  }

  private fun logo(ctx: Context): Bitmap? {
    if (logo == null) logo = try { Bitmap.createScaledBitmap(BitmapFactory.decodeResource(ctx.resources, R.drawable.logo), 192, 192, true) } catch (e: Exception) { null }
    return logo
  }

  // yellow VP tile as the large icon, white VP mark in the status bar, brand yellow as the accent colour
  fun show(ctx: Context, id: Int, title: String, text: String) {
    channels(ctx)
    val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val n = NotificationCompat.Builder(ctx, ORDERS).setSmallIcon(R.drawable.ic_stat).setLargeIcon(logo(ctx)).setColor(0xFFFFCC00.toInt())
      .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text).setSummaryText("VP Order"))
      .setCategory(NotificationCompat.CATEGORY_MESSAGE).setAutoCancel(true).setContentIntent(open).setWhen(System.currentTimeMillis()).setShowWhen(true)
      .setPriority(NotificationCompat.PRIORITY_HIGH).setDefaults(NotificationCompat.DEFAULT_ALL).build()
    try { ctx.getSystemService(NotificationManager::class.java).notify(id, n) } catch (e: SecurityException) { }
  }
}

object Checker {
  // fetches the latest orders; compares with what was seen before and notifies about new orders and status changes
  @Synchronized
  fun run(ctx: Context, notify: Boolean = true): List<Order>? {
    val s = Store(ctx); if (s.token == null) return null
    val list = Site.orders(ctx)
    val known = s.known()
    if (notify && s.baselined) for (o in list.reversed()) {
      val old = known[o.id]
      if (old == null) Notifier.show(ctx, o.id, "سفارش جدید #${o.number}", "${o.name} · ${o.amount}\n${o.label}")
      else if (old != o.status()) Notifier.show(ctx, o.id, "سفارش #${o.number}: ${o.label}", "${o.name} · ${o.amount}")
    }
    for (o in list) known[o.id] = o.status()
    s.saveKnown(known); s.baselined = true; s.saveOrders(list)
    return list
  }
}

class PollWorker(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
  override fun doWork(): Result {
    val c = applicationContext
    try { Checker.run(c) } catch (e: Api.Fail) { if (e.code == 401) Store(c).token = null } catch (e: Exception) { }
    // watchdog: bring the instant watcher back if the phone stopped it
    if (Store(c).watch && Store(c).token != null && !WatchService.running) try { WatchService.set(c, true) } catch (e: Exception) { }
    return Result.success()
  }
  companion object {
    fun schedule(ctx: Context) {
      val req = PeriodicWorkRequestBuilder<PollWorker>(15, TimeUnit.MINUTES).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
      WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("poll", ExistingPeriodicWorkPolicy.KEEP, req)
    }
  }
}

// checks the site every few seconds; keeps the CPU awake so a locked screen does not delay the alert
class WatchService : Service() {
  @Volatile private var alive = false
  private var lock: PowerManager.WakeLock? = null
  override fun onBind(i: Intent?): IBinder? = null

  override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
    Notifier.channels(this)
    val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val n = NotificationCompat.Builder(this, Notifier.WATCH).setSmallIcon(R.drawable.ic_stat).setContentTitle("VP Order")
      .setContentText("سفارش‌های سایت زیر نظر است").setContentIntent(open).setOngoing(true).build()
    if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(7, n)
    if (!alive) {
      alive = true; running = true
      lock = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vporder:watch").apply { setReferenceCounted(false); acquire() }
      Thread {
        while (alive) {
          val t0 = SystemClock.elapsedRealtime()
          try { Checker.run(applicationContext) }
          catch (e: Api.Fail) {
            if (e.code == 401) {
              Store(applicationContext).token = null
              Notifier.show(applicationContext, 1, "VP Order", "نشست ورود به سایت تمام شد؛ دوباره وارد شوید"); break
            }
          } catch (e: Exception) { }
          val wait = Store(applicationContext).every * 1000L - (SystemClock.elapsedRealtime() - t0)
          try { Thread.sleep(wait.coerceAtLeast(2000)) } catch (e: InterruptedException) { break }
        }
        running = false
      }.start()
    }
    return START_STICKY
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    // swiping the app away must not stop the watcher: ask to be started again in a second
    try {
      val again = PendingIntent.getService(this, 1, Intent(this, WatchService::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
      (getSystemService(ALARM_SERVICE) as AlarmManager).set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 1000, again)
    } catch (e: Exception) { }
    super.onTaskRemoved(rootIntent)
  }

  override fun onDestroy() { alive = false; running = false; lock?.let { if (it.isHeld) it.release() }; super.onDestroy() }

  companion object {
    @Volatile var running = false
    fun set(ctx: Context, on: Boolean) {
      val i = Intent(ctx, WatchService::class.java)
      if (on) { if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i) } else ctx.stopService(i)
    }
  }
}

class BootReceiver : BroadcastReceiver() {
  override fun onReceive(c: Context, i: Intent) {
    val s = Store(c)
    if (s.token != null) { PollWorker.schedule(c); if (s.watch) try { WatchService.set(c, true) } catch (e: Exception) { } }
  }
}
