package io.github.jackbauertv24droid.codedrop

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** What a Bark notification shows. */
class Note(
    val title: String,
    val body: String,
    val group: String,
    /** Copied to the iPhone's clipboard from the notification. */
    val copy: String? = null,
    /** "timeSensitive", "active" or "passive" (no sound, no screen). */
    val level: String = "active",
) {
    fun json() = buildString {
        append("{\"title\":${quote(title)},\"body\":${quote(body)},\"group\":${quote(group)},\"level\":${quote(level)}")
        if (copy != null) append(",\"copy\":${quote(copy)}")
        if (copy != null && level == "timeSensitive") append(",\"autoCopy\":\"1\"")
        append("}")
    }

    companion object {
        const val SMS_GROUP = "CodeDrop"
        const val STATUS_GROUP = "CodeDrop status"

        /** Apple's limit for one notification is 4 KB, after encryption; this leaves room for the rest. */
        private const val MAX_BODY = 1500

        /** An SMS as one notification, or several if it is very long. */
        fun sms(sender: String, text: String, where: String): List<Note> {
            val code = Codes.find(text)
            val from = clip(sender.ifBlank { "Unknown sender" }, 60)
            val parts = split(text, MAX_BODY)
            return parts.mapIndexed { i, part ->
                val n = if (parts.size > 1) " (${i + 1}/${parts.size})" else ""
                val title = if (code != null) "$from: code $code$n" else "$from$n"
                Note(title, "$part\n$where", SMS_GROUP, code, if (code != null) "timeSensitive" else "active")
            }
        }

        fun status(title: String, details: String) = Note(clip(title, 200), clip(details, MAX_BODY), STATUS_GROUP, clip("$title\n$details", 1000), "passive")

        fun quote(s: String) = buildString {
            append('"')
            for (c in s) when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c < ' ' -> append("\\u00").append("0123456789abcdef"[c.code shr 4]).append("0123456789abcdef"[c.code and 15])
                else -> append(c)
            }
            append('"')
        }

        private fun clip(s: String, max: Int) = split(s, max).let { if (it.size > 1) it[0] + "\u2026" else it[0] }

        /** Pieces of at most [max] UTF-8 bytes; never cuts a character in two. */
        fun split(s: String, max: Int): List<String> {
            val out = mutableListOf<String>()
            var start = 0
            var bytes = 0
            var i = 0
            while (i < s.length) {
                val cp = s.codePointAt(i)
                val n = if (cp < 0x80) 1 else if (cp < 0x800) 2 else if (cp < 0x10000) 3 else 4
                if (bytes + n > max) {
                    out += s.substring(start, i)
                    start = i
                    bytes = 0
                }
                bytes += n
                i += Character.charCount(cp)
            }
            out += s.substring(start)
            return out
        }
    }
}

/** Bark's push encryption: AES-256-CBC with PKCS7 padding. The key and IV are taken as text. */
object Crypto {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    private val random = SecureRandom()

    fun iv() = String(CharArray(16) { ALPHABET[random.nextInt(ALPHABET.length)] })

    fun encrypt(plain: String, key: String, iv: String): String {
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding") // Java's name for PKCS7 here
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.toByteArray(), "AES"), IvParameterSpec(iv.toByteArray()))
        return Base64.getEncoder().encodeToString(c.doFinal(plain.toByteArray()))
    }
}
