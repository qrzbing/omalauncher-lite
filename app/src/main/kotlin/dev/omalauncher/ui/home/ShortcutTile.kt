package dev.omalauncher.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.apps.spokenLabel
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.tile
import dev.omalauncher.widgets.LiveTilePrefs
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.render.LocalHomeCovered
import dev.omalauncher.widgets.runtime.LiveNotification
import dev.omalauncher.widgets.runtime.LiveTileFeed
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

@Composable
fun ShortcutTile(
    shortcut: Shortcut,
    label: String,
    icon: ImageBitmap?,
    focused: Boolean,
    modifier: Modifier,
    onTap: () -> Unit,
    paused: Boolean = false,
    clone: Boolean = false,
    dot: Boolean = false,
    feed: LiveTileFeed? = null,
    livePrefs: LiveTilePrefs = LiveTilePrefs(),
    onOpenNotification: (String) -> Unit = { onTap() },
) {
    val mono = LauncherStyle.monochromeIcons
    val bare = LauncherStyle.bareAppIcons
    val liveEnabled = livePrefs.enabled && shortcut.owl == null
    val liveCount = if (liveEnabled) feed?.activeCount ?: 0 else 0
    val previewItems =
        if (!liveEnabled || feed == null) {
            emptyList()
        } else if (feed.active.isNotEmpty()) {
            feed.active
        } else if (livePrefs.keepRecent) {
            feed.recent
        } else {
            emptyList()
        }
    val hasLiveCount = liveCount > 0
    val wide = shortcut.size.first >= 4 && shortcut.size.second >= 2
    val showWideFeed = wide && previewItems.isNotEmpty()
    val showFallbackDot = !liveEnabled && dot

    val name = spokenLabel(label, shortcut.profile, clone)
    val spoken = if (hasLiveCount || dot) stringResource(R.string.home_app_has_notifications, name) else name

    BoxWithConstraints(
        modifier
            .alpha(if (paused) PausedAlpha else 1f)
            .tileFrame(focused)
            .then(
                if (showWideFeed) {
                    Modifier
                } else {
                    Modifier.pointerInput(shortcut.key) { detectTapGestures(onTap = { onTap() }) }
                },
            )
            .padding(if (showWideFeed) 0.dp else 4.dp),
    ) {
        val showLabel = showsLabel()
        val large = shortcut.size != (1 to 1)
        when {
            showWideFeed -> {
                WideLiveTileContent(
                    shortcutKey = shortcut.key,
                    label = label,
                    spoken = spoken,
                    icon = icon,
                    mono = mono,
                    bare = bare,
                    showLabel = showLabel,
                    count = liveCount,
                    items = previewItems,
                    privacy = livePrefs.privacy,
                    onTapApp = onTap,
                    onOpenNotification = onOpenNotification,
                )
            }
            hasLiveCount -> {
                CompactLiveTileContent(
                    label = label,
                    spoken = spoken,
                    icon = icon,
                    mono = mono,
                    bare = bare,
                    large = large,
                    showLabel = showLabel,
                    count = liveCount,
                )
            }
            else -> {
                val iconSize = tileIconSize(showLabel)
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                ) {
                    Box(Modifier.notificationDot(showFallbackDot)) {
                        TileAppIcon(icon, label, spoken, iconSize, mono, bare)
                    }
                    if (showLabel && !large) TileLabel(label)
                }
                if (showLabel && large) {
                    Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 4.dp, vertical = 2.dp)) {
                        TileLabel(label)
                    }
                }
            }
        }
    }
}

/**
 * Windows Phone 1x1 and 2x2 Live Tile:
 * app icon on the left, clean notification count on the right, app label at the bottom.
 */
@Composable
private fun BoxWithConstraintsScope.CompactLiveTileContent(
    label: String,
    spoken: String,
    icon: ImageBitmap?,
    mono: Boolean,
    bare: Boolean,
    large: Boolean,
    showLabel: Boolean,
    count: Int,
) {
    val labelReserve = if (showLabel) 18.dp else 0.dp
    val availableH = (maxHeight - labelReserve).coerceAtLeast(24.dp)
    val countText = formatLiveTileCount(count)
    val iconSize =
        if (large) {
            min(maxWidth * 0.44f, availableH * 0.60f)
        } else {
            min(maxWidth * if (countText.length >= 2) 0.42f else 0.48f, availableH * 0.68f)
        }
    val countSp =
        if (large) {
            (iconSize.value * 0.56f).coerceIn(24f, 44f).sp
        } else {
            (iconSize.value * if (countText.length >= 3) 0.42f else 0.56f).coerceIn(13f, 22f).sp
        }

    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = if (large) 8.dp else 2.dp),
            horizontalArrangement = Arrangement.spacedBy(if (large) 12.dp else 4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TileAppIcon(icon, label, spoken, iconSize, mono, bare)
            AnimatedContent(
                targetState = countText,
                transitionSpec = {
                    (slideInVertically(tween(260)) { it / 2 } + fadeIn(tween(220))) togetherWith
                        (slideOutVertically(tween(220)) { -it / 2 } + fadeOut(tween(180)))
                },
                label = "live_tile_count",
            ) { text ->
                LiveCountText(text, countSp, bare)
            }
        }
        if (showLabel && !large) {
            Spacer(Modifier.height(2.dp))
            TileLabel(label)
        }
    }
    if (showLabel && large) {
        Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 4.dp, vertical = 2.dp)) {
            TileLabel(label)
        }
    }
}

/**
 * Windows Phone 4x2 Wide Live Tile:
 * left 2x2 shows app icon (+ live count on its right) and opens the app;
 * right 2x2 smoothly cycles rich notifications with real sender avatars when available
 * and opens the active notification directly on tap.
 */
@Composable
private fun WideLiveTileContent(
    shortcutKey: String,
    label: String,
    spoken: String,
    icon: ImageBitmap?,
    mono: Boolean,
    bare: Boolean,
    showLabel: Boolean,
    count: Int,
    items: List<LiveNotification>,
    privacy: Boolean,
    onTapApp: () -> Unit,
    onOpenNotification: (String) -> Unit,
) {
    var index by remember(shortcutKey, items.size) { mutableIntStateOf(0) }
    val covered = LocalHomeCovered.current
    LaunchedEffect(shortcutKey, items.size, covered) {
        if (items.size <= 1) {
            index = 0
            return@LaunchedEffect
        }
        while (true) {
            if (covered()) snapshotFlow { covered() }.first { !it }
            delay(LIVE_TILE_CYCLE_MS)
            if (!covered()) index = (index + 1) % items.size
        }
    }
    val shown = items[index.coerceIn(0, items.lastIndex)]
    val hiddenText = stringResource(R.string.live_tile_hidden_message)

    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        // Left 2x2 half: app icon (+ live count) -> opens app.
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .pointerInput(shortcutKey) { detectTapGestures(onTap = { onTapApp() }) }
                .padding(6.dp),
        ) {
            if (count > 0) {
                CompactLiveTileContent(
                    label = label,
                    spoken = spoken,
                    icon = icon,
                    mono = mono,
                    bare = bare,
                    large = true,
                    showLabel = showLabel,
                    count = count,
                )
            } else {
                val iconSize = tileIconSize(showLabel)
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TileAppIcon(icon, label, spoken, iconSize, mono, bare)
                }
                if (showLabel) {
                    Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 4.dp, vertical = 2.dp)) {
                        TileLabel(label)
                    }
                }
            }
        }

        // Subtle divider between left 2x2 and right 2x2 notification feed.
        Box(
            Modifier
                .padding(vertical = 10.dp)
                .width(1.dp)
                .fillMaxHeight()
                .background(if (bare) Color.White.copy(alpha = 0.25f) else Palette.border.copy(alpha = 0.55f)),
        )

        // Right 2x2 half: animated notification preview with real avatar when available.
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .pointerInput(shortcutKey, shown.key, shown.live) {
                    detectTapGestures(
                        onTap = {
                            if (shown.live) onOpenNotification(shown.key) else onTapApp()
                        },
                    )
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            AnimatedContent(
                targetState = shown,
                transitionSpec = {
                    (slideInVertically(tween(380)) { it / 2 } + fadeIn(tween(300))) togetherWith
                        (slideOutVertically(tween(320)) { -it / 2 } + fadeOut(tween(240)))
                },
                label = "live_tile_feed",
            ) { item ->
                NotificationPreviewPane(
                    item = item,
                    privacy = privacy,
                    hiddenText = hiddenText,
                    bare = bare,
                )
            }
            if (items.size > 1) {
                Row(
                    Modifier.align(Alignment.BottomEnd),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    val dots = items.size.coerceAtMost(4)
                    val activeDot = index % dots
                    for (i in 0 until dots) {
                        Box(
                            Modifier
                                .size(if (i == activeDot) 5.dp else 4.dp)
                                .clip(LauncherStyle.shape(3.dp))
                                .background(
                                    if (i == activeDot) {
                                        if (bare) Color.White else Palette.accent
                                    } else {
                                        if (bare) Color.White.copy(alpha = 0.35f) else Palette.muted.copy(alpha = 0.45f)
                                    },
                                ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationPreviewPane(
    item: LiveNotification,
    privacy: Boolean,
    hiddenText: String,
    bare: Boolean,
) {
    val primaryColor = if (bare) Color.White else Palette.foreground
    val secondaryColor = if (bare) Color.White.copy(alpha = 0.8f) else Palette.foreground.copy(alpha = 0.78f)
    val metaColor = if (bare) Color.White.copy(alpha = 0.65f) else Palette.muted
    val shadow = if (bare) Shadow(Color.Black.copy(alpha = 0.65f), blurRadius = 6f) else null
    val titleText = item.title.ifBlank { item.text }
    val bodyText =
        when {
            privacy -> hiddenText
            item.title.isBlank() -> ""
            else -> item.text
        }
    val ago = formatLiveAgo(item.time, System.currentTimeMillis())

    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Only show avatar when the notification actually provides one — no ugly placeholder letter boxes.
            item.avatar?.let { bmp ->
                Image(
                    bitmap = bmp,
                    contentDescription = titleText,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .size(34.dp)
                            .clip(LauncherStyle.shape(6.dp)),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                BasicText(
                    text = titleText,
                    style =
                        Mono.copy(
                            color = primaryColor,
                            fontSize = TextSize.Small,
                            fontWeight = FontWeight.SemiBold,
                            shadow = shadow,
                        ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    text = ago,
                    style =
                        Mono.copy(
                            color = metaColor,
                            fontSize = 10.sp,
                            shadow = shadow,
                        ),
                    maxLines = 1,
                )
            }
        }
        if (bodyText.isNotEmpty()) {
            Spacer(Modifier.height(5.dp))
            BasicText(
                text = bodyText,
                style =
                    Mono.copy(
                        color = secondaryColor,
                        fontSize = TextSize.Small,
                        lineHeight = 16.sp,
                        shadow = shadow,
                    ),
                maxLines = if (item.avatar != null) 2 else 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TileAppIcon(
    bmp: ImageBitmap?,
    label: String,
    spoken: String,
    iconSize: Dp,
    mono: Boolean,
    bare: Boolean,
) {
    when {
        bare && (mono || bmp == null) ->
            IconBadge(iconSize) {
                if (bmp != null) {
                    Image(bmp, spoken, Modifier.size(iconSize * 0.75f), colorFilter = ColorFilter.tint(Palette.accent))
                } else {
                    BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = (iconSize.value * 0.35f).sp))
                }
            }
        bmp != null ->
            Image(bmp, spoken, Modifier.size(iconSize), colorFilter = if (mono) ColorFilter.tint(Palette.accent) else null)
        else ->
            Box(Modifier.size(iconSize), contentAlignment = Alignment.Center) {
                BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = (iconSize.value * 0.45f).sp))
            }
    }
}

@Composable
private fun LiveCountText(
    text: String,
    fontSize: androidx.compose.ui.unit.TextUnit,
    bare: Boolean,
) {
    BasicText(
        text = text,
        style =
            if (bare) {
                Mono.copy(
                    fontSize = fontSize,
                    fontWeight = FontWeight.Normal,
                    color = Color.White,
                    shadow = Shadow(Color.Black.copy(alpha = 0.7f), blurRadius = 8f),
                )
            } else {
                Mono.copy(
                    fontSize = fontSize,
                    fontWeight = FontWeight.Normal,
                    color = Palette.foreground,
                )
            },
        maxLines = 1,
        softWrap = false,
    )
}

internal fun formatLiveTileCount(count: Int): String = if (count > 99) "99+" else count.toString()

internal fun formatLiveAgo(
    postTimeMs: Long,
    nowMs: Long,
): String {
    val sec = ((nowMs - postTimeMs) / 1000L).coerceAtLeast(0L)
    return when {
        sec < 60L -> "now"
        sec < 3600L -> "${sec / 60L}m"
        sec < 86400L -> "${sec / 3600L}h"
        else -> "${sec / 86400L}d"
    }
}

@Composable
internal fun Modifier.notificationDot(show: Boolean): Modifier {
    if (!show) return this
    val fill = Palette.accent
    val ring = Palette.background
    return drawWithContent {
        drawContent()
        val radius = size.width * 0.114f
        val center = Offset(size.width * 0.85f, size.width * 0.15f)
        drawCircle(ring, radius * 1.25f, center)
        drawCircle(fill, radius, center)
    }
}

internal fun BoxWithConstraintsScope.showsLabel() = maxHeight > 64.dp

internal fun BoxWithConstraintsScope.tileIconSize(
    label: Boolean,
    full: Boolean = LauncherStyle.bareAppIcons,
) = min(maxWidth, maxHeight - if (label) 18.dp else 0.dp) * if (full) 0.95f else 0.85f

internal const val PausedAlpha = 0.4f
private const val LIVE_TILE_CYCLE_MS = 6_000L

@Composable
internal fun Modifier.tileFrame(focused: Boolean) =
    when {
        !LauncherStyle.bareAppIcons -> tile(focused)
        focused -> frame(LauncherStyle.focusWidth, LauncherStyle.focusBorder)
        else -> this
    }

@Composable
internal fun TileLabel(text: String) {
    BasicText(
        text,
        style =
            if (LauncherStyle.bareAppIcons) {
                Mono.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center, color = Color.White, shadow = Shadow(Color.Black.copy(alpha = 0.7f), blurRadius = 6f))
            } else {
                Mono.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center)
            },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun IconBadge(
    size: Dp,
    fill: Color = Palette.surface,
    content: @Composable BoxScope.() -> Unit,
) = Box(Modifier.size(size).clip(LauncherStyle.shape(size / 2)).background(fill), contentAlignment = Alignment.Center, content = content)

private val NON_ALNUM = Regex("[^A-Za-z0-9]+")

internal fun initials(name: String): String {
    val words = name.split(NON_ALNUM).filter { it.isNotEmpty() }
    return when {
        words.size >= 2 -> "${words[0][0]}${words[1][0]}".uppercase()
        words.isNotEmpty() -> words[0].take(2).replaceFirstChar(Char::uppercase)
        else -> "?"
    }
}
