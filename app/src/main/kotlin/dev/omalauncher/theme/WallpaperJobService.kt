package dev.omalauncher.theme

import android.app.job.JobParameters
import android.app.job.JobService
import dev.omalauncher.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Periodic background trigger for automatic wallpaper rotation. */
class WallpaperJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val runtime = (application as? App)?.runtime ?: return false
        running =
            scope.launch {
                try {
                    runtime.start()
                    runtime.wallpapers.rotateFromJob()
                } finally {
                    jobFinished(params, false)
                }
            }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        running = null
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
