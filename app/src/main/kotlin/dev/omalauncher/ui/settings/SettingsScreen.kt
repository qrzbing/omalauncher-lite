package dev.omalauncher.ui.settings

import android.app.role.RoleManager
import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import dev.omalauncher.net.GitHubStars
import dev.omalauncher.system.openUrl
import dev.omalauncher.ui.frame
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.ColorFilter
import dev.omalauncher.ui.Icons
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.net.LocalNetwork
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.Market
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.market.CatalogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.omalauncher.ui.BelowAnchorEnd
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ChoicePopup
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.home.gestureLabel
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.rememberAskPermission

@Composable
fun SettingsScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onStyle: () -> Unit,
    onPages: () -> Unit,
    onLicenses: () -> Unit,
    onGestures: () -> Unit,
    onPermissions: () -> Unit,
    onBackup: () -> Unit,
    onHallOfFame: () -> Unit,
) {
    val context = LocalContext.current
    var localNetworkMissing by remember { mutableStateOf(LocalNetwork.missing(context)) }
    val askLocalNetwork = rememberAskPermission(LocalNetwork.PERMISSION) { localNetworkMissing = !it }
    val roles = remember { context.getSystemService(RoleManager::class.java) }
    val homeRoleMissing = { roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME) }
    var notHome by remember { mutableStateOf(homeRoleMissing()) }
    LifecycleResumeEffect(Unit) {
        notHome = homeRoleMissing()
        localNetworkMissing = LocalNetwork.missing(context)
        onPauseOrDispose {}
    }
    val askHome =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            notHome = homeRoleMissing()
            if (notHome) context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    OverlayPanel(stringResource(R.string.settings_title), onDismiss, contentWidth = ReadingWidth) {
        val rows =
            listOfNotNull(
                SettingsRow(R.string.settings_style, runtime.themes.current?.title ?: stringResource(R.string.settings_style_subtitle), onStyle),
                SettingsRow(R.string.settings_pages, pluralStringResource(R.plurals.settings_pages_subtitle, runtime.widgets.pages.size, runtime.widgets.pages.size), onPages),
                SettingsRow(
                    R.string.settings_gestures,
                    stringResource(R.string.settings_gestures_subtitle, runtime.gestureLabel(runtime.gestures.swipeUp), runtime.gestureLabel(runtime.gestures.swipeDown)),
                    onGestures,
                ),
                languageRow(),
                if (notHome) {
                    SettingsRow(R.string.settings_home_app, stringResource(R.string.settings_home_app_subtitle)) {
                        askHome.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
                    }
                } else {
                    null
                },
                if (localNetworkMissing) {
                    SettingsRow(R.string.settings_local_network, stringResource(R.string.settings_local_network_subtitle)) {
                        askLocalNetwork()
                    }
                } else {
                    null
                },
                SettingsRow(R.string.settings_permissions, stringResource(R.string.settings_permissions_subtitle), onPermissions),
                SettingsRow(R.string.settings_backup, stringResource(R.string.settings_backup_subtitle), onBackup),
                SettingsRow(R.string.settings_android, stringResource(R.string.settings_android_subtitle)) {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                },
                SettingsRow(R.string.settings_licenses, stringResource(R.string.settings_licenses_subtitle), onLicenses),
            )
        Column(Modifier.verticalScroll(rememberScrollState())) {
            UpdatesBox(runtime)
            SettingsRows(rows)
            CommunityChips(runtime, onHallOfFame)
        }
    }
}

private class SettingsRow(
    @StringRes val title: Int,
    val subtitle: String,
    val onClick: () -> Unit,
) {
    var menu: (@Composable (close: () -> Unit) -> Unit)? = null
}

@Composable
private fun languageRow(): SettingsRow {
    val context = LocalContext.current
    val picked by AppLanguage.language.collectAsState()
    val phone = stringResource(R.string.settings_language_phone)
    val label = { tag: String? -> tag?.let(AppLanguage::name) ?: phone }
    return SettingsRow(R.string.settings_language, label(picked)) {}.apply {
        menu = { close -> ChoicePopup(listOf(null) + AppLanguage.supported, picked, BelowAnchorEnd, onDismiss = close, onPick = { AppLanguage.pick(context, it) }, label = label) }
    }
}

@Composable
private fun SettingsRows(rows: List<SettingsRow>) {
    val next = remember { FocusRequester() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in rows) {
            key(row.title) {
                var open by remember { mutableStateOf(false) }
                Row(
                    when (row.title) {
                        R.string.settings_home_app, R.string.settings_local_network -> Modifier.passesKeys(next)
                        R.string.settings_android -> Modifier.focusRequester(next)
                        else -> Modifier
                    }.card(onClick = { if (row.menu != null) open = !open else row.onClick() }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        BasicText(stringResource(row.title), style = Mono.copy(fontSize = TextSize.Item))
                        BasicText(row.subtitle, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                    }
                    Box {
                        Symbol(if (row.menu == null) Glyph.ChevronRight else if (open) Glyph.ChevronUp else Glyph.ChevronDown, Palette.accent, fontSize = TextSize.Title)
                        if (open) row.menu?.invoke { open = false }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdatesBox(runtime: Runtime) {
    val engine = runtime.widgets
    val markets = engine.markets
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { markets.forEach { it.load() } }
        markets.forEach { it.refreshIfStale() }
    }
    val pending = markets.flatMap { m -> m.updates.map { m to it } }
    val (held, ready) = pending.partition { (m, e) -> m.edited(e) }
    if (pending.isEmpty() && !engine.updating && engine.updateError == null) return
    Column(Modifier.padding(bottom = 8.dp).card()) {
        BasicText(stringResource(R.string.settings_widget_updates), style = Mono.copy(fontSize = TextSize.Item))
        WidgetUpdatesRows(engine, markets, ready, held)
    }
}

@Composable
private fun WidgetUpdatesRows(
    engine: WidgetEngine,
    markets: List<Market>,
    ready: List<Pair<Market, CatalogEntry>>,
    held: List<Pair<Market, CatalogEntry>>,
) {
    val checking = markets.any { it.loading }
    val lines =
        when {
            engine.updating -> listOf(stringResource(R.string.settings_updating))
            checking -> listOf(stringResource(R.string.settings_checking))
            ready.isNotEmpty() || held.isNotEmpty() -> ready.map { (m, e) -> "${e.name} ${m.installedVersion(e)?.version} → ${e.version}" }
            markets.any { it.error != null } -> listOf(stringResource(R.string.settings_store_unreachable))
            markets.any { it.refreshedAt == 0L } -> listOf(stringResource(R.string.settings_not_checked))
            else -> listOf(stringResource(R.string.settings_up_to_date, ago(markets.minOf { it.refreshedAt })))
        }
    UpdateLines(lines, ready.isNotEmpty() && !engine.updating && !checking, engine::updateAll)
    if (!engine.updating && !checking && held.isNotEmpty()) {
        val names = held.joinToString { (m, e) -> "${e.name} ${m.installedVersion(e)?.version} → ${e.version}" }
        BasicText(stringResource(R.string.settings_updates_held, names), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
    engine.updateError?.let { BasicText(it, style = Mono.copy(color = Palette.red, fontSize = TextSize.Small), maxLines = 3) }
}

@Composable
private fun UpdateLines(
    lines: List<String>,
    ready: Boolean,
    onUpdate: () -> Unit,
) {
    val shown = if (lines.size > MAX_LINES) lines.take(MAX_LINES - 1) + stringResource(R.string.settings_more_lines, lines.size - MAX_LINES + 1) else lines
    val style = Mono.copy(color = if (ready) Palette.accent else Palette.muted, fontSize = TextSize.Small)
    Row {
        Column(Modifier.weight(1f).padding(top = 4.dp)) {
            for (line in shown) BasicText(line, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (ready) BracketAction(stringResource(R.string.settings_update), Palette.accent, onClick = onUpdate)
    }
}

private const val MAX_LINES = 10

@Composable
private fun ago(millis: Long): String {
    val minutes = (System.currentTimeMillis() - millis) / 60_000
    return when {
        minutes < 1 -> stringResource(R.string.settings_just_now)
        minutes < 60 -> stringResource(R.string.settings_minutes_ago, minutes)
        minutes < 48 * 60 -> stringResource(R.string.settings_hours_ago, minutes / 60)
        else -> stringResource(R.string.settings_days_ago, minutes / (24 * 60))
    }
}

@Composable
private fun CommunityChips(
    runtime: Runtime,
    onHallOfFame: () -> Unit,
) {
    val context = LocalContext.current
    val stars = runtime.gitHubStars
    LaunchedEffect(Unit) {
        stars.check()
        runtime.hallOfFame.refresh()
    }
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CommunityChip(Icons.X, HallOfFame.AUTHOR_HANDLE) { context.openUrl(HallOfFame.AUTHOR_URL) }
        CommunityChip(Icons.GitHub, "★ " + (stars.count?.let(GitHubStars::label) ?: "")) { context.openUrl(GitHubStars.REPO_URL) }
        CommunityChip(Icons.X, stringResource(R.string.settings_hall_of_fame), onHallOfFame)
    }
}

@Composable
private fun CommunityChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .frame(1.dp, Palette.border, Color.Transparent, radius = 14.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(icon, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(Palette.foreground))
        Spacer(Modifier.width(8.dp))
        BasicText(label.trim(), style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Small))
    }
}
