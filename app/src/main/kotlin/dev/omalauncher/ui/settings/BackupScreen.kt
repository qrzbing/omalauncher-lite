package dev.omalauncher.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Process
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.MainActivity
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.storage.BackupSummary
import dev.omalauncher.storage.ConfigBackup
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.frame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private sealed interface BackupStatus {
    data class Exported(
        val fileCount: Int,
    ) : BackupStatus

    data class Failed(
        val reason: String,
    ) : BackupStatus
}

@Composable
fun BackupScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<Int?>(null) }
    var status by remember { mutableStateOf<BackupStatus?>(null) }
    var pending by remember { mutableStateOf<Pair<Uri, BackupSummary>?>(null) }

    val createBackup =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ConfigBackup.MIME_TYPE)) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            busy = R.string.backup_exporting
            status = null
            scope.launch {
                runCatching { runtime.exportBackup(uri) }
                    .onSuccess { res -> status = BackupStatus.Exported(res.fileCount) }
                    .onFailure { e -> status = BackupStatus.Failed(e.message ?: e.javaClass.simpleName) }
                busy = null
            }
        }

    val openBackup =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            busy = R.string.backup_reading
            status = null
            pending = null
            scope.launch {
                runCatching { runtime.inspectBackup(uri) }
                    .onSuccess { summary -> pending = uri to summary }
                    .onFailure { e -> status = BackupStatus.Failed(e.message ?: e.javaClass.simpleName) }
                busy = null
            }
        }

    OverlayPanel(stringResource(R.string.backup_title), onDismiss, contentWidth = ReadingWidth) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText(
                stringResource(R.string.backup_note),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                modifier = Modifier.padding(bottom = 4.dp),
            )

            Column(Modifier.card()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        BasicText(stringResource(R.string.backup_export), style = Mono.copy(fontSize = TextSize.Item))
                        BasicText(stringResource(R.string.backup_export_subtitle), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                    }
                    if (busy == null) {
                        BracketAction(stringResource(R.string.backup_export_action), Palette.accent) {
                            createBackup.launch(ConfigBackup.suggestedFileName())
                        }
                    }
                }
            }

            Column(Modifier.card()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        BasicText(stringResource(R.string.backup_import), style = Mono.copy(fontSize = TextSize.Item))
                        BasicText(stringResource(R.string.backup_import_subtitle), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                    }
                    if (busy == null) {
                        BracketAction(stringResource(R.string.backup_import_action), Palette.accent) {
                            openBackup.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                        }
                    }
                }

                pending?.let { (uri, summary) ->
                    Spacer(Modifier.height(12.dp))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .frame(1.dp, Palette.accent, Palette.glass, radius = 8.dp)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val ver = summary.versionName.ifBlank { "v${summary.version}" }
                        val date =
                            summary.createdAt.takeIf { it > 0L }?.let {
                                " · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))
                            }.orEmpty()
                        BasicText(
                            stringResource(R.string.backup_confirm_summary, ver, summary.fileCount) + date,
                            style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
                        )
                        BasicText(
                            stringResource(R.string.backup_confirm_warning),
                            style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Small),
                        )
                        if (summary.hasLocalWallpaperFolders) {
                            BasicText(
                                stringResource(R.string.backup_confirm_local_folders),
                                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                            )
                        }
                        if (busy == null) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                BracketAction(stringResource(R.string.backup_cancel), Palette.muted) {
                                    pending = null
                                }
                                BracketAction(stringResource(R.string.backup_restore_action), Palette.accent) {
                                    busy = R.string.backup_restoring
                                    status = null
                                    scope.launch {
                                        runCatching { runtime.restoreBackup(uri) }
                                            .onSuccess {
                                                val restart =
                                                    Intent(context, MainActivity::class.java)
                                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                                                context.startActivity(restart)
                                                delay(150)
                                                Process.killProcess(Process.myPid())
                                            }
                                            .onFailure { e ->
                                                busy = null
                                                status = BackupStatus.Failed(e.message ?: e.javaClass.simpleName)
                                            }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            busy?.let { resId ->
                BasicText(stringResource(resId), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small))
            }

            when (val current = status) {
                is BackupStatus.Exported ->
                    BasicText(
                        stringResource(R.string.backup_exported, current.fileCount),
                        style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
                    )
                is BackupStatus.Failed ->
                    BasicText(
                        stringResource(R.string.backup_failed, current.reason),
                        style = Mono.copy(color = Palette.red, fontSize = TextSize.Small),
                    )
                null -> Unit
            }
        }
    }
}
