/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files

import android.os.Environment
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Without "All files access" the app shows its explanation screen instead of an empty or broken
 * browser, and continues normally once the access is granted.
 *
 * Android kills the app process (and with it this test) when the access is *revoked*, so the test
 * cannot take it away itself: it needs a fresh install where the access was never granted and is
 * skipped otherwise. CI runs it on its own first (`connectedDebugAndroidTest` uninstalls the app
 * after each run).
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PermissionDeniedTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val pkg = ins.targetContext.packageName

    private fun appops(mode: String) = ins.uiAutomation.executeShellCommand("appops set $pkg MANAGE_EXTERNAL_STORAGE $mode").close()

    private val neverGranted = object : ExternalResource() {
        override fun before() = assumeFalse("access already granted; needs a fresh install", Environment.isExternalStorageManager())
    }

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(neverGranted).around(compose)

    @Test
    fun explainsAndRecoversAfterGrant() {
        compose.waitUntilAtLeastOneExists(hasText("Allow access to your files"), 20_000)
        compose.onNodeWithText("Grant access").assertExists()

        appops("allow")
        // Otherwise the system's notification prompt covers the app after the grant.
        ins.uiAutomation.executeShellCommand("pm grant $pkg android.permission.POST_NOTIFICATIONS").close()
        compose.activityRule.scenario.recreate()
        // Right after recreating there is briefly no Compose hierarchy at all.
        compose.waitUntil(20_000) {
            runCatching { compose.onAllNodes(hasText("Download")).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
        }
        compose.onNodeWithText("Allow access to your files").assertDoesNotExist()
    }
}
