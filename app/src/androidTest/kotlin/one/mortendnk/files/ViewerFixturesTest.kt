/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files

import android.os.Environment
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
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

    private fun waitFor(matcher: SemanticsMatcher, timeout: Long = 30_000) =
        compose.waitUntilAtLeastOneExists(matcher, timeout)

    private fun openFolder(name: String) {
        waitFor(hasText(root.name))
        compose.onNodeWithText(root.name).performClick()
        waitFor(hasText(name))
        compose.onNodeWithText(name).performClick()
    }

    private fun open(name: String) {
        // The file list (vertical); the breadcrumb row scrolls horizontally.
        val list = hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        waitFor(list)
        compose.onNode(list).performScrollToNode(hasText(name))
        compose.onNodeWithText(name).performClick()
    }

    private fun back() {
        compose.onAllNodesWithContentDescription("Back").onFirst().performClick()
    }

    /** Opens [name], waits for [expected] and fails if a viewer error message shows up instead. */
    private fun opens(name: String, expected: SemanticsMatcher) {
        open(name)
        waitFor(expected or error)
        assertTrue("$name: viewer shows an error", compose.onAllNodes(error).fetchSemanticsNodes().isEmpty())
        back()
    }

    private fun refused(name: String) {
        open(name)
        try {
            waitFor(error)
        } catch (e: Throwable) {
            throw AssertionError("$name: no error message shown", e)
        }
        back()
    }

    private val error = hasText("could not be read", substring = true) or
        hasText("could not be displayed", substring = true) or hasText("Cannot open this file")

    @Test
    fun documents() {
        openFolder("documents")
        opens("notes.docx", hasText("Meeting notes"))
        opens("plants.xlsx", hasText("Tomato"))
        opens("garden-diary.epub", hasText("Spring"))
        opens("budget.csv", hasText("soil, 20 l"))
        opens("readme.md", hasText("Notes", substring = true))
    }

    @Test
    fun images() {
        openFolder("media")
        for (name in listOf("garden.png", "garden.jpg", "garden.webp", "garden.gif")) {
            open(name)
            waitFor(hasContentDescription(name))
            // Decoded once the loading spinner is gone and no error is shown.
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).fetchSemanticsNodes().isEmpty()
            }
            assertTrue("$name: viewer shows an error", compose.onAllNodes(error).fetchSemanticsNodes().isEmpty())
            back()
        }
    }

    @Test
    fun audioVideoPdfAndFonts() {
        openFolder("media")
        for (name in listOf("tone.wav", "tone.m4a", "tone.ogg", "pattern.mp4")) {
            opens(name, hasTestTag("media-ready"))
        }
        opens("two-pages.pdf", hasContentDescription("Page 1"))
        opens("boxes.ttf", hasText("The quick brown fox jumps over the lazy dog"))
    }

    @Test
    fun damagedFilesGiveAMessage() {
        openFolder("broken")
        for (name in listOf("not-a-zip.docx", "truncated.xlsx", "truncated.epub", "truncated.pdf", "not-a-font.ttf", "not-a-video.mp4", "not-an-image.jpg")) {
            refused(name)
        }
        // A truncated image shows what could be decoded (as browsers do); the app must stay usable.
        open("truncated.png")
        waitFor(hasContentDescription("truncated.png") or error)
        back()
        waitFor(hasText("not-a-zip.docx"))
    }
}
