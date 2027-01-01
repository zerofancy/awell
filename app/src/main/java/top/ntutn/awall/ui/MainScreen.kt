package top.ntutn.awall.ui

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import top.ntutn.awall.R
import top.ntutn.awall.photos.BackgroundStyle
import top.ntutn.awall.photos.DEFAULT_INTERVAL
import top.ntutn.awall.photos.DirectoryStatus
import top.ntutn.awall.photos.DirectoryUiState
import top.ntutn.awall.photos.PhotoDirectory
import top.ntutn.awall.photos.WallpaperState
import top.ntutn.awall.ui.theme.AWallTheme

private data class BackgroundOption(
    val value: String,
    val titleRes: Int,
    val hintRes: Int,
)

private val backgroundOptions = listOf(
    BackgroundOption(BackgroundStyle.RANDOM_RECTANGLES, R.string.background_random, R.string.background_random_hint),
    BackgroundOption(BackgroundStyle.BLURRED_PHOTO, R.string.background_blurred, R.string.background_blurred_hint),
    BackgroundOption(BackgroundStyle.DARK_TEXTURE, R.string.background_dark_texture, R.string.background_dark_texture_hint),
    BackgroundOption(BackgroundStyle.LOW_POLY, R.string.background_low_poly, R.string.background_low_poly_hint),
)

private val intervalOptions = listOf(
    15.minutes to R.string.interval_15_minutes,
    30.minutes to R.string.interval_30_minutes,
    DEFAULT_INTERVAL to R.string.interval_1_hour,
    6.hours to R.string.interval_6_hours,
    24.hours to R.string.interval_24_hours,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    onOpenWallpaperPreview: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenPreviewMode: () -> Unit = {},
    directoryState: DirectoryUiState = DirectoryUiState(),
    selecting: Boolean = false,
    onSelectDirectory: () -> Unit = {},
    wallpaperState: WallpaperState? = null,
    savingSettings: Boolean = false,
    storageError: Boolean = false,
    onBackgroundStyleChanged: (String) -> Unit = {},
    onLockEnabledChanged: (Boolean) -> Unit = {},
    onTimerEnabledChanged: (Boolean) -> Unit = {},
    onIntervalChanged: (Duration) -> Unit = {},
    onRetryLoading: () -> Unit = {},
    onNightDimmingEnabledChanged: (Boolean) -> Unit = {},
    appUpdateContent: @Composable () -> Unit = {},
) {
    val canEditSettings = wallpaperState != null && !storageError && !selecting
    val activeStyle = wallpaperState?.backgroundStyle ?: BackgroundStyle.RANDOM_RECTANGLES
    val nightDimmingEnabled = wallpaperState?.nightDimmingEnabled ?: false
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(R.string.app_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = {
            BottomActionBar(
                onOpenPreviewMode = onOpenPreviewMode,
                onOpenWallpaperPreview = onOpenWallpaperPreview,
            )
        },
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .consumeWindowInsets(contentPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (storageError) {
                SettingsErrorBanner(
                    retryEnabled = !savingSettings && !selecting,
                    onRetryLoading = onRetryLoading,
                )
            } else if (wallpaperState == null) {
                SettingsLoadingBanner()
            }

            HeroDirectoryCard(
                directoryState = directoryState,
                backgroundStyle = activeStyle,
                nightDimmingEnabled = nightDimmingEnabled,
                canEditSettings = canEditSettings,
                onSelectDirectory = onSelectDirectory,
                onOpenPreviewMode = onOpenPreviewMode,
            )

            AppearanceCard(
                style = activeStyle,
                nightDimmingEnabled = nightDimmingEnabled,
                enabled = canEditSettings,
                onBackgroundStyleChanged = onBackgroundStyleChanged,
                onNightDimmingEnabledChanged = onNightDimmingEnabledChanged,
            )

            RotationCard(
                lockEnabled = wallpaperState?.lockEnabled ?: true,
                timerEnabled = wallpaperState?.timerEnabled ?: false,
                interval = wallpaperState?.interval ?: DEFAULT_INTERVAL,
                enabled = canEditSettings,
                onLockEnabledChanged = onLockEnabledChanged,
                onTimerEnabledChanged = onTimerEnabledChanged,
                onIntervalChanged = onIntervalChanged,
            )

            appUpdateContent()
        }
    }
}

@Composable
private fun SettingsErrorBanner(
    retryEnabled: Boolean,
    onRetryLoading: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_load_failed),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(
                onClick = onRetryLoading,
                enabled = retryEnabled,
            ) {
                Text(stringResource(R.string.retry_settings))
            }
        }
    }
}

@Composable
private fun SettingsLoadingBanner() {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
            )
            Text(
                text = stringResource(R.string.settings_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HeroDirectoryCard(
    directoryState: DirectoryUiState,
    backgroundStyle: String,
    nightDimmingEnabled: Boolean,
    canEditSettings: Boolean,
    onSelectDirectory: () -> Unit,
    onOpenPreviewMode: () -> Unit,
) {
    val hasPhotos = directoryState.directory != null &&
        directoryState.status != DirectoryStatus.EMPTY &&
        directoryState.status != DirectoryStatus.UNDECODABLE
    val statusMessageRes = when (directoryState.status) {
        DirectoryStatus.UNSELECTED -> R.string.directory_hint
        DirectoryStatus.SCANNING -> R.string.directory_scanning
        DirectoryStatus.READY -> R.string.directory_ready
        DirectoryStatus.EMPTY, DirectoryStatus.UNDECODABLE -> R.string.directory_empty
        DirectoryStatus.INACCESSIBLE -> R.string.directory_inaccessible
        DirectoryStatus.RETRY -> R.string.directory_retry
    }
    val previewDescription = stringResource(R.string.wallpaper_preview_surface_description)

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(92.dp)
                    .height(162.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .semantics { contentDescription = previewDescription }
                    .clickable(role = Role.Button, onClick = onOpenPreviewMode),
            ) {
                WallpaperStyleCanvas(
                    style = backgroundStyle,
                    nightDimming = nightDimmingEnabled,
                    showPhoto = hasPhotos,
                    modifier = Modifier.fillMaxSize(),
                )
                if (nightDimmingEnabled) {
                    Text(
                        text = stringResource(R.string.night_dimming_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFDBE4FF),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .background(Color(0xBF0A0E1A), RoundedCornerShape(999.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.photo_directory_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DirectoryStatusBadge(directoryState)
                }

                Text(
                    text = directoryState.directory?.name ?: stringResource(R.string.directory_not_selected),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Text(
                    text = stringResource(statusMessageRes, directoryState.count),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (directoryState.partial) {
                    Text(
                        text = stringResource(R.string.directory_partial),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Text(
                    text = stringResource(R.string.photo_wallpaper_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val buttonLabel = stringResource(
                    if (directoryState.directory == null) R.string.select_directory else R.string.change_directory,
                )
                if (directoryState.directory == null) {
                    Button(
                        onClick = onSelectDirectory,
                        enabled = canEditSettings,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(buttonLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    FilledTonalButton(
                        onClick = onSelectDirectory,
                        enabled = canEditSettings,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(buttonLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectoryStatusBadge(directoryState: DirectoryUiState) {
    val (containerColor, contentColor, label) = when (directoryState.status) {
        DirectoryStatus.READY -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            stringResource(R.string.directory_badge_count, directoryState.count),
        )
        DirectoryStatus.SCANNING -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            stringResource(R.string.directory_badge_scanning),
        )
        DirectoryStatus.UNSELECTED -> Triple(
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
            stringResource(R.string.directory_badge_unselected),
        )
        DirectoryStatus.EMPTY, DirectoryStatus.UNDECODABLE -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            stringResource(R.string.directory_badge_empty),
        )
        DirectoryStatus.INACCESSIBLE -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            stringResource(R.string.directory_badge_inaccessible),
        )
        DirectoryStatus.RETRY -> Triple(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            stringResource(R.string.directory_badge_retry),
        )
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun AppearanceCard(
    style: String,
    nightDimmingEnabled: Boolean,
    enabled: Boolean,
    onBackgroundStyleChanged: (String) -> Unit,
    onNightDimmingEnabledChanged: (Boolean) -> Unit,
) {
    val normalizedStyle = BackgroundStyle.normalize(style)
    val selectedOption = backgroundOptions.firstOrNull { it.value == normalizedStyle }
        ?: backgroundOptions.first()

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.background_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(selectedOption.hintRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                backgroundOptions.chunked(2).forEach { rowOptions ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        rowOptions.forEach { option ->
                            PortraitBackgroundStyleCard(
                                option = option,
                                selected = normalizedStyle == option.value,
                                enabled = enabled,
                                onSelect = {
                                    if (normalizedStyle != option.value) {
                                        onBackgroundStyleChanged(option.value)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            SettingSwitch(
                label = stringResource(R.string.night_dimming),
                hint = stringResource(R.string.night_dimming_hint),
                checked = nightDimmingEnabled,
                enabled = enabled,
                tag = "night_dimming_setting",
                onCheckedChange = onNightDimmingEnabledChanged,
            )
        }
    }
}

@Composable
private fun PortraitBackgroundStyleCard(
    option: BackgroundOption,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(18.dp)
    val previewShape = RoundedCornerShape(12.dp)
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    val borderStroke = if (selected) {
        BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    }
    val labelColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        shape = cardShape,
        color = containerColor,
        border = borderStroke,
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(cardShape)
            .testTag("background_${option.value}")
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onSelect,
            ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(76.dp)
                    .aspectRatio(9f / 15f)
                    .clip(previewShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), previewShape),
            ) {
                WallpaperStyleCanvas(
                    style = option.value,
                    nightDimming = false,
                    showPhoto = true,
                    modifier = Modifier.fillMaxSize(),
                )
                if (selected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(5.dp)
                            .size(20.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        SelectionCheckBadge(
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

            Text(
                text = stringResource(option.titleRes),
                style = MaterialTheme.typography.labelLarge,
                color = labelColor,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RotationCard(
    lockEnabled: Boolean,
    timerEnabled: Boolean,
    interval: Duration,
    enabled: Boolean,
    onLockEnabledChanged: (Boolean) -> Unit,
    onTimerEnabledChanged: (Boolean) -> Unit,
    onIntervalChanged: (Duration) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.automatic_rotation_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )

            SettingSwitch(
                label = stringResource(R.string.rotate_on_lock),
                hint = stringResource(R.string.rotate_on_lock_hint),
                checked = lockEnabled,
                enabled = enabled,
                tag = "lock_setting",
                onCheckedChange = onLockEnabledChanged,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            SettingSwitch(
                label = stringResource(R.string.rotate_on_timer),
                hint = stringResource(R.string.rotate_on_timer_hint),
                checked = timerEnabled,
                enabled = enabled,
                tag = "timer_setting",
                onCheckedChange = onTimerEnabledChanged,
            )

            IntervalSetting(
                interval = interval,
                enabled = enabled && timerEnabled,
                onIntervalChanged = onIntervalChanged,
            )

            Text(
                text = stringResource(R.string.automatic_rotation_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingSwitch(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit,
    hint: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                },
            )
            hint?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.5f),
                )
            }
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun IntervalSetting(
    interval: Duration,
    enabled: Boolean,
    onIntervalChanged: (Duration) -> Unit,
) {
    val selected = intervalOptions.firstOrNull { it.first == interval }
        ?: (DEFAULT_INTERVAL to R.string.interval_1_hour)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.rotation_interval, stringResource(selected.second)),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("interval_setting")
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            intervalOptions.forEach { (duration, label) ->
                val isSelected = selected.first == duration
                FilterChip(
                    selected = isSelected,
                    onClick = { if (!isSelected) onIntervalChanged(duration) },
                    enabled = enabled,
                    label = { Text(stringResource(label)) },
                    modifier = Modifier.testTag("interval_option_${duration.inWholeMinutes}"),
                )
            }
        }
    }
}

@Composable
private fun BottomActionBar(
    onOpenPreviewMode: () -> Unit,
    onOpenWallpaperPreview: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = onOpenPreviewMode,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.preview_mode_button))
                }
                Button(
                    onClick = onOpenWallpaperPreview,
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.wallpaper_preview_button))
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MainScreenPreview() {
    AWallTheme {
        MainScreen(
            onOpenWallpaperPreview = {},
            directoryState = DirectoryUiState(
                directory = PhotoDirectory(android.net.Uri.EMPTY, "旅拍精选"),
                status = DirectoryStatus.READY,
                count = 128,
            ),
            wallpaperState = WallpaperState(
                backgroundStyle = BackgroundStyle.LOW_POLY,
                timerEnabled = true,
            ),
        )
    }
}
