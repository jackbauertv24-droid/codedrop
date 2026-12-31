package io.github.jackbauertv24droid.codedrop

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Telephony
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/** What the app needs to know about the phone it runs on. */
object Phone {
    /** The older question also wants the app to be allowed to send SMS; Android 16 then says no to this app, which never sends. */
    fun isDefaultSmsApp(ctx: Context) =
        if (Build.VERSION.SDK_INT >= 29) ctx.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_SMS)
        else Telephony.Sms.getDefaultSmsPackage(ctx) == ctx.packageName

    fun canReadSims(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    fun runsFreely(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    /** The SIMs in the phone; empty if Android does not say. */
    @SuppressLint("MissingPermission") // checked by canReadSims
    fun sims(ctx: Context): List<SubscriptionInfo> {
        if (!canReadSims(ctx)) return emptyList()
        return runCatching { ctx.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList }.getOrNull().orEmpty()
    }

    /** "SIM 2 (label)", as well as it can be told. */
    fun simName(ctx: Context, config: Config, intent: Intent): String {
        val sub = listOf("android.telephony.extra.SUBSCRIPTION_INDEX", "subscription").map { intent.getIntExtra(it, -1) }.firstOrNull { it >= 0 } ?: return "SIM"
        val info = sims(ctx).firstOrNull { it.subscriptionId == sub }
        val slot = info?.simSlotIndex ?: listOf("android.telephony.extra.SLOT_INDEX", "slot").map { intent.getIntExtra(it, -1) }.firstOrNull { it >= 0 }
        val label = config.simLabel(sub).ifBlank { info?.carrierName?.toString().orEmpty() }
        return "SIM" + (if (slot != null) " ${slot + 1}" else "") + (if (label.isNotBlank()) " ($label)" else "")
    }

    @Suppress("DEPRECATION")
    private fun slots(ctx: Context): List<Int> {
        val tm = ctx.getSystemService(TelephonyManager::class.java)
        val n = if (Build.VERSION.SDK_INT >= 30) tm.activeModemCount else tm.phoneCount
        return (0 until n).map { tm.getSimState(it) }
    }

    fun anySimReady(ctx: Context) = TelephonyManager.SIM_STATE_READY in slots(ctx)

    fun simStates(ctx: Context) = slots(ctx).withIndex().joinToString(", ") { (i, s) ->
        "SIM ${i + 1} " + when (s) {
            TelephonyManager.SIM_STATE_READY -> "ready"
            TelephonyManager.SIM_STATE_ABSENT -> "none"
            TelephonyManager.SIM_STATE_PIN_REQUIRED, TelephonyManager.SIM_STATE_PUK_REQUIRED -> "locked by a PIN"
            else -> "not ready"
        }
    }.ifEmpty { "no SIM slot" }

    fun connection(ctx: Context): String {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "offline"
        return when {
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
            else -> "online"
        }
    }

    private fun battery(ctx: Context): String {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return "battery unknown"
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return "battery $level%" + if (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) " charging" else " not charging"
    }

    fun summary(ctx: Context) = listOf("Android ${Build.VERSION.RELEASE}", Build.MODEL ?: "?", simStates(ctx), connection(ctx), battery(ctx)).joinToString(" \u00B7 ")
}
