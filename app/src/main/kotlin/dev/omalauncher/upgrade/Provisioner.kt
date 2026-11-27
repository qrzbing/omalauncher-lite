package dev.omalauncher.upgrade

import android.util.Log
import java.io.File

/** Keeps the default configuration, documentation and widgets in step with this APK. */
class Provisioner(
    filesDir: File,
    manifest: String,
    private val sources: List<() -> List<Managed>>,
) {
    private val files = ManagedFiles(filesDir, File(filesDir, manifest))

    /** Cheap when nothing changed: it only hashes files. Call after anything that changes the desired set. */
    @Synchronized
    fun sync() {
        runCatching { files.sync(sources.flatMap { it() }) }.onFailure { Log.e("provision", "sync failed", it) }
    }

}
