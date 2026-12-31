package io.github.jackbauertv24droid.codedrop

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/** Work that Android starts for the app: sending later, and the hourly round. */
object Jobs {
    private const val SEND = 1
    private const val UPKEEP = 2
    private const val HOUR = 3600 * 1000L

    /** Sends as soon as there is a connection, but not before [delay] ms. */
    fun send(ctx: Context, delay: Long) {
        ctx.getSystemService(JobScheduler::class.java).schedule(
            JobInfo.Builder(SEND, ComponentName(ctx, SendJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(delay)
                .build(),
        )
    }

    /** Sends everything that waits, and plans the next attempt if something is left. */
    fun sendNow(ctx: Context) {
        ctx.app.sender.run(all = true)?.let { send(ctx, it) }
    }

    fun upkeep(ctx: Context) {
        ctx.getSystemService(JobScheduler::class.java).schedule(
            JobInfo.Builder(UPKEEP, ComponentName(ctx, UpkeepJob::class.java)).setPeriodic(HOUR).setPersisted(true).build(),
        )
    }
}

class SendJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        app.background {
            var next: Long? = 60_000
            try {
                next = app.sender.run(all = false)
            } finally {
                jobFinished(p, false)
                next?.let { Jobs.send(this, it) }
            }
        }
        return true
    }

    override fun onStopJob(p: JobParameters) = true
}

/** Hourly: look for trouble, tidy up, check for an update, and send whatever still waits. */
class UpkeepJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        app.background {
            try {
                Upkeep.run(this)
                Jobs.sendNow(this)
                app.updater.check() // last: installing an update stops the app
            } finally {
                jobFinished(p, false)
            }
        }
        return true
    }

    override fun onStopJob(p: JobParameters) = false
}

object Upkeep {
    fun run(ctx: Context) {
        val app = ctx.app
        app.store.purge(System.currentTimeMillis())
        if (app.config.problem() != null) return // not set up yet
        if (!Phone.isDefaultSmsApp(ctx)) app.reports.problem(Problem.NOT_DEFAULT, "CodeDrop is not the default SMS app: no SMS can arrive")
        // Reported once when the SIM goes, not every day for a phone without one.
        val ready = Phone.anySimReady(ctx)
        if (!ready && app.config.get("sim_seen") == "1") app.reports.problem(Problem.SIM_LOST, "No SIM is ready: ${Phone.simStates(ctx)}")
        app.config.save(mapOf("sim_seen" to if (ready) "1" else "0"))
    }
}
