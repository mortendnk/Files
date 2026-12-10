/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files

import android.os.Environment
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * Core flows through the real UI on a device: navigate, create a folder, delete to the trash with
 * undo, restore from the trash screen, and permanent deletion only after confirming.
 * The labels are the English strings; the emulator runs in English.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class CoreFlowsTest {
    private val root = File(Environment.getExternalStorageDirectory(), "files-uitest-${System.nanoTime()}")

    /** Grants the rights a user grants on first start, and prepares a folder, before the app starts. */
    private val setUp = object : ExternalResource() {
        override fun before() {
            val ins = InstrumentationRegistry.getInstrumentation()
            val pkg = ins.targetContext.packageName
            for (op in listOf("MANAGE_EXTERNAL_STORAGE", "MANAGE_MEDIA")) {
                ins.uiAutomation.executeShellCommand("appops set $pkg $op allow").close()
            }
            ins.uiAutomation.executeShellCommand("pm grant $pkg android.permission.POST_NOTIFICATIONS").close()
            root.mkdirs()
            File(root, "keep.txt").writeText("keep")
            File(root, "notes.txt").writeText("hello")
        }
    }

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(setUp).around(compose)

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(20_000) { condition() }
    private fun waitForText(text: String) = compose.waitUntilAtLeastOneExists(hasText(text), 20_000)

    private fun openTestFolder() {
        waitForText(root.name)
        compose.onNodeWithText(root.name).performClick()
        waitForText("notes.txt")
    }

    private fun deleteToTrash(name: String) {
        compose.onNodeWithContentDescription("Actions for $name").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntilAtLeastOneExists(hasText("1 item moved to trash"), 20_000)
    }

    @Test
    fun createFolder() {
        openTestFolder()
        compose.onNodeWithContentDescription("Create").performClick()
        compose.waitUntilAtLeastOneExists(hasText("New folder"), 10_000, useUnmergedTree = true)
        compose.onNodeWithText("New folder", useUnmergedTree = true).performClick()
        compose.waitUntilAtLeastOneExists(hasSetTextAction(), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput("Projects")
        compose.onNodeWithText("OK").performClick()
        waitFor { File(root, "Projects").isDirectory }
        waitForText("Projects")
    }

    @Test
    fun selectionBarOffersBothDeletes() {
        openTestFolder()
        compose.onNodeWithText("notes.txt").performTouchInput { longClick() }
        compose.waitUntilAtLeastOneExists(hasContentDescription("Delete"), 10_000)
        compose.onNodeWithContentDescription("Delete permanently").assertExists()
    }

    @Test
    fun deleteToTrashAndUndo() {
        openTestFolder()
        deleteToTrash("notes.txt")
        assertTrue(!File(root, "notes.txt").exists())
        compose.onNodeWithText("Undo").performClick()
        waitFor { File(root, "notes.txt").exists() }
        assertEquals("hello", File(root, "notes.txt").readText())
    }

    @Test
    fun restoreFromTrashScreen() {
        openTestFolder()
        deleteToTrash("notes.txt")
        compose.onNodeWithContentDescription("Open navigation").performClick()
        compose.onNodeWithText("Trash").performClick()
        waitForText("notes.txt")
        compose.onAllNodesWithText("notes.txt").onLast().performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Restore").performClick()
        waitFor { File(root, "notes.txt").exists() }
        assertEquals("hello", File(root, "notes.txt").readText())
    }

    @Test
    fun deletePermanentlyAsksFirst() {
        openTestFolder()
        compose.onNodeWithText("notes.txt").performTouchInput { longClick() }
        compose.waitUntilAtLeastOneExists(hasContentDescription("Delete permanently"), 10_000)
        compose.onNodeWithContentDescription("Delete permanently").performClick()
        // The dialog names what is going to happen; nothing is gone yet.
        compose.waitUntilAtLeastOneExists(hasText("Delete permanently?"), 10_000)
        assertTrue(File(root, "notes.txt").exists())
        compose.onAllNodesWithText("Delete permanently").onLast().performClick()
        waitFor { !File(root, "notes.txt").exists() }
        assertTrue(File(root, "keep.txt").exists())
    }

}
