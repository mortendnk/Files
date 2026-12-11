/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Every sample file opened in the viewer *streamed from a server*, through the real UI: the
 * connection is added in the connection editor like a user would, then the fixtures folder is
 * browsed and each file opened.
 *
 * Needs the Docker test servers with `core/testing/fixtures` copied to `fixtures/` on the Samba
 * share "private" and on the rclone WebDAV server (CI job `instrumented` does this), and the
 * instrumentation argument `filesTestServers=1`. The emulator reaches the host as 10.0.2.2
 * (`filesTestHost` to override). `filesTestProtocols` limits the run, e.g. "webdav".
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class RemoteViewerTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val host = args.getString("filesTestHost") ?: "10.0.2.2"

    private val setUp = object : ExternalResource() {
        override fun before() {
            assumeTrue("needs the Docker test servers (filesTestServers=1)", args.getString("filesTestServers") == "1")
            val pkg = ins.targetContext.packageName
            for (op in listOf("MANAGE_EXTERNAL_STORAGE", "MANAGE_MEDIA")) {
                ins.uiAutomation.executeShellCommand("appops set $pkg $op allow").close()
            }
            ins.uiAutomation.executeShellCommand("pm grant $pkg android.permission.POST_NOTIFICATIONS").close()
        }
    }

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(setUp).around(compose)

    private val checks = ViewerChecks(compose)

    private fun protocolEnabled(name: String) =
        args.getString("filesTestProtocols")?.split(',')?.contains(name) ?: true

    private fun field(label: String, value: String) {
        compose.onNode(hasSetTextAction() and hasText(label)).performScrollTo().performTextReplacement(value)
    }

    /** Adds a connection in the editor and opens it; returns once [firstEntry] is listed. */
    private fun connect(protocolLabel: String, port: Int, path: String?, basicOverHttp: Boolean, firstEntry: String): String {
        val name = "test-" + System.nanoTime()
        checks.waitFor(hasContentDescription("Open navigation"))
        compose.onNodeWithContentDescription("Open navigation").performClick()
        checks.waitFor(hasText("Network"))
        compose.onNode(hasText("Network") and hasClickAction()).performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Add connection"), 10_000, useUnmergedTree = true)
        compose.onNodeWithText("Add connection", useUnmergedTree = true).performClick()

        checks.waitFor(hasText("Protocol"))
        compose.onNode(hasText("Protocol") and hasSetTextAction().not()).performClick()
        compose.onNode(hasText(protocolLabel) and hasSetTextAction().not()).performClick()
        field("Server", host)
        field("Port", port.toString())
        field("Display name", name)
        field("User name", "testuser")
        field("Password", "testpass")
        if (path != null) field("Share and folder, e.g. /share/folder", path)
        if (basicOverHttp) compose.onNodeWithText("Allow Basic authentication over HTTP").performScrollTo().performClick()
        compose.onNodeWithText("Save").performClick()

        val row = hasText(name) and hasText(host, substring = true)
        checks.waitFor(row)
        // The list row; the drawer (closed, off screen) lists the new connection too.
        compose.onNode(row).performClick()
        checks.waitFor(hasText(firstEntry), 60_000)
        return name
    }

    private fun into(folder: String) {
        checks.open(folder)
    }

    /** Back to the fixtures folder through its breadcrumb. */
    private fun up(expected: String) {
        compose.onNodeWithText("fixtures").performClick()
        checks.waitFor(hasText(expected))
    }

    /** From the fixtures folder: every sample, folder by folder. */
    private fun everything() {
        into("documents"); checks.documents(); up("media")
        into("media"); checks.images(); checks.audioVideoPdfAndFonts(); up("broken")
        into("broken"); checks.damaged(); up("documents")
    }

    @Test
    fun smb() {
        assumeTrue(protocolEnabled("smb"))
        connect("SMB", 1445, "/private/fixtures", basicOverHttp = false, firstEntry = "documents")
        everything()
    }

    @Test
    fun webDav() {
        assumeTrue(protocolEnabled("webdav"))
        connect("WebDAV (http)", 8080, null, basicOverHttp = true, firstEntry = "fixtures")
        into("fixtures")
        checks.waitFor(hasText("documents"))
        everything()
    }
}
