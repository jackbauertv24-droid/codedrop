package io.github.jackbauertv24droid.codedrop

/** Finds the login code in an SMS. */
object Codes {
    // The machine-readable last line of web codes: "@bank.com #123456".
    private val web = Regex("^@\\S+ #([A-Za-z0-9]{4,10})\\b", RegexOption.MULTILINE)
    private val word = Regex(
        "\\b(?:code|codes|otp|pin|passcode|password|verification)\\b|驗證|验证|認證|认证|密碼|密码|確認碼|确认码|認証|コード|인증",
        RegexOption.IGNORE_CASE,
    )
    // 4 to 8 digits, or 3+3 with a space or dash; not part of a date, amount, time or longer number.
    private val number = Regex("(?<![0-9+*])(?<![0-9][-/.,:])(?:[0-9]{3}[- ][0-9]{3}|[0-9]{4,8})(?![0-9*])(?![-/.,:][0-9])")

    /** The code, or null. A text that does not speak of a code has none, whatever numbers it contains. */
    fun find(text: String): String? {
        web.find(text)?.let { return it.groupValues[1] }
        val words = word.findAll(text).map { it.range }.toList()
        if (words.isEmpty()) return null
        fun distance(n: IntRange) = words.minOf { w ->
            // "code is 1234" is more usual than "1234 ... code".
            if (n.first > w.last) n.first - w.last else w.first - n.last + 20
        }
        return number.findAll(text).minByOrNull { distance(it.range) }?.value?.filter { it in '0'..'9' }
    }
}
