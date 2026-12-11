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
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * Opens every sample file from `core/testing/fixtures` (packaged as test assets) in the app's own
 * viewer and checks what is shown: the content for valid files, a message for damaged ones, never a
 * crash. The labels are the English strings; the emulator runs in English.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ViewerFixturesTest {
    private val root = File(Environment.getExternalStorageDirectory(), "files-viewertest-${System.nanoTime()}")

    private val setUp = object : ExternalResource() {
        override fun before() {
            val ins = InstrumentationRegistry.getInstrumentation()
            val pkg = ins.targetContext.packageName
            for (op in listOf("MANAGE_EXTERNAL_STORAGE", "MANAGE_MEDIA")) {
                ins.uiAutomation.executeShellCommand("appops set $pkg $op allow").close()
            }
            ins.uiAutomation.executeShellCommand("pm grant $pkg android.permission.POST_NOTIFICATIONS").close()
            val assets = ins.context.assets
            for (folder in listOf("documents", "media", "broken")) {
                val dir = File(root, folder).apply { mkdirs() }
                for (name in assets.list(folder).orEmpty()) {
                    assets.open("$folder/$name").use { input -> File(dir, name).outputStream().use { input.copyTo(it) } }
                }
            }
        }
    }

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(setUp).around(compose)

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private val checks = ViewerChecks(compose)

    private fun openFolder(name: String) {
        checks.waitFor(hasText(root.name))
        compose.onNodeWithText(root.name).performClick()
        checks.waitFor(hasText(name))
        compose.onNodeWithText(name).performClick()
    }

    @Test
    fun documents() {
        openFolder("documents")
        checks.documents()
    }

    @Test
    fun images() {
        openFolder("media")
        checks.images()
    }

    @Test
    fun audioVideoPdfAndFonts() {
        openFolder("media")
        checks.audioVideoPdfAndFonts()
    }

    @Test
    fun damagedFilesGiveAMessage() {
        openFolder("broken")
        checks.damaged()
    }
}
