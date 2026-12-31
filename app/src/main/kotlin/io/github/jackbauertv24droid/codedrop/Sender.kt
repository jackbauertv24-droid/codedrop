package io.github.jackbauertv24droid.codedrop

import java.io.IOException

/** Empties the waiting line. An SMS stays in it until Bark has accepted it, however long that takes. */
class Sender(
    private val store: Store,
    private val config: Config,
    private val bark: Bark,
    private val reports: Reports,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var failingSince = 0L

    /**
     * Sends what is due, or with [all] everything that waits.
     * Returns in how many milliseconds to come back, or null if nothing is left.
     */
    @Synchronized fun run(all: Boolean): Long? {
        if (config.problem() != null) return null // the screen says so; saving the settings starts the next run
        for (m in store.waiting()) {
            if (!all && m.nextTry > now()) continue
            try {
                notes(m).forEach(bark::send)
            } catch (e: Refused) {
                // Bark works but does not want this one: the others go on.
                store.failed(m.id, now() + pause(m.tries))
                reports.log("#${m.id} refused by Bark (try ${m.tries + 1}): ${e.message}")
                if (m.isSms && m.tries + 1 >= 3) reports.problem(Problem.BARK_REFUSED, "Bark refuses a message: ${e.message}")
                continue
            } catch (e: IOException) {
                // No connection: the others would fail too. All wait together, as long as the newest one should.
                val pause = store.allFailed(now(), ::pause)
                if (failingSince == 0L) {
                    failingSince = now()
                    reports.log("Bark not reached: ${e.javaClass.simpleName}")
                }
                return pause
            }
            store.delivered(m.id, now())
            if (m.isSms) reports.log("#${m.id} delivered")
            val minutes = (now() - failingSince) / 60_000
            if (failingSince != 0L && minutes >= 10) reports.problem(Problem.BARK_UNREACHABLE, "Bark could not be reached for $minutes minutes")
            failingSince = 0
        }
        return store.waiting().minOfOrNull { (it.nextTry - now()).coerceAtLeast(1000) }
    }

    private fun notes(m: Message): List<Note> =
        if (m.isSms) Note.sms(m.sender, m.text, "${config.name} \u00B7 ${m.sim} \u00B7 ${Reports.shortTime(m.time)}")
        else listOf(Note.status(m.sender, m.text))

    companion object {
        private val PAUSES = longArrayOf(10, 30, 60, 120, 300)

        /** 10 s, 30 s, 1, 2, 5 minutes, then every 10 minutes, and hourly after about 5 hours. */
        fun pause(tries: Int) = 1000 * (PAUSES.getOrNull(tries) ?: if (tries < 35) 600L else 3600L)
    }
}
