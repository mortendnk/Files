/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.baselineprofile

import android.os.Environment
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A folder with 10,000 files: time from opening it until the sorted list is published
 * ("Browser.list" trace section in BrowserViewModel) and frame timing while flinging through it.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class LargeFolderBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    private val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER)

    @Before
    fun prepare() {
        val ins = InstrumentationRegistry.getInstrumentation()
        ins.uiAutomation.executeShellCommand("appops set ${ins.context.packageName} MANAGE_EXTERNAL_STORAGE allow").close()
        if ((folder.list()?.size ?: 0) < COUNT) {
            folder.mkdirs()
            // Mixed names so the natural sort has real work: IMG_1.jpg … IMG_10000.jpg in shuffled order.
            for (i in (1..COUNT).shuffled()) File(folder, "IMG_$i.jpg").writeBytes(byteArrayOf(i.toByte()))
        }
    }

    @Test
    fun openAndScroll() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(TraceSectionMetric("Browser.list", TraceSectionMetric.Mode.Max), FrameTimingMetric()),
        compilationMode = CompilationMode.DEFAULT,
        startupMode = StartupMode.COLD,
        iterations = 5,
        setupBlock = { grantAccess(); pressHome() },
    ) {
        startActivityAndWait()
        device.wait(Until.hasObject(By.text("Download")), 10_000)
        device.findObject(By.text("Download")).click()
        device.wait(Until.hasObject(By.text(FOLDER)), 10_000)
        device.findObject(By.text(FOLDER)).click()
        check(device.wait(Until.hasObject(By.text("IMG_1.jpg")), 30_000)) { "folder did not open" }
        val list = device.findObject(By.scrollable(true).hasDescendant(By.text("IMG_1.jpg")))
        list.setGestureMargin(device.displayWidth / 5)
        repeat(4) { list.fling(Direction.DOWN) }
    }

    private companion object {
        const val FOLDER = "files-bench-10k"
        const val COUNT = 10_000
    }
}
