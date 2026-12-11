/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import org.junit.Assert.assertTrue

/** Opening sample files in the app's viewer from the browser and checking what it shows. */
@OptIn(ExperimentalTestApi::class)
class ViewerChecks(private val compose: ComposeTestRule) {
    val error = hasText("could not be read", substring = true) or
        hasText("could not be displayed", substring = true) or hasText("Cannot open this file")

    fun waitFor(matcher: SemanticsMatcher, timeout: Long = 30_000) = compose.waitUntilAtLeastOneExists(matcher, timeout)

    /** Scrolls the file list (vertical; the breadcrumb row scrolls horizontally) to [name] and taps it. */
    fun open(name: String) {
        val list = hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        waitFor(list)
        compose.onNode(list).performScrollToNode(hasText(name))
        compose.onNodeWithText(name).performClick()
    }

    fun back() {
        compose.onAllNodesWithContentDescription("Back").onFirst().performClick()
    }

    private fun assertNoError(name: String) =
        assertTrue("$name: viewer shows an error", compose.onAllNodes(error).fetchSemanticsNodes().isEmpty())

    /** Opens [name], waits for [expected] and fails if a viewer error message shows up instead. */
    fun opens(name: String, expected: SemanticsMatcher) {
        open(name)
        waitFor(expected or error)
        assertNoError(name)
        back()
    }

    fun image(name: String) {
        open(name)
        waitFor(hasContentDescription(name))
        // Decoded once the loading spinner is gone and no error is shown.
        compose.waitUntil(30_000) {
            compose.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).fetchSemanticsNodes().isEmpty()
        }
        assertNoError(name)
        back()
    }

    fun refused(name: String) {
        open(name)
        try {
            waitFor(error)
        } catch (e: Throwable) {
            throw AssertionError("$name: no error message shown", e)
        }
        back()
    }

    fun documents() {
        opens("notes.docx", hasText("Meeting notes"))
        opens("plants.xlsx", hasText("Tomato"))
        opens("garden-diary.epub", hasText("Spring"))
        opens("budget.csv", hasText("soil, 20 l"))
        opens("readme.md", hasText("Notes", substring = true))
    }

    fun images() = listOf("garden.png", "garden.jpg", "garden.webp", "garden.gif").forEach(::image)

    fun audioVideoPdfAndFonts() {
        for (name in listOf("tone.wav", "tone.m4a", "tone.ogg", "pattern.mp4")) opens(name, hasTestTag("media-ready"))
        opens("two-pages.pdf", hasContentDescription("Page 1"))
        opens("boxes.ttf", hasText("The quick brown fox jumps over the lazy dog"))
    }

    fun damaged() {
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
