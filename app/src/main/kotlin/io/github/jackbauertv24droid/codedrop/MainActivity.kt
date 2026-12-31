package io.github.jackbauertv24droid.codedrop

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.provider.Telephony
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The only screen: status, settings, test, log. */
@SuppressLint("SetTextI18n") // English only
class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var status: LinearLayout
    private lateinit var log: LinearLayout
    private lateinit var simNames: LinearLayout
    private val fields = linkedMapOf<String, EditText>()
    private var askedToBeDefault = false
    private var shown = ""
    private val refresh = object : Runnable {
        override fun run() {
            showStatus()
            ui.postDelayed(this, 3000)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        actionBar?.hide()
        askedToBeDefault = state?.getBoolean("asked") ?: false
        val page = column().apply { setPadding(dp(20), dp(12), dp(20), dp(32)) }
        page.text("CodeDrop", 26f, bold = true)
        status = column().also(page::addView)
        settings(page)
        page.text("Log", 19f, bold = true, top = 28)
        page.text("Never contains SMS text, codes or senders.", 13f)
        log = column().also(page::addView)
        val scroll = ScrollView(this).apply { addView(page) }
        if (Build.VERSION.SDK_INT >= 30) scroll.setOnApplyWindowInsetsListener { v, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsets.CONSUMED
        } else scroll.fitsSystemWindows = true
        setContentView(scroll)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("asked", askedToBeDefault)
    }

    override fun onResume() {
        super.onResume()
        Updater.ask = { startActivity(it) }
        shown = "" // a permission may have changed
        addSimNames()
        ui.post(refresh)
    }

    override fun onPause() {
        super.onPause()
        Updater.ask = null
        ui.removeCallbacks(refresh)
    }

    // ---- status ----

    private fun showStatus() {
        val steps = steps()
        val waiting = app.store.waitingCount()
        val update = app.updater.available()
        val lines = app.reports.recent()
        // Redrawn only when something changed, so that no button is replaced under the finger.
        val now = listOf(steps.map { it.first }, waiting, update, lines.firstOrNull(), lines.size, app.store.lastDeliveredTime(), Phone.connection(this)).toString()
        if (now == shown) return
        shown = now

        status.removeAllViews()
        if (steps.isEmpty()) {
            status.text("Working", 19f, bold = true, top = 12)
            status.text(Phone.simStates(this) + " \u00B7 " + Phone.connection(this))
            status.text(app.store.lastSmsTime()?.let { "Last SMS received: ${Reports.time(it)}" } ?: "No SMS received yet")
        } else {
            status.text("Not ready yet", 19f, bold = true, top = 12)
            for ((what, label, action) in steps) {
                status.text(what, top = 12)
                if (label != null) status.button(label) { action() }
            }
        }
        if (waiting > 0) status.text(if (waiting == 1L) "1 SMS is waiting to be sent" else "$waiting SMS are waiting to be sent", bold = true)
        if (update != null) {
            status.text("Version $update is available", top = 12)
            status.button("Update") { b -> inBackground(b) { app.updater.installNow(); null } }
        }
        log.removeAllViews()
        log.text(lines.joinToString("\n").ifEmpty { "Empty" }, 12f).setTextIsSelectable(true)
    }

    /** What is left to set up: explanation, button text, action. */
    private fun steps(): List<Triple<String, String?, () -> Unit>> = buildList {
        app.config.problem()?.let { add(Triple("$it.", null) {}) }
        if (!Phone.isDefaultSmsApp(this@MainActivity)) {
            val help = if (!askedToBeDefault) "" else " If Android does not allow it: open App info, tap the three dots at the top, choose Allow restricted settings, then try again."
            add(Triple("CodeDrop must be the default SMS app to receive messages.$help", "Make default", ::becomeDefault))
            if (askedToBeDefault) add(Triple("", "App info") { open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS) })
        }
        if (!Phone.canReadSims(this@MainActivity)) add(Triple("To tell the SIMs apart, the app needs the Phone permission. It makes no calls.", "Allow") {
            requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), 1)
        })
        if (!Phone.runsFreely(this@MainActivity)) add(Triple("Android may put the app to sleep.", "Let it run") {
            @SuppressLint("BatteryLife") val request = Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
            open(request)
        })
        if (!app.updater.allowed()) add(Triple("To update itself, the app must be allowed to install its own new versions.", "Allow updates") {
            open(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
        })
    }

    private fun open(action: String) {
        runCatching { startActivity(Intent(action, Uri.parse("package:$packageName"))) }
            .onFailure { say("This phone does not offer that page. Look for it in Android's settings.") }
    }

    @Suppress("DEPRECATION")
    private fun becomeDefault() {
        askedToBeDefault = true
        val ask = if (Build.VERSION.SDK_INT >= 29) getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_SMS)
        else Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName)
        runCatching { startActivityForResult(ask, 2) }.onFailure { say("This phone does not allow another SMS app.") }
    }

    // ---- settings ----

    private fun settings(page: LinearLayout) {
        page.text("Settings", 19f, bold = true, top = 28)
        fields["name"] = page.field("Phone name", app.config.get("name"), Build.MODEL ?: "")
        fields["server"] = page.field("Bark server", app.config.get("server"), Config.DEFAULT_SERVER)
        fields["device_key"] = page.field("Bark device key", app.config.deviceKey, "", secret = true)
        fields["encryption_key"] = page.field("Bark encryption key (32 characters)", app.config.encryptionKey, "", secret = true)
        page.text("In the Bark app, set Push Encryption to AES256, CBC, pkcs7, with the same key. The IV there can be any 16 characters.", 13f)
        page.addView(CheckBox(this).apply {
            text = "Show the keys"
            setOnCheckedChangeListener { _, on -> for (k in listOf("device_key", "encryption_key")) fields.getValue(k).inputType = if (on) VISIBLE else HIDDEN }
        })
        simNames = column().also(page::addView)
        page.button("Save") { if (save()) say("Saved.") }
        page.button("Save and send a test") { b -> if (save()) sendTest(b) }
    }

    /** A name field for each SIM, once Android tells which there are, and for one put in later. */
    private fun addSimNames() {
        for (sim in Phone.sims(this)) {
            val key = "sim_${sim.subscriptionId}"
            if (key !in fields) fields[key] = simNames.field("Name of SIM ${sim.simSlotIndex + 1}", app.config.simLabel(sim.subscriptionId), sim.carrierName?.toString().orEmpty())
        }
    }

    private fun save(): Boolean {
        val v = fields.mapValues { it.value.text.toString().trim() }
        Config.check(v.getValue("server").ifEmpty { Config.DEFAULT_SERVER }, v.getValue("device_key"), v.getValue("encryption_key"))?.let {
            say("$it.")
            return false
        }
        app.config.save(v)
        app.reports.log("Settings saved")
        Jobs.upkeep(this)
        Jobs.send(this, 0)
        shown = ""
        showStatus()
        return true
    }

    private fun sendTest(b: Button) = inBackground(b) {
        try {
            app.bark.send(Note("${app.config.name}: test", "If you can read this, CodeDrop can reach you.\n${Phone.summary(this)}", Note.SMS_GROUP))
            "Sent. It should appear in Bark within seconds. If it shows an error there instead of the text, the encryption settings do not match."
        } catch (e: java.io.IOException) {
            "Not sent. " + app.reports.mask(if (e is Refused) "Bark says: ${e.message}" else "Bark could not be reached (${e.javaClass.simpleName}).")
        }
    }

    /** Runs [work] with the button off, then shows its answer. */
    private fun inBackground(b: Button, work: () -> String?) {
        b.isEnabled = false
        app.background {
            val answer = try { work() } catch (e: Exception) { "That did not work: " + app.reports.mask("${e.javaClass.simpleName} ${e.message}") }
            ui.post { b.isEnabled = true; answer?.let(::say) }
        }
    }

    // ---- view helpers ----

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun LinearLayout.text(s: String, size: Float = 15f, bold: Boolean = false, top: Int = 4) = TextView(context).also {
        it.text = s
        it.textSize = size
        if (bold) it.setTypeface(it.typeface, Typeface.BOLD)
        it.setPadding(0, dp(top), 0, dp(2))
        if (s.isEmpty()) it.visibility = View.GONE
        addView(it)
    }

    private fun LinearLayout.button(s: String, action: (Button) -> Unit) {
        addView(Button(context).apply {
            text = s
            isAllCaps = false
            setOnClickListener { action(this) }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    }

    private fun LinearLayout.field(label: String, value: String, hint: String, secret: Boolean = false): EditText {
        text(label, top = 10)
        return EditText(context).also {
            it.setText(value)
            it.hint = hint
            it.contentDescription = label
            it.inputType = if (secret) HIDDEN else VISIBLE
            it.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun say(s: String) {
        if (!isFinishing && !isDestroyed) AlertDialog.Builder(this).setMessage(s).setPositiveButton("OK", null).show()
    }

    private companion object {
        const val VISIBLE = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        const val HIDDEN = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }
}
