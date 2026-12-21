package com.example.akplayer.online

import android.app.job.JobParameters
import android.app.job.JobService

// Runs on the system's schedule, even with the app closed, to renew signed sessions before they lapse.
class SessionRefreshJob : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        worker = Thread {
            runCatching {
                ExtensionManager.init(applicationContext)
                ExtensionRuntime.refreshSessions()
            }
            jobFinished(params, false)
        }.also { it.start() }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        worker?.interrupt()
        return true
    }
}
