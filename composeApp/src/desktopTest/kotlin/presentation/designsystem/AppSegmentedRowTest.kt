package io.github.vrcmteam.vrcm.presentation.designsystem

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 分段行布局回归：未显式指定宽度时，CJK 等可内部断行的标签必须保持单行完整显示，
 * 同时继续受窄父容器约束，并在传入 fillMaxWidth 时占满父宽。
 */
@OptIn(ExperimentalTestApi::class)
class AppSegmentedRowTest {

    @Test
    fun unconstrainedSegmentedRowKeepsChineseLabelsOnSingleLine() = runDesktopComposeUiTest(width = 400, height = 200) {
        val layouts = arrayOfNulls<TextLayoutResult>(2)
        val labels = listOf("竖屏", "横屏")
        var selected by mutableIntStateOf(0)

        setContent {
            AppTheme(dark = false, accessibility = AccessibilityPrefs.None) {
                Column(
                    modifier = Modifier.width(400.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AppSegmentedRow {
                        labels.forEachIndexed { index, label ->
                            AppSegment(
                                selected = selected == index,
                                onClick = { selected = index },
                            ) {
                                AppText(
                                    text = label,
                                    onTextLayout = { layouts[index] = it },
                                )
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()

        labels.forEachIndexed { index, label ->
            val result = assertNotNull(layouts[index], "$label should be measured")
            assertEquals(1, result.lineCount, "$label wrapped into ${result.lineCount} lines")
            assertFalse(result.hasVisualOverflow, "$label had visual overflow")
        }

        onNodeWithText("横屏").performClick()
        waitForIdle()

        labels.forEachIndexed { index, label ->
            val result = assertNotNull(layouts[index], "$label should be measured after selection change")
            assertEquals(1, result.lineCount, "$label wrapped into ${result.lineCount} lines after selection change")
            assertFalse(result.hasVisualOverflow, "$label had visual overflow after selection change")
        }
    }

    @Test
    fun unconstrainedSegmentedRowKeepsJapaneseLabelsOnSingleLine() = runDesktopComposeUiTest(width = 400, height = 200) {
        val layouts = arrayOfNulls<TextLayoutResult>(2)
        val labels = listOf("縦向き", "横向き")
        var selected by mutableIntStateOf(0)

        setContent {
            AppTheme(dark = false, accessibility = AccessibilityPrefs.None) {
                Column(
                    modifier = Modifier.width(400.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AppSegmentedRow {
                        labels.forEachIndexed { index, label ->
                            AppSegment(
                                selected = selected == index,
                                onClick = { selected = index },
                            ) {
                                AppText(
                                    text = label,
                                    onTextLayout = { layouts[index] = it },
                                )
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()

        labels.forEachIndexed { index, label ->
            val result = assertNotNull(layouts[index], "$label should be measured")
            assertEquals(1, result.lineCount, "$label wrapped into ${result.lineCount} lines")
            assertFalse(result.hasVisualOverflow, "$label had visual overflow")
        }
    }

    @Test
    fun narrowContainerStillConstrainsSegmentedRowWidth() = runDesktopComposeUiTest(width = 300, height = 200) {
        setContent {
            AppTheme(dark = false, accessibility = AccessibilityPrefs.None) {
                Column(modifier = Modifier.width(100.dp)) {
                    AppSegmentedRow(modifier = Modifier.testTag(RowTag)) {
                        listOf("超长分段标签一", "超长分段标签二").forEachIndexed { index, label ->
                            AppSegment(
                                selected = index == 0,
                                onClick = {},
                            ) {
                                AppText(text = label)
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()

        val measuredWidth = onNodeWithTag(RowTag).getBoundsInRoot().width
        assertTrue(measuredWidth <= 100.dp + 0.5.dp, "expected width <= 100.dp, got $measuredWidth")
    }

    @Test
    fun fillMaxWidthModifierOccupiesParentWidth() = runDesktopComposeUiTest(width = 400, height = 200) {
        setContent {
            AppTheme(dark = false, accessibility = AccessibilityPrefs.None) {
                Column(modifier = Modifier.width(300.dp)) {
                    AppSegmentedRow(modifier = Modifier.fillMaxWidth().testTag(RowTag)) {
                        listOf("竖屏", "横屏").forEachIndexed { index, label ->
                            AppSegment(
                                selected = index == 0,
                                onClick = {},
                            ) {
                                AppText(text = label)
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()

        val measuredWidth = onNodeWithTag(RowTag).getBoundsInRoot().width
        assertTrue(abs(measuredWidth.value - 300f) <= 1f, "expected width ~300.dp, got $measuredWidth")
    }
}

private const val RowTag = "segmented-row"
