package io.github.jackbauertv24droid.codedrop

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class Reply(val status: Int, val body: String)

/** Bark answered, but did not accept the message. */
class Refused(message: String) : IOException(message)

object Http {
    private fun open(url: String): HttpURLConnection {
        val u = URL(url)
        require(u.protocol == "https") { "only https is allowed" }
        return (u.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "CodeDrop")
        }
    }

    fun post(url: String, form: String): Reply {
        val c = open(url)
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(form.toByteArray()) }
            val status = c.responseCode
            return Reply(status, String(read(if (status >= 400) c.errorStream else c.inputStream, 2000)))
        } finally {
            c.disconnect()
        }
    }

    /** Hands the file at [url] to [use]. Follows redirects, but Android never from https to http. */
    fun <T> get(url: String, use: (InputStream) -> T): T {
        val c = open(url)
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use(use)
        } finally {
            c.disconnect()
        }
    }

    fun read(s: InputStream?, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val b = ByteArray(1024)
        s?.use {
            while (out.size() < max) {
                val n = it.read(b)
                if (n < 0) break
                out.write(b, 0, n)
            }
        }
        return out.toByteArray()
    }
}

/** Sends notes to Bark, always encrypted. */
class Bark(private val config: Config, private val post: (String, String) -> Reply = Http::post) {
    fun send(note: Note) {
        config.problem()?.let { throw Refused(it) }
        val iv = Crypto.iv() // new for every message
        val text = URLEncoder.encode(Crypto.encrypt(note.json(), config.encryptionKey, iv), "UTF-8")
        val r = post("${config.server.trimEnd('/')}/${config.deviceKey}", "ciphertext=$text&iv=$iv")
        if (r.status != 200) {
            val why = Regex("\"message\"\\s*:\\s*\"([^\"]*)").find(r.body)?.groupValues?.get(1) ?: "no reason given"
            throw Refused("HTTP ${r.status}: $why")
        }
    }
}
