package com.synq.widgets.music

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.synq.MainActivity
import com.synq.R
import com.synq.widgets.SynqWidgetTheme
import com.synq.widgets.WidgetEntryPoint
import com.synq.widgets.WidgetPalette
import dagger.hilt.android.EntryPointAccessors

class MusicGlanceWidget : GlanceAppWidget() {

    companion object {
        const val EXTRA_OPEN_PLAYER = "extra_open_player"
        val TWO_ROW_MIN_HEIGHT = 105.dp
        val FIVE_COL_MIN_WIDTH = 296.dp
    }

    // Use Exact sizing so 1-row heights (< 68dp) never fall back to a smaller width bucket
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            WidgetEntryPoint::class.java
        )
        val store = entryPoint.widgetStateStore()
        val themePrefs = entryPoint.themePreferences()

        val initialSnapshot = store.readMusicSnapshot()
        val initialIsDark = themePrefs.isDarkTheme.value

        provideContent {
            val snapshot by store.musicSnapshotFlow.collectAsState(initial = initialSnapshot)
            val isDark by themePrefs.isDarkTheme.collectAsState(initial = initialIsDark)
            val palette = SynqWidgetTheme.palette(isDark)
            val artworkBitmap = remember(snapshot.artworkFilePath) {
                store.loadArtworkBitmap(snapshot.artworkFilePath)
            }
            val openAppAction = openPlayerAction(context)

            MusicWidgetContent(
                snapshot = snapshot,
                artworkBitmap = artworkBitmap,
                palette = palette,
                openAppAction = openAppAction,
            )
        }
    }

    private fun openPlayerAction(context: Context): Action {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("synq://music/player")
            putExtra(EXTRA_OPEN_PLAYER, true)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return actionStartActivity(intent)
    }
}

@Composable
private fun MusicWidgetContent(
    snapshot: MusicWidgetSnapshot,
    artworkBitmap: Bitmap?,
    palette: WidgetPalette,
    openAppAction: Action,
) {
    val size = LocalSize.current
    val isTwoRow = size.height >= MusicGlanceWidget.TWO_ROW_MIN_HEIGHT
    val showSkipsOnSingleRow = size.width >= MusicGlanceWidget.FIVE_COL_MIN_WIDTH

    val boxModifier = GlanceModifier
        .fillMaxSize()
        .cornerRadius(20.dp)
        .background(palette.surfaceProvider)
        .let { if (!snapshot.hasTrack) it.clickable(openAppAction) else it }
        .padding(
            horizontal = 12.dp,
            vertical = if (isTwoRow) 10.dp else 6.dp
        )

    Box(
        modifier = boxModifier,
        contentAlignment = Alignment.CenterStart,
    ) {
        if (!snapshot.hasTrack) {
            EmptyMusicContent(
                palette = palette,
                openAppAction = openAppAction,
            )
        } else if (isTwoRow) {
            TwoRowMusicContent(
                snapshot = snapshot,
                artworkBitmap = artworkBitmap,
                palette = palette,
                openAppAction = openAppAction,
            )
        } else {
            SingleRowMusicContent(
                snapshot = snapshot,
                artworkBitmap = artworkBitmap,
                palette = palette,
                showSkipButtons = showSkipsOnSingleRow,
                openAppAction = openAppAction,
            )
        }
    }
}

@Composable
private fun SingleRowMusicContent(
    snapshot: MusicWidgetSnapshot,
    artworkBitmap: Bitmap?,
    palette: WidgetPalette,
    showSkipButtons: Boolean,
    openAppAction: Action,
) {
    val controlsEnabled = !snapshot.isInJam
    Row(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = GlanceModifier
                .defaultWeight()
                .clickable(openAppAction),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtworkThumb(
                bitmap = artworkBitmap,
                size = 40.dp,
                palette = palette,
            )
            Spacer(modifier = GlanceModifier.width(10.dp))
            Column(
                modifier = GlanceModifier.defaultWeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = snapshot.title,
                    style = TextStyle(
                        color = palette.onSurfaceProvider,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
                Spacer(modifier = GlanceModifier.height(1.dp))
                Text(
                    text = when {
                        snapshot.isInJam -> "Jam active • ${snapshot.artist}"
                        snapshot.isIdleResume && !snapshot.isPlaying -> "Resume • ${snapshot.artist}"
                        else -> snapshot.artist
                    },
                    style = TextStyle(
                        color = palette.onSurfaceVariantProvider,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Normal,
                    ),
                    maxLines = 1,
                )
            }
        }
        Spacer(modifier = GlanceModifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showSkipButtons) {
                SecondaryControlButton(
                    iconRes = R.drawable.ic_widget_prev,
                    contentDescription = "Previous track",
                    palette = palette,
                    enabled = controlsEnabled,
                    onClick = actionRunCallback<PreviousTrackAction>(),
                )
                Spacer(modifier = GlanceModifier.width(6.dp))
            }
            PrimaryPlayPauseButton(
                isPlaying = snapshot.isPlaying,
                palette = palette,
                size = 36.dp,
                enabled = controlsEnabled,
                onClick = actionRunCallback<TogglePlayPauseAction>(),
            )
            if (showSkipButtons) {
                Spacer(modifier = GlanceModifier.width(6.dp))
                SecondaryControlButton(
                    iconRes = R.drawable.ic_widget_next,
                    contentDescription = "Next track",
                    palette = palette,
                    enabled = controlsEnabled,
                    onClick = actionRunCallback<NextTrackAction>(),
                )
            }
        }
    }
}

@Composable
private fun TwoRowMusicContent(
    snapshot: MusicWidgetSnapshot,
    artworkBitmap: Bitmap?,
    palette: WidgetPalette,
    openAppAction: Action,
) {
    val controlsEnabled = !snapshot.isInJam
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .defaultWeight()
                .clickable(openAppAction),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_notification),
                    contentDescription = "Synq",
                    modifier = GlanceModifier.size(13.dp),
                    colorFilter = ColorFilter.tint(palette.musicAccentProvider),
                )
                Spacer(modifier = GlanceModifier.width(6.dp))
                Text(
                    text = when {
                        snapshot.isInJam -> "JAM ACTIVE • OPEN APP"
                        snapshot.isPlaying -> "NOW PLAYING"
                        snapshot.isIdleResume -> "RESUME LAST PLAYED"
                        else -> "PAUSED"
                    },
                    style = TextStyle(
                        color = if (snapshot.isPlaying && !snapshot.isInJam) {
                            palette.musicAccentProvider
                        } else {
                            palette.onSurfaceVariantProvider
                        },
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }

            Spacer(modifier = GlanceModifier.height(6.dp))

            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .defaultWeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArtworkThumb(
                    bitmap = artworkBitmap,
                    size = 46.dp,
                    palette = palette,
                )
                Spacer(modifier = GlanceModifier.width(10.dp))
                Column(
                    modifier = GlanceModifier.defaultWeight(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = snapshot.title,
                        style = TextStyle(
                            color = palette.onSurfaceProvider,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = snapshot.artist,
                        style = TextStyle(
                            color = palette.onSurfaceVariantProvider,
                            fontSize = 12.sp,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(modifier = GlanceModifier.height(6.dp))

        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SecondaryControlButton(
                iconRes = R.drawable.ic_widget_prev,
                contentDescription = "Previous track",
                palette = palette,
                size = 34.dp,
                enabled = controlsEnabled,
                onClick = actionRunCallback<PreviousTrackAction>(),
            )
            Spacer(modifier = GlanceModifier.width(16.dp))
            PrimaryPlayPauseButton(
                isPlaying = snapshot.isPlaying,
                palette = palette,
                size = 40.dp,
                enabled = controlsEnabled,
                onClick = actionRunCallback<TogglePlayPauseAction>(),
            )
            Spacer(modifier = GlanceModifier.width(16.dp))
            SecondaryControlButton(
                iconRes = R.drawable.ic_widget_next,
                contentDescription = "Next track",
                palette = palette,
                size = 34.dp,
                enabled = controlsEnabled,
                onClick = actionRunCallback<NextTrackAction>(),
            )
        }
    }
}

@Composable
private fun EmptyMusicContent(
    palette: WidgetPalette,
    openAppAction: Action,
) {
    Row(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = GlanceModifier
                .size(40.dp)
                .cornerRadius(12.dp)
                .background(palette.surfaceElevatedProvider),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_music_note),
                contentDescription = "Music",
                modifier = GlanceModifier.size(20.dp),
                colorFilter = ColorFilter.tint(palette.musicAccentProvider),
            )
        }
        Spacer(modifier = GlanceModifier.width(10.dp))
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = "Synq Music",
                style = TextStyle(
                    color = palette.onSurfaceProvider,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
            Spacer(modifier = GlanceModifier.height(1.dp))
            Text(
                text = "Tap to discover and play tracks",
                style = TextStyle(
                    color = palette.onSurfaceVariantProvider,
                    fontSize = 11.sp,
                ),
                maxLines = 1,
            )
        }
        Spacer(modifier = GlanceModifier.width(8.dp))
        Box(
            modifier = GlanceModifier
                .size(36.dp)
                .cornerRadius(18.dp)
                .background(palette.musicAccentProvider)
                .clickable(openAppAction),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_play),
                contentDescription = "Open Synq Music",
                modifier = GlanceModifier.size(18.dp),
                colorFilter = ColorFilter.tint(palette.onMusicAccentProvider),
            )
        }
    }
}

@Composable
private fun ArtworkThumb(
    bitmap: Bitmap?,
    size: Dp,
    palette: WidgetPalette,
) {
    Box(
        modifier = GlanceModifier
            .size(size)
            .cornerRadius(10.dp)
            .background(palette.surfaceElevatedProvider),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                provider = ImageProvider(bitmap),
                contentDescription = "Album artwork",
                modifier = GlanceModifier
                    .fillMaxSize()
                    .cornerRadius(10.dp),
                contentScale = ContentScale.Crop,
            )
        } else {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_music_note),
                contentDescription = "Album artwork",
                modifier = GlanceModifier.size(20.dp),
                colorFilter = ColorFilter.tint(palette.musicAccentProvider),
            )
        }
    }
}

@Composable
private fun PrimaryPlayPauseButton(
    isPlaying: Boolean,
    palette: WidgetPalette,
    size: Dp = 36.dp,
    enabled: Boolean = true,
    onClick: Action,
) {
    val baseModifier = GlanceModifier
        .size(size)
        .cornerRadius(size / 2)
        .background(if (enabled) palette.musicAccentProvider else palette.surfaceChipProvider)
    val modifier = if (enabled) baseModifier.clickable(onClick) else baseModifier

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = ImageProvider(
                if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
            ),
            contentDescription = if (isPlaying) "Pause" else "Play",
            modifier = GlanceModifier.size(18.dp),
            colorFilter = ColorFilter.tint(
                if (enabled) palette.onMusicAccentProvider else palette.onSurfaceVariantProvider
            ),
        )
    }
}

@Composable
private fun SecondaryControlButton(
    iconRes: Int,
    contentDescription: String,
    palette: WidgetPalette,
    size: Dp = 30.dp,
    enabled: Boolean = true,
    onClick: Action,
) {
    val baseModifier = GlanceModifier
        .size(size)
        .cornerRadius(size / 2)
        .background(if (enabled) palette.surfaceElevatedProvider else palette.surfaceChipProvider)
    val modifier = if (enabled) baseModifier.clickable(onClick) else baseModifier

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = ImageProvider(iconRes),
            contentDescription = contentDescription,
            modifier = GlanceModifier.size(16.dp),
            colorFilter = ColorFilter.tint(
                if (enabled) palette.onSurfaceProvider else palette.onSurfaceVariantProvider
            ),
        )
    }
}
