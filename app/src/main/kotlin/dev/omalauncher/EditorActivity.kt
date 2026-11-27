package dev.omalauncher

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.files.EditorHome
import dev.omalauncher.ui.files.EditorScreen

/** The native editor for this launcher's configuration files. */
class EditorActivity : InstantActivity() {
    override fun create(savedInstanceState: Bundle?) {
        runtime.start()
        val path = intent.data?.path?.takeIf { it.isNotEmpty() }
        val name = path?.substringAfterLast('/') ?: getString(R.string.editor_title)
        setTaskDescription(ActivityManager.TaskDescription(name, null, Palette.background.toArgb()))
        setInstantContent {
            if (path == null) EditorHome(runtime, onExit = ::closeInstantly)
            else EditorScreen(path, onExit = ::closeInstantly)
        }
    }
    companion object {
        fun intent(context: Context, path: String?): Intent =
            Intent(context, EditorActivity::class.java)
                .setData(Uri.Builder().scheme("config").path(path.orEmpty()).build())
    }
}
