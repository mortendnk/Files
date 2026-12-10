/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.trash

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TrashPathsTest {
    @Test
    fun trashedNameLosesPrefix() {
        assertThat(TrashRepository.originalName(".trashed-1799527104-notes.txt")).isEqualTo("notes.txt")
        assertThat(TrashRepository.originalName("plain.txt")).isEqualTo("plain.txt")
    }

    @Test
    fun originalFolderWithAndWithoutTrashStorage() {
        assertThat(TrashRepository.originalFolder("/storage/emulated/0/Download/.trashed-1-a.txt"))
            .isEqualTo("/storage/emulated/0/Download")
        assertThat(TrashRepository.originalFolder("/storage/emulated/0/.trash-storage/Documents/Work/.trashed-1-a.txt"))
            .isEqualTo("/storage/emulated/0/Documents/Work")
        assertThat(TrashRepository.originalFolder("/storage/emulated/0/.trash-storage/.trashed-1-a.txt"))
            .isEqualTo("/storage/emulated/0")
    }
}
