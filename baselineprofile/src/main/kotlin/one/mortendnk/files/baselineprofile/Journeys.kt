/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until

const val PACKAGE = "one.mortendnk.files.benchmark"

/** What a user grants on first start, so the journeys reach the browser. */
fun MacrobenchmarkScope.grantAccess() {
    device.executeShellCommand("appops set $PACKAGE MANAGE_EXTERNAL_STORAGE allow")
    device.executeShellCommand("appops set $PACKAGE MANAGE_MEDIA allow")
    device.executeShellCommand("pm grant $PACKAGE android.permission.POST_NOTIFICATIONS")
}

/** Start, wait for the storage root, scroll it, open a folder, go back, open the drawer. */
fun MacrobenchmarkScope.browse() {
    device.wait(Until.hasObject(By.text("Download")), 10_000)
    device.findObject(By.scrollable(true))?.let { list ->
        list.setGestureMargin(device.displayWidth / 5)
        list.fling(Direction.DOWN)
        list.fling(Direction.UP)
    }
    device.findObject(By.text("Download"))?.click()
    device.waitForIdle()
    device.pressBack()
    device.findObject(By.desc("Open navigation"))?.click()
    device.waitForIdle()
    device.pressBack()
}
