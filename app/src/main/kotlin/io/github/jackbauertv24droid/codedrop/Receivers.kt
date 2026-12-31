package io.github.jackbauertv24droid.codedrop

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Telephony
import java.util.concurrent.atomic.AtomicBoolean

/** Android hands every SMS to the default SMS app here. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val app = ctx.app
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)?.filterNotNull().orEmpty()
        if (parts.isEmpty()) return
        val sender = parts[0].displayOriginatingAddress ?: ""
        val text = parts.joinToString("") { it.displayMessageBody ?: "" }
        val sim = Phone.simName(ctx, app.config, intent)
        val now = System.currentTimeMillis()
        try {
            // Saved before anything else: from here on it cannot be lost.
            val id = app.store.addSms(sender, text, sim, now)
            app.reports.log("#$id received")
        } catch (e: Exception) {
            // Storage full or broken: a direct attempt is all that is left.
            finishLater(ctx) {
                Note.sms(sender, text, "${app.config.name} \u00B7 $sim \u00B7 ${Reports.shortTime(now)}").forEach(app.bark::send)
                app.reports.problem(Problem.NOT_SAVED, "An SMS could not be saved on the phone: ${Reports.describe(e)}")
            }
            return
        }
        Jobs.send(ctx, 20_000) // in case the attempt below is cut short
        finishLater(ctx) { Jobs.sendNow(ctx) }
    }
}

/** Picture messages are not supported; the owner is told that one arrived. */
class MmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        finishLater(ctx) {
            ctx.app.reports.problem(Problem.PICTURE_MESSAGE, "A picture message (MMS) arrived; it cannot be forwarded")
            Jobs.sendNow(ctx)
        }
    }
}

/** After a restart of the phone or an update of the app. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val what = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> "Phone restarted"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "App updated"
            else -> return
        }
        Jobs.upkeep(ctx)
        finishLater(ctx) {
            ctx.app.reports.started(what)
            Jobs.sendNow(ctx)
        }
    }
}

/** Runs [work] in the background while Android waits, for at most the time it allows a receiver. */
private fun BroadcastReceiver.finishLater(ctx: Context, work: () -> Unit) {
    val pending: BroadcastReceiver.PendingResult? = goAsync()
    val finished = AtomicBoolean()
    val finish = { if (finished.compareAndSet(false, true)) pending?.finish() }
    val awake = ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "codedrop:receive")
    awake.acquire(60_000)
    Handler(Looper.getMainLooper()).postDelayed({ finish() }, 8_000)
    ctx.app.background {
        try {
            work()
        } finally {
            finish()
            if (awake.isHeld) awake.release()
        }
    }
}

/** Required of a default SMS app. This app never sends, so it only closes itself. */
class NoSendActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        finish()
    }
}

/** Required of a default SMS app. This app never sends, so it only stops itself. */
class NoSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
