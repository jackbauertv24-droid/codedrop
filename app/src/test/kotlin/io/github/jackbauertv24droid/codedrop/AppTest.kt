package io.github.jackbauertv24droid.codedrop

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.provider.Telephony
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as Env
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The app on a simulated Android, oldest and newest supported version. All data is invented. */
@RunWith(RobolectricTestRunner::class)
@Env(sdk = [26, 36], application = App::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppTest {
    private val app get() = RuntimeEnvironment.getApplication() as App
    private val key = "k".repeat(32)
    private var time = 1_800_000_000_000L
    private val got = mutableListOf<String>()
    private var answer: (String) -> Reply = { Reply(200, "{}") }

    /** A sender with a pretend Bark that can read the messages. */
    private val sender by lazy {
        val bark = Bark(app.config) { url, form ->
            assertEquals("https://api.day.app/device123", url)
            val f = form.split("&").associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
            val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key.toByteArray(), "AES"), IvParameterSpec(f.getValue("iv").toByteArray()))
            val json = String(c.doFinal(Base64.getDecoder().decode(f["ciphertext"])))
            answer(json).also { if (it.status == 200) got += json }
        }
        Sender(app.store, app.config, bark, app.reports) { time }
    }

    @Before fun setUp() = app.config.save(mapOf("name" to "Home 1", "device_key" to "device123", "encryption_key" to key))

    private fun sms(text: String) = app.store.addSms("HSBC", text, "SIM 1", time)
    private fun arrived() = got.map { Regex("\"body\":\"([^\\\\\"]*)").find(it)!!.groupValues[1] }

    @Test fun deliversInOrderAndOnce() {
        sms("one"); sms("two")
        assertNull(sender.run(true))
        assertNull(sender.run(true))
        assertEquals(listOf("one", "two"), arrived())
    }

    @Test fun keepsEverythingWhileOffline() {
        answer = { throw IOException("offline") }
        sms("one"); sms("two")
        assertEquals(10_000L, sender.run(true))
        time += 3 * 24 * 3600_000L
        app.store.purge(time)
        assertEquals(2L, app.store.waitingCount())
        answer = { Reply(200, "") }
        assertNotNull(sender.run(false)) // the report about the outage is now waiting
        assertNull(sender.run(true))
        assertEquals(listOf("one", "two"), arrived().take(2))
        assertTrue(got.last(), "E21" in got.last() && "\"level\":\"passive\"" in got.last())
    }

    @Test fun oneRefusedMessageDoesNotHoldUpTheOthers() {
        answer = { if ("bad" in it) Reply(400, "{\"message\":\"no\"}") else Reply(200, "") }
        sms("bad"); sms("good")
        assertEquals(10_000L, sender.run(true))
        assertEquals(listOf("good"), arrived())
        assertEquals(1L, app.store.waitingCount())
    }

    /** Lets the retries run as Android would, [times] times or until nothing is left. */
    private fun retry(times: Int) = repeat(times) { time += sender.run(false) ?: return }

    @Test fun afterALongOutageANewSmsBringsEverythingAlong() {
        answer = { throw IOException("offline") }
        sms("old")
        retry(40) // by now the pause is an hour
        sms("new")
        assertEquals(10_000L, sender.run(true))
        time += 10_000
        answer = { Reply(200, "") }
        sender.run(false)
        assertEquals(listOf("old", "new"), arrived())
    }

    @Test fun manyWaitingSmsAreTriedTogetherAndSentOnce() {
        var attempts = 0
        answer = { attempts++; throw IOException("offline") }
        val all = (1..30).map { "message $it" }
        all.forEach(::sms)
        val start = time
        retry(10)
        assertEquals(10, attempts) // one for each retry, not one for each SMS
        assertTrue("${time - start}", time - start > 3000_000) // and the pauses still grow
        answer = { Reply(200, "") }
        sender.run(false)
        assertEquals(all, arrived().filter { it.startsWith("message") })
    }

    @Test fun aRefusedSmsIsReportedEvenAfterAnOutage() {
        answer = { throw IOException("offline") }
        sms("bad")
        retry(5)
        answer = { if ("bad" in it) Reply(400, "{\"message\":\"no\"}") else Reply(200, "") }
        sms("good")
        sender.run(true)
        assertEquals(listOf("good"), arrived())
        assertTrue(app.store.waiting().any { "E22" in it.sender })
    }

    @Test fun nothingIsSentWithoutAKey() {
        app.config.save(mapOf("encryption_key" to ""))
        sms("one")
        assertNull(sender.run(true))
        assertEquals(emptyList<String>(), got)
        assertEquals(1L, app.store.waitingCount())
    }

    @Test fun smsComeBeforeStatusMessages() {
        app.reports.problem(Problem.SIM_LOST, "x")
        sms("one")
        sender.run(true)
        assertTrue("\"group\":\"CodeDrop\"" in got[0] && "E41" in got[1])
    }

    @Test fun sameProblemIsReportedOncePerDay() {
        repeat(5) { app.reports.problem(Problem.SIM_LOST, "x") }
        app.reports.problem(Problem.UPDATE_CHECK, "y")
        assertEquals(2, app.store.waiting().size)
    }

    @Test fun deliveredMessagesAreForgottenAfter30Days() {
        sms("one")
        sender.run(true)
        app.store.purge(time + 29L * 24 * 3600_000)
        assertNotNull(app.store.lastSmsTime())
        app.store.purge(time + 31L * 24 * 3600_000)
        assertNull(app.store.lastSmsTime())
    }

    @Test fun androidsSmsIsSavedAndNotLogged() {
        app.config.save(mapOf("encryption_key" to "")) // so that nothing goes out
        val text = "Your code is 123456"
        // An SMS as the network delivers it, in the 7-bit alphabet.
        var bits = 0
        var acc = 0
        val packed = mutableListOf<Int>()
        for (ch in text) {
            acc = acc or (ch.code shl bits)
            bits += 7
            while (bits >= 8) { packed += acc and 255; acc = acc ushr 8; bits -= 8 }
        }
        if (bits > 0) packed += acc and 255
        val head = listOf(0x00, 0x04, 0x0B, 0x91, 0x58, 0x92, 0x21, 0x43, 0x65, 0xF7, 0x00, 0x00, 0x62, 0x21, 0x80, 0x00, 0x30, 0x10, 0x23, text.length)
        val pdu = (head + packed).map { it.toByte() }.toByteArray()
        SmsReceiver().onReceive(app, Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).putExtra("pdus", arrayOf<Any>(pdu)).putExtra("format", "3gpp"))
        val m = app.store.waiting().single { it.isSms }
        assertEquals("+85291234567", m.sender)
        assertEquals(text, m.text)
        val log = app.reports.recent().joinToString()
        assertTrue(log, "received" in log)
        assertFalse(log, "123456" in log || "4567" in log)
    }

    @Test fun logMasksKeysAndNumbers() {
        app.reports.log("at device123 with $key from +85291234567 or jane@example.org")
        val line = app.reports.recent().first()
        for (s in listOf("device123", key, "85291234567", "jane")) assertFalse(line, s in line)
    }

    @Test fun crashIsReportedAtTheNextStart() {
        app.reports.crashed(IllegalStateException("secret text"))
        app.reports.reportCrash()
        app.reports.reportCrash()
        val m = app.store.waiting().single()
        assertTrue(m.sender, "E51" in m.sender)
        assertTrue(m.text, "IllegalStateException at AppTest.kt:" in m.text)
        assertFalse(m.text, "secret" in m.text)
    }

    @Test fun cannotSendSms() {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        assertFalse(Manifest.permission.SEND_SMS in info.requestedPermissions!!)
    }

    @Test fun hasWhatAndroidWantsOfADefaultSmsApp() {
        val pm = app.packageManager
        fun name(c: Class<*>) = ComponentName(app, c)
        assertEquals("android.permission.BROADCAST_SMS", pm.getReceiverInfo(name(SmsReceiver::class.java), 0).permission)
        assertEquals("android.permission.BROADCAST_WAP_PUSH", pm.getReceiverInfo(name(MmsReceiver::class.java), 0).permission)
        assertEquals("android.permission.SEND_RESPOND_VIA_MESSAGE", pm.getServiceInfo(name(NoSendService::class.java), 0).permission)
        assertNotNull(pm.resolveActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:1")), 0))
    }

    @Test @Env(qualifiers = "w400dp-h1600dp-xhdpi") fun screenDraws() {
        sms("one")
        app.reports.log("#1 received")
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        val v = a.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File("build/screens").apply { mkdirs() }.resolve("android-${android.os.Build.VERSION.SDK_INT}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
