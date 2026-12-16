package ir.videoplugins.order
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager

object Actions {
  fun call(ctx: Context, phone: String) {
    ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  // opens the messaging app with the text ready, for phones that did not allow direct sending
  fun smsApp(ctx: Context, phone: String, text: String) {
    ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).putExtra("sms_body", text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  // sends from the first SIM slot; falls back to the default SIM
  fun sendSms(ctx: Context, phone: String, text: String) {
    var id: Int? = null
    try {
      val sm = ctx.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
      id = sm.getActiveSubscriptionInfoForSimSlotIndex(0)?.subscriptionId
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

  fun web(ctx: Context, url: String) {
    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }
}
