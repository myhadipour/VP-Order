package ir.videoplugins.order
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.work.*
import java.util.concurrent.TimeUnit

object Notifier {
  const val ORDERS = "orders"
  const val WATCH = "watch"

  fun channels(ctx: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val m = ctx.getSystemService(NotificationManager::class.java)
    m.createNotificationChannel(NotificationChannel(ORDERS, "سفارش‌ها", NotificationManager.IMPORTANCE_HIGH))
    m.createNotificationChannel(NotificationChannel(WATCH, "بررسی لحظه‌ای", NotificationManager.IMPORTANCE_MIN))
  }

  fun show(ctx: Context, id: Int, title: String, text: String) {
    channels(ctx)
    val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val n = NotificationCompat.Builder(ctx, ORDERS).setSmallIcon(R.drawable.i_bell).setContentTitle(title).setContentText(text)
      .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(open).setPriority(NotificationCompat.PRIORITY_HIGH).build()
    try { ctx.getSystemService(NotificationManager::class.java).notify(id, n) } catch (e: SecurityException) { }
  }
}

object Checker {
  // fetches the latest orders; compares with what was seen before and notifies about new orders and status changes
  @Synchronized
  fun run(ctx: Context, notify: Boolean = true): List<Order>? {
    val s = Store(ctx); val t = s.token ?: return null
    val list = Api.orders(s.base, t, 50)
    val known = s.known()
    if (notify && s.baselined) for (o in list.reversed()) {
      val old = known[o.id]
      if (old == null) Notifier.show(ctx, o.id, "سفارش جدید #${o.number}", "${o.name} · ${money(o)} · ${o.label}")
      else if (old != o.status) Notifier.show(ctx, o.id, "سفارش #${o.number}: ${o.label}", "${o.name} · ${money(o)}")
    }
    for (o in list) known[o.id] = o.status
    s.saveKnown(known); s.baselined = true
    return list
  }
}

class PollWorker(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
  override fun doWork(): Result {
    try { Checker.run(applicationContext) } catch (e: Api.Fail) { if (e.code == 401) Store(applicationContext).token = null } catch (e: Exception) { }
    return Result.success()
  }
  companion object {
    fun schedule(ctx: Context) {
      val req = PeriodicWorkRequestBuilder<PollWorker>(15, TimeUnit.MINUTES).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
      WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("poll", ExistingPeriodicWorkPolicy.KEEP, req)
    }
  }
}

// keeps checking about every 45 seconds while "instant alerts" is on
class WatchService : Service() {
  @Volatile private var alive = false
  override fun onBind(i: Intent?): IBinder? = null

  override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
    Notifier.channels(this)
    val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val n = NotificationCompat.Builder(this, Notifier.WATCH).setSmallIcon(R.drawable.i_bell).setContentTitle("VP Order")
      .setContentText("در حال بررسی سفارش‌های سایت").setContentIntent(open).setOngoing(true).build()
    if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(7, n)
    if (!alive) {
      alive = true
      Thread {
        while (alive) {
          try { Checker.run(applicationContext) } catch (e: Api.Fail) { if (e.code == 401) { Store(applicationContext).token = null; break } } catch (e: Exception) { }
          try { Thread.sleep(45_000) } catch (e: InterruptedException) { break }
        }
      }.start()
    }
    return START_STICKY
  }

  override fun onDestroy() { alive = false; super.onDestroy() }

  companion object {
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
