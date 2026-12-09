/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class FsPathTest {

    private val base = FsPath.local("/storage/emulated/0/Download")

    @Test
    fun normalize() {
        assertThat(FsPath.normalize("/a//b/./c/../d/")).isEqualTo("/a/b/d")
        assertThat(FsPath.normalize("/../../x")).isEqualTo("/x")
        assertThat(FsPath.normalize("/")).isEqualTo("/")
    }

    @Test
    fun parentAndName() {
        assertThat(base.name).isEqualTo("Download")
        assertThat(base.parent).isEqualTo(FsPath.local("/storage/emulated/0"))
        assertThat(FsPath.local("/x").parent).isEqualTo(FsPath.local("/"))
        assertThat(FsPath.local("/").parent).isNull()
    }

    @Test
    fun childRejectsTraversal() {
        for (bad in listOf("..", ".", "", "a/b", "a\u0000")) {
            assertThrows(FsException.InvalidName::class.java) { base.child(bad) }
        }
        assertThrows(FsException.InvalidName::class.java) { base.child("x".repeat(256)) }
        assertThat(base.child("ok name.txt").path).isEqualTo("/storage/emulated/0/Download/ok name.txt")
    }

    @Test
    fun isWithin() {
        assertThat(base.child("a").isWithin(base)).isTrue()
        assertThat(base.isWithin(base)).isTrue()
        assertThat(FsPath.local("/storage/emulated/0/DownloadX").isWithin(base)).isFalse()
        assertThat(FsPath(FileSystemId.Root, base.path).isWithin(base)).isFalse()
    }

    @Test
    fun zipSlipEntriesAreRejected() {
        val attacks = listOf(
            "../evil", "a/../../evil", "/etc/passwd", "..\\evil", "a\\..\\..\\evil", "C:\\Windows\\evil",
            "c:/evil", "a/\u0000/b",
        )
        for (a in attacks) {
            assertThrows(a, FsException.UnsafePath::class.java) { PathSafety.resolveContained(base, a) }
        }
        assertThat(PathSafety.resolveContained(base, "dir/./sub//file.txt").path)
            .isEqualTo("/storage/emulated/0/Download/dir/sub/file.txt")
    }

    @Test
    fun serializationRoundTrip() {
        val paths = listOf(
            FsPath.local("/storage/emulated/0/Ünïcode | pipe %20 #"),
            FsPath(FileSystemId.Root, "/data"),
            FsPath(FileSystemId.Remote(42), "/share/dir"),
            FsPath(FileSystemId.Archive(FsPath.local("/sdcard/a|b.zip")), "/inner/x.txt"),
            FsPath(FileSystemId.Archive(FsPath(FileSystemId.Archive(FsPath.local("/o.zip")), "/i.tar")), "/"),
            FsPath(FileSystemId.Document("content://com.example/tree/primary%3ADocs"), "/a"),
        )
        for (p in paths) assertThat(FsPath.parse(p.serialize())).isEqualTo(p)
    }
}
