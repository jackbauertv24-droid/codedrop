package io.github.jackbauertv24droid.codedrop

import android.app.Application
import android.content.Context
import kotlin.concurrent.thread

/** Holds the parts together. */
class App : Application() {
    val config by lazy { Config.of(this) }
    val store by lazy { Store(this) }
    val reports by lazy { Reports(this, config, store) }
    val bark by lazy { Bark(config) }
    val sender by lazy { Sender(store, config, bark, reports) }
    val updater by lazy { Updater(this) }

    override fun onCreate() {
        super.onCreate()
        val android = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { reports.crashed(e) }
            android?.uncaughtException(t, e)
        }
        runCatching { reports.reportCrash() }
    }

    /** Runs [work] off the main thread; an error is reported instead of stopping the app. */
    fun background(work: () -> Unit) {
        thread {
            try {
                work()
            } catch (e: Exception) {
                runCatching { reports.problem(Problem.INTERNAL, Reports.describe(e)) }
            }
        }
    }
}

val Context.app get() = applicationContext as App
