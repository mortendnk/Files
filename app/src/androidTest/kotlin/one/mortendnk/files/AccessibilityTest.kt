/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files

import android.os.Environment
import android.view.KeyEvent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File

/**
 * Runs Google's Accessibility Test Framework over the main screens, at the normal font size and at
 * 200 %: content labels for TalkBack, touch target size, contrast, clickable items without a name.
 * Any finding fails the test.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(Parameterized::class)
class AccessibilityTest(private val fontScale: Float) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "fontScale={0}")
        fun scales() = listOf(1.0f, 2.0f)
    }

    private val ins = InstrumentationRegistry.getInstrumentation()
    private val root = File(Environment.getExternalStorageDirectory(), "0-a11y-${System.nanoTime()}") // sorts first: visible on small screens

    private fun shell(cmd: String) = ins.uiAutomation.executeShellCommand(cmd).close()

    private val setUp = object : ExternalResource() {
        override fun before() {
            val pkg = ins.targetContext.packageName
            for (op in listOf("MANAGE_EXTERNAL_STORAGE", "MANAGE_MEDIA")) shell("appops set $pkg $op allow")
            shell("pm grant $pkg android.permission.POST_NOTIFICATIONS")
            shell("settings put system font_scale $fontScale")
            root.mkdirs()
            File(root, "Holiday photos").mkdirs()
            File(root, "notes.txt").writeText("hello")
            File(root, "report.pdf").writeBytes(ByteArray(10))
        }

        override fun after() = shell("settings put system font_scale 1.0")
    }

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(setUp).around(compose)

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun check() {
        compose.waitForIdle()
        compose.onRoot().tryPerformAccessibilityChecks()
    }

    private fun back() {
        ins.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntilAtLeastOneExists(hasContentDescription("Open navigation"), 10_000)
    }

    private fun openDrawerItem(label: String) {
        compose.onNodeWithContentDescription("Open navigation").performClick()
        compose.waitUntilAtLeastOneExists(hasText(label), 10_000)
        check()
        // Small screens and large fonts push items below the fold of the scrollable drawer.
        compose.onNode(hasText(label) and hasClickAction()).performScrollTo().performClick()
    }

    @Test
    fun mainScreens() {
        compose.enableAccessibilityChecks()

        compose.waitUntilAtLeastOneExists(hasText(root.name), 20_000)
        check() // storage root
        compose.onNodeWithText(root.name).performClick()
        compose.waitUntilAtLeastOneExists(hasText("notes.txt"), 20_000)
        check() // folder with files

        compose.onNodeWithText("notes.txt").performTouchInput { longClick() }
        compose.waitUntilAtLeastOneExists(hasContentDescription("Delete permanently"), 10_000)
        check() // selection mode
        compose.onNodeWithContentDescription("Clear selection").performClick()

        compose.onNodeWithText("notes.txt").performClick()
        compose.waitUntilAtLeastOneExists(hasText("hello"), 20_000)
        check() // text viewer
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Open navigation"), 10_000)

        for (screen in listOf("Trash", "Clean up", "Settings", "Network")) {
            openDrawerItem(screen)
            compose.waitUntilAtLeastOneExists(hasText(screen), 10_000)
            check()
            if (screen != "Network") back()
        }
        compose.onNodeWithText("Add connection", useUnmergedTree = true).performClick()
        compose.waitUntilAtLeastOneExists(hasText("Protocol"), 10_000)
        check() // connection editor
    }
}
