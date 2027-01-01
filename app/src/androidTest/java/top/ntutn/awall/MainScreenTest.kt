package top.ntutn.awall

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.ntutn.awall.photos.WallpaperState
import top.ntutn.awall.ui.MainScreen
import top.ntutn.awall.ui.theme.AWallTheme

@RunWith(AndroidJUnit4::class)
class MainScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun lightThemeShowsTitleAndOpensPreviewOnClick() {
        verifyPreviewButton(darkTheme = false)
    }

    @Test
    fun darkThemeShowsTitleAndOpensPreviewOnClick() {
        verifyPreviewButton(darkTheme = true)
    }

    @Test
    fun switchesRemainIndependentAndIntervalRequiresTimer() {
        var state by mutableStateOf(WallpaperState())
        composeRule.setContent {
            AWallTheme {
                MainScreen(
                    onOpenWallpaperPreview = {},
                    wallpaperState = state,
                    onLockEnabledChanged = { state = state.copy(lockEnabled = it) },
                    onTimerEnabledChanged = { state = state.copy(timerEnabled = it) },
                )
            }
        }
        composeRule.onNodeWithText("锁屏时更换").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("lock_setting").performScrollTo().assertIsOn()
        composeRule.onNodeWithTag("timer_setting").performScrollTo().assertIsOff()
        assertAllIntervalsEnabled(false)

        composeRule.onNodeWithTag("lock_setting").performScrollTo().performClick().assertIsOff()
        composeRule.onNodeWithTag("timer_setting").performScrollTo().performClick().assertIsOn()
        composeRule.onNodeWithTag("lock_setting").assertIsOff()
        assertAllIntervalsEnabled(true)

        composeRule.onNodeWithTag("lock_setting").performScrollTo().performClick().assertIsOn()
        composeRule.onNodeWithTag("timer_setting").assertIsOn()
        composeRule.onNodeWithTag("timer_setting").performScrollTo().performClick().assertIsOff()
        composeRule.onNodeWithTag("lock_setting").assertIsOn()
        assertAllIntervalsEnabled(false)
    }

    @Test
    fun intervalChipsOfferAllSupportedDurations() {
        var state by mutableStateOf(WallpaperState(timerEnabled = true))
        composeRule.setContent {
            AWallTheme {
                MainScreen(
                    onOpenWallpaperPreview = {},
                    wallpaperState = state,
                    onIntervalChanged = { state = state.copy(intervalMillis = it.inWholeMilliseconds) },
                )
            }
        }
        listOf(
            "15 分钟" to 15.minutes,
            "30 分钟" to 30.minutes,
            "6 小时" to 6.hours,
            "24 小时" to 24.hours,
            "1 小时" to 1.hours,
        ).forEach { (label, duration) ->
            val chip = composeRule.onNodeWithTag(intervalOptionTag(duration))
            chip.performScrollTo().performClick()
            composeRule.runOnIdle { assertEquals(duration, state.interval) }
            chip.assertIsSelected()
            composeRule.onNodeWithText("更换间隔：$label").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun settingsStayInteractiveDuringSaveAndShowOnlyCommittedValues() {
        var committedState by mutableStateOf(WallpaperState())
        var saving by mutableStateOf(false)
        var requestedTimerValue: Boolean? = null
        var requestedNightDimming: Boolean? = null
        var requestedLockValue: Boolean? = null
        var directoryRequests = 0
        composeRule.setContent {
            AWallTheme {
                MainScreen(
                    onOpenWallpaperPreview = {},
                    onSelectDirectory = { directoryRequests++ },
                    wallpaperState = committedState,
                    savingSettings = saving,
                    onTimerEnabledChanged = { requestedTimerValue = it },
                    onNightDimmingEnabledChanged = {
                        requestedNightDimming = it
                        saving = true
                    },
                    onLockEnabledChanged = { requestedLockValue = it },
                )
            }
        }
        composeRule.onNodeWithTag("timer_setting").performScrollTo().performClick().assertIsOff()
        composeRule.runOnIdle {
            assertEquals(true, requestedTimerValue)
            committedState = committedState.copy(timerEnabled = true)
        }
        composeRule.onNodeWithTag("timer_setting").assertIsOn()
        composeRule.onNodeWithTag("night_dimming_setting").performScrollTo().performClick().assertIsOff()
        composeRule.runOnIdle {
            assertEquals(true, requestedNightDimming)
        }
        composeRule.onNodeWithTag("night_dimming_setting").assertIsEnabled()
        composeRule.onNodeWithTag("lock_setting").performScrollTo().assertIsEnabled()
            .performClick().assertIsOn()
        composeRule.onNodeWithTag("timer_setting").assertIsEnabled().assertIsOn()
        composeRule.onNodeWithTag(intervalOptionTag(1.hours)).performScrollTo().assertIsEnabled()
        composeRule.onNodeWithTag("background_random_rectangles").performScrollTo()
            .assertIsEnabled().assertIsSelected()
        composeRule.onNodeWithTag("background_blurred_photo").assertIsEnabled().assertIsNotSelected()
        composeRule.onNodeWithText("选择照片目录").performScrollTo().assertIsEnabled().performClick()
        composeRule.runOnIdle {
            assertEquals(false, requestedLockValue)
            assertEquals(1, directoryRequests)
            committedState = committedState.copy(nightDimmingEnabled = true, lockEnabled = false)
            saving = false
        }
        composeRule.onNodeWithTag("night_dimming_setting").performScrollTo().assertIsOn()
        composeRule.onNodeWithTag("lock_setting").performScrollTo().assertIsOff()
        composeRule.onNodeWithTag("timer_setting").performScrollTo().assertIsOn()
    }

    @Test
    fun loadingDirectorySelectionAndReadErrorsDisableEditing() {
        var state by mutableStateOf<WallpaperState?>(null)
        var selecting by mutableStateOf(false)
        var storageError by mutableStateOf(false)
        var retries = 0
        composeRule.setContent {
            AWallTheme {
                MainScreen(
                    onOpenWallpaperPreview = {},
                    wallpaperState = state,
                    selecting = selecting,
                    storageError = storageError,
                    onRetryLoading = { retries++ },
                )
            }
        }
        composeRule.onNodeWithTag("lock_setting").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("timer_setting").performScrollTo().assertIsNotEnabled()
        assertAllIntervalsEnabled(false)
        composeRule.onNodeWithTag("night_dimming_setting").performScrollTo().assertIsNotEnabled()

        composeRule.runOnIdle {
            state = WallpaperState(timerEnabled = true)
            selecting = true
        }
        composeRule.onNodeWithText("选择照片目录").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("lock_setting").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("timer_setting").performScrollTo().assertIsNotEnabled()
        assertAllIntervalsEnabled(false)
        composeRule.onNodeWithTag("night_dimming_setting").performScrollTo().assertIsNotEnabled()

        composeRule.runOnIdle {
            selecting = false
            storageError = true
        }
        composeRule.onNodeWithText("暂时无法读取设置，请重试。").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("重试").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, retries) }
        composeRule.onNodeWithTag("timer_setting").performScrollTo().assertIsNotEnabled()
    }

    @Test fun backgroundSelectionWaitsForPersistenceAndSupportsDisabledState() {
        var state by mutableStateOf(WallpaperState())
        var selecting by mutableStateOf(false)
        var requested: String? = null
        composeRule.setContent {
            AWallTheme {
                MainScreen(onOpenWallpaperPreview = {}, wallpaperState = state, selecting = selecting,
                    onBackgroundStyleChanged = { requested = it })
            }
        }
        composeRule.onNodeWithTag("background_random_rectangles").performScrollTo()
            .assertIsSelected().performClick()
        composeRule.runOnIdle { assertEquals(null, requested) }
        composeRule.onNodeWithTag("background_blurred_photo").performScrollTo().performClick().assertIsNotSelected()
        composeRule.runOnIdle {
            assertEquals("blurred_photo", requested)
            state = state.copy(backgroundStyle = requested!!)
        }
        composeRule.onNodeWithTag("background_blurred_photo").assertIsSelected()
        composeRule.onNodeWithTag("background_random_rectangles").assertIsNotSelected()
        composeRule.runOnIdle { selecting = true }
        composeRule.onNodeWithTag("background_blurred_photo").assertIsNotEnabled()
    }

    @Test fun photoColorBackgroundOptionsWaitForCommittedStateAndDisableOnReadError() {
        var state by mutableStateOf(WallpaperState())
        var storageError by mutableStateOf(false)
        var requested: String? = null
        composeRule.setContent {
            AWallTheme {
                MainScreen(onOpenWallpaperPreview = {}, wallpaperState = state, storageError = storageError,
                    onBackgroundStyleChanged = { requested = it })
            }
        }
        for (style in listOf("dark_texture", "low_poly")) {
            composeRule.onNodeWithTag("background_$style").performScrollTo().performClick().assertIsNotSelected()
            composeRule.runOnIdle {
                assertEquals(style, requested)
                state = state.copy(backgroundStyle = style)
            }
            composeRule.onNodeWithTag("background_$style").assertIsSelected()
        }
        composeRule.runOnIdle { storageError = true }
        composeRule.onNodeWithTag("background_dark_texture").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("background_low_poly").performScrollTo().assertIsNotEnabled().assertIsSelected()
    }

    private fun verifyPreviewButton(darkTheme: Boolean) {
        var previewRequests = 0
        var previewModeRequests = 0
        composeRule.setContent {
            AWallTheme(darkTheme = darkTheme) {
                MainScreen(
                    onOpenWallpaperPreview = { previewRequests++ },
                    onOpenPreviewMode = { previewModeRequests++ },
                )
            }
        }
        composeRule.onNodeWithText("AWell").assertIsDisplayed()
        composeRule.onNodeWithText("预览模式").assertIsDisplayed().performClick()
        composeRule.onNodeWithContentDescription("壁纸预览画面").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText("设置动态壁纸").assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(2, previewModeRequests)
            assertEquals(1, previewRequests)
        }
    }

    private fun assertAllIntervalsEnabled(expectedEnabled: Boolean) {
        listOf(15.minutes, 30.minutes, 1.hours, 6.hours, 24.hours).forEach { duration ->
            val node = composeRule.onNodeWithTag(intervalOptionTag(duration)).performScrollTo()
            if (expectedEnabled) node.assertIsEnabled() else node.assertIsNotEnabled()
        }
    }

    private fun intervalOptionTag(duration: Duration): String = "interval_option_${duration.inWholeMinutes}"
}
