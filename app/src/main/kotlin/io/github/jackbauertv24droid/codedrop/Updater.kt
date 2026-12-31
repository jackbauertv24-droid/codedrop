package io.github.jackbauertv24droid.codedrop

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** A published version: its number and the SHA-256 of the app file. */
class Release(val version: Int, val sha256: String) {
    companion object {
        /** Reads "12 <sha256>", the content of version.txt in a GitHub release. */
        fun parse(s: String): Release? =
            Regex("([0-9]{1,9}) ([0-9a-f]{64})").matchEntire(s.trim())?.let { Release(it.groupValues[1].toInt(), it.groupValues[2]) }
    }
}

/**
 * Updates the app from the releases of its own repository.
 *
 * Android itself makes sure of the origin: it refuses a file that is not signed
 * with the same key as the installed app. The checksum only finds broken downloads.
 *
 * From Android 12 on this needs no tap. Older versions always ask, so there the
 * screen offers the update instead.
 */
class Updater(private val ctx: Context) {
    val silent get() = Build.VERSION.SDK_INT >= 31
    fun allowed() = ctx.packageManager.canRequestPackageInstalls()

    /** The newer version last found, if any. */
    fun available(): Int? = ctx.app.config.get("update").toIntOrNull()?.takeIf { it > BuildConfig.VERSION_CODE }

    /** The hourly check. Installs by itself where Android allows it. */
    fun check() {
        val reports = ctx.app.reports
        val release = try {
            latest()
        } catch (e: IOException) {
            // Offline is not worth a message; the next hour will do.
            if (Phone.connection(ctx) == "offline") reports.log("Update check: offline")
            else reports.problem(Problem.UPDATE_CHECK, "Update check failed: ${e.javaClass.simpleName} ${e.message}")
            return
        }
        ctx.app.config.save(mapOf("update" to "${release.version}"))
        if (release.version > BuildConfig.VERSION_CODE && silent && allowed()) install(release)
    }

    /** For the button on the screen. */
    fun installNow() = install(latest())

    private fun latest(): Release {
        val text = Http.get("$REPO/latest/download/version.txt") { String(Http.read(it, 200)) }
        return Release.parse(text) ?: throw IOException("version.txt is not readable")
    }

    private fun install(release: Release) {
        val app = ctx.app
        app.reports.log("Update to v${release.version}: downloading")
        val file = File(ctx.cacheDir, "update.apk")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            Http.get("$REPO/download/v${release.version}/codedrop.apk") { from ->
                file.outputStream().use { to ->
                    val b = ByteArray(64 * 1024)
                    while (true) {
                        val n = from.read(b)
                        if (n < 0) break
                        digest.update(b, 0, n)
                        to.write(b, 0, n)
                    }
                }
            }
            if (digest.digest().joinToString("") { "%02x".format(it) } != release.sha256) {
                return app.reports.problem(Problem.UPDATE_FILE, "Update to v${release.version}: the file is damaged")
            }
            commit(file, release.version)
        } catch (e: IOException) {
            app.reports.problem(Problem.UPDATE_FILE, "Update to v${release.version}: download failed: ${e.javaClass.simpleName} ${e.message}")
        } finally {
            file.delete()
        }
    }

    private fun commit(file: File, version: Int) {
        val installer = ctx.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        installer.openSession(installer.createSession(params)).use { session ->
            session.openWrite("codedrop", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            // Android fills in the result, so the intent must be changeable; it names our own receiver.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val result = Intent(ctx, InstallReceiver::class.java).putExtra("version", version)
            session.commit(PendingIntent.getBroadcast(ctx, 0, result, flags).intentSender)
        }
    }

    companion object {
        const val REPO = "https://github.com/jackbauertv24-droid/codedrop/releases"

        /** Set while the screen is open: only then can Android's question be shown. */
        @Volatile var ask: ((Intent) -> Unit)? = null
    }
}

/** Hears from Android how an installation went. After a success the app is restarted, see [StartReceiver]. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val version = intent.getIntExtra("version", 0)
        val reports = ctx.app.reports
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> reports.log("Update to v$version: installed")
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val question = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                val ask = Updater.ask
                if (ask != null && question != null) ask(question)
                else reports.problem(Problem.UPDATE_NEEDS_TAP, "Update to v$version needs a tap on the phone")
            }
            else -> reports.problem(Problem.UPDATE_INSTALL, "Update to v$version failed: status $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""}")
        }
    }
}
