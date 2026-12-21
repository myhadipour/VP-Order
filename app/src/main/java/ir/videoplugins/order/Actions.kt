package ir.videoplugins.order
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import java.net.URLEncoder

object Actions {
  fun call(ctx: Context, phone: String) {
    ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  // opens the messaging app with the text ready, for phones that did not allow direct sending
  fun smsApp(ctx: Context, phone: String, text: String) {
    ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).putExtra("sms_body", text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  // sends from the chosen SIM slot (0 = first); falls back to the default SIM when that slot is empty
  fun sendSms(ctx: Context, phone: String, text: String, slot: Int = 0) {
    var id: Int? = null
    try {
      val sm = ctx.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
      id = sm.getActiveSubscriptionInfoForSimSlotIndex(slot)?.subscriptionId
    } catch (e: SecurityException) { }
    val mgr: SmsManager = if (Build.VERSION.SDK_INT >= 31) {
      val base = ctx.getSystemService(SmsManager::class.java)
      if (id != null) base.createForSubscriptionId(id) else base
    } else {
      @Suppress("DEPRECATION")
      if (id != null) SmsManager.getSmsManagerForSubscriptionId(id) else SmsManager.getDefault()
    }
    mgr.sendMultipartTextMessage(phone, null, mgr.divideMessage(text), null, null)
  }

  fun whatsapp(ctx: Context, phone: String, text: String) {
    val intl = if (phone.startsWith("0")) "98" + phone.substring(1) else phone.removePrefix("+")
    web(ctx, "https://wa.me/$intl?text=" + URLEncoder.encode(text, "UTF-8"))
  }

  fun email(ctx: Context, to: String, subject: String, text: String) {
    ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$to")).putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  fun web(ctx: Context, url: String) {
    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }
}
