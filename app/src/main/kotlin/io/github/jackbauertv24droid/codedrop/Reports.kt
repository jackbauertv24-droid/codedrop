package io.github.jackbauertv24droid.codedrop

import android.annotation.SuppressLint
import android.content.Context
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The numbers reported to the owner; the meaning of each is in the README. Never reuse a number. */
enum class Problem(val code: String) {
    NOT_DEFAULT("E11"),
    BARK_UNREACHABLE("E21"),
    BARK_REFUSED("E22"),
    UPDATE_CHECK("E31"),
    UPDATE_FILE("E32"),
    UPDATE_INSTALL("E33"),
    UPDATE_NEEDS_TAP("E34"),
    SIM_LOST("E41"),
    NOT_SAVED("E42"),
    PICTURE_MESSAGE("E43"),
    CRASH("E51"),
    INTERNAL("E52"),
}

/** The log on this phone, and the short status messages to Bark. Neither ever contains SMS text, codes or senders. */
class Reports(private val ctx: Context, private val config: Config, private val store: Store) {
    private val file = File(ctx.filesDir, "log.txt")
    private val crashFile = File(ctx.filesDir, "crash.txt")
    private val prefs = ctx.getSharedPreferences("reports", Context.MODE_PRIVATE)

    fun log(line: String) = synchronized(LOCK) {
        if (file.length() > 60_000) file.writeText(file.readText().takeLast(30_000).substringAfter('\n'))
        file.appendText("${time(System.currentTimeMillis())}  ${mask(line)}\n")
    }

    fun recent(): List<String> = synchronized(LOCK) { if (file.exists()) file.readLines().takeLast(100).reversed() else emptyList() }

    /** Removes keys, long numbers and email addresses. */
    fun mask(s: String): String {
        var r = s
        for (secret in listOf(config.deviceKey, config.encryptionKey)) if (secret.length >= 4) r = r.replace(secret, "****")
        r = Regex("[0-9]{7,}").replace(r) { "****" + it.value.takeLast(2) }
        return Regex("[\\w.%+-]+@").replace(r, "****@")
    }

    /** One message after a restart or an update. */
    fun started(what: String) {
        log(what)
        store.addStatus("${config.name} \u00B7 OK \u00B7 v${BuildConfig.VERSION_CODE}", "$what\n${Phone.summary(ctx)}\n${store.waitingCount()} waiting", System.currentTimeMillis())
    }

    /** Logs a problem and tells the owner: the first time at once, then at most once a day with a count. */
    @SuppressLint("ApplySharedPref") // must be on disk before a possible crash, or it would be reported again and again
    fun problem(p: Problem, what: String) {
        log("${p.code} $what")
        val now = System.currentTimeMillis()
        val count = synchronized(LOCK) {
            val n = prefs.getInt("${p.code}_count", 0) + 1
            val last = prefs.getLong("${p.code}_time", 0)
            val due = now - last >= DAY || now < last
            prefs.edit().putInt("${p.code}_count", if (due) 0 else n).putLong("${p.code}_time", if (due) now else last).commit()
            if (due) n else 0
        }
        if (count == 0) return
        val times = if (count > 1) "\n$count times since the last report" else ""
        store.addStatus("${config.name} \u00B7 ${p.code} \u00B7 v${BuildConfig.VERSION_CODE}", "${mask(what)}\n${time(now)}$times\n${Phone.summary(ctx)}", now)
    }

    /** Called while the app is crashing: only writes a note for the next start. */
    fun crashed(e: Throwable) = crashFile.writeText(describe(e))

    fun reportCrash() {
        if (!crashFile.exists()) return
        val what = crashFile.readText()
        crashFile.delete()
        problem(Problem.CRASH, "Crash: $what")
    }

    companion object {
        private val LOCK = Any()
        private const val DAY = 24 * 3600 * 1000L
        private val FULL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)
        private val SHORT = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

        fun time(ms: Long): String = FULL.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

        /** Only the time if it was today, otherwise with the date. */
        fun shortTime(ms: Long): String {
            val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
            return if (t.toLocalDate() == LocalDate.now()) SHORT.format(t) else FULL.format(t)
        }

        /** The kind of error and where it happened. The error's own text is left out: it could quote a message. */
        fun describe(e: Throwable): String {
            val causes = generateSequence(e) { it.cause }.take(3).joinToString(" < ") { it.javaClass.simpleName }
            val own = e.stackTrace.filter { it.className.startsWith("io.github.jackbauertv24droid") }.ifEmpty { e.stackTrace.toList() }
            return "$causes at " + own.take(3).joinToString(", ") { "${it.fileName}:${it.lineNumber}" }
        }
    }
}
