package com.motionssalt.saltvault

import com.motionssalt.saltvault.core.index.DecodedPartInfo
import com.motionssalt.saltvault.core.index.IndexFileEntry
import com.motionssalt.saltvault.core.index.IndexPart
import com.motionssalt.saltvault.core.index.SaltVaultIndex
import com.motionssalt.saltvault.core.transfer.FileCategory
import com.motionssalt.saltvault.core.transfer.FileNames
import com.motionssalt.saltvault.core.transfer.FileTypes
import com.motionssalt.saltvault.core.transfer.TransferDirection
import com.motionssalt.saltvault.core.transfer.TransferState
import com.motionssalt.saltvault.core.transfer.TransferTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SaltVaultCoreTest {

    private val sampleSha = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

    @Test
    fun captionEncodeDecodeAndTruncationLimit() {
        val cap = SaltVaultIndex.encodeFileCaption(
            fileId = "f_0123456789abcdef",
            name = "render-final.mp4",
            path = "/renders/2026",
            size = 1073741824L,
            sha256 = sampleSha,
            tags = listOf("Final", "4K", "4k"),
            updatedAt = 1735590000L,
            mime = "video/mp4",
            note = "First master cut",
        )
        val decoded = SaltVaultIndex.decodeFileCaption(cap)
        assertNotNull(decoded)
        assertEquals("f_0123456789abcdef", decoded!!.id)
        assertEquals("render-final.mp4", decoded.name)
        assertEquals("/renders/2026", decoded.path)
        assertEquals(listOf("final", "4k"), decoded.tags)
        assertEquals(1073741824L, decoded.size)
        assertEquals(sampleSha, decoded.sha256)

        // Extreme metadata stays valid JSON <= 1024 UTF-16 code units
        val huge = SaltVaultIndex.encodeFileCaption(
            fileId = "f_aaaaaaaaaaaaaaaa",
            name = "a".repeat(500) + ".mp4",
            path = "/folder/" + (1..40).joinToString("/") { "segment" },
            size = 999L,
            sha256 = sampleSha,
            tags = (1..24).map { "tag_${it}_" + "z".repeat(25) },
            note = "note ".repeat(80),
        )
        assertTrue("Caption length ${huge.length} exceeds 1024", huge.length <= SaltVaultIndex.MAX_CAPTION_UNITS)
        val hugeDecoded = SaltVaultIndex.decodeFileCaption(huge)
        assertNotNull(hugeDecoded)
        assertTrue(hugeDecoded!!.name.endsWith(".mp4"))
    }

    @Test
    fun codeNamesAndFolderNormalization() {
        assertEquals("sv_abcdef1234567890.mp4", SaltVaultIndex.makeTgCodeName("f_abcdef1234567890", "Clip.MP4"))
        assertEquals("sv_abcdef1234567890.p002of003.bin", SaltVaultIndex.makeTgCodeName("f_abcdef1234567890", "big.bin", 1, 3))
        assertEquals("/renders/final", SaltVaultIndex.normalizeFolderPath("renders\\2026/../final/"))
        assertEquals("/", SaltVaultIndex.normalizeFolderPath(""))
    }

    @Test
    fun indexJsonRoundTripMergeAndTombstones() {
        val base = SaltVaultIndex.empty("2045678912", "clip-tool")
        val f1 = IndexFileEntry("f_1", "a.mp4", "/raw", "sv_1.mp4", 10L, sampleSha, createdAt = 100L, updatedAt = 100L, parts = listOf(IndexPart(0, 11L, 0L, 10L, sampleSha)))
        val f2 = IndexFileEntry("f_2", "b.mp4", "/raw", "sv_2.mp4", 20L, sampleSha, createdAt = 101L, updatedAt = 101L, parts = listOf(IndexPart(0, 12L, 0L, 20L, sampleSha)))
        val f3 = IndexFileEntry("f_3", "c.mp4", "/out", "sv_3.mp4", 30L, sampleSha, createdAt = 105L, updatedAt = 105L, parts = listOf(IndexPart(0, 13L, 0L, 30L, sampleSha)))

        val remote = SaltVaultIndex.deleteFile(SaltVaultIndex.addFile(SaltVaultIndex.addFile(base, f1), f2), "f_1", now = 110L).copy(rev = 4)
        val local = SaltVaultIndex.addFile(SaltVaultIndex.addFile(base, f1), f3).copy(rev = 2)

        val merged = SaltVaultIndex.merge(remote, local, now = 120L)
        assertEquals(5, merged.rev)
        assertFalse(merged.files.containsKey("f_1"))
        assertTrue(merged.files.containsKey("f_2"))
        assertTrue(merged.files.containsKey("f_3"))

        val roundTrip = SaltVaultIndex.parseBytes(SaltVaultIndex.toBytes(merged))
        assertEquals(5, roundTrip.rev)
        assertEquals(setOf("f_2", "f_3"), roundTrip.files.keys)
        assertEquals(listOf("/out", "/raw"), roundTrip.folders)
    }

    @Test
    fun rebuildFromMessagesHandlesSingleMultiAndIgnoresNoise() {
        val c1 = SaltVaultIndex.encodeFileCaption("f_one", "solo.mp4", "/videos/2026", 500L, sampleSha, listOf("final"), updatedAt = 200L)
        val p0 = SaltVaultIndex.encodeFileCaption("f_two", "huge.zip", "/archives", 1000L, sampleSha, updatedAt = 210L, part = DecodedPartInfo(0, 2, 0L, 500L, sampleSha))
        val p1 = SaltVaultIndex.encodeFileCaption("f_two", "huge.zip", "/archives", 1000L, sampleSha, updatedAt = 210L, part = DecodedPartInfo(1, 2, 500L, 500L, sampleSha))
        val oldIdx = SaltVaultIndex.encodeIndexCaption(7, "2045678912", "clip-tool", 199L)

        val (rebuilt, oldIds) = SaltVaultIndex.rebuildFromMessages(
            messages = listOf(
                Triple(10L, oldIdx, "index.json"),
                Triple(11L, "random chat message", "note.txt"),
                Triple(12L, c1, "sv_one.mp4"),
                Triple(13L, p0, "sv_two.p001of002.zip"),
                Triple(14L, p1, "sv_two.p002of002.zip"),
            ),
            channelId = "2045678912",
            tool = "clip-tool",
        )
        assertEquals(8, rebuilt.rev)
        assertEquals(listOf(10L), oldIds)
        assertEquals(setOf("f_one", "f_two"), rebuilt.files.keys)
        assertEquals(2, rebuilt.files["f_two"]!!.parts.size)
        assertTrue(rebuilt.folders.contains("/videos/2026"))
        assertTrue(rebuilt.folders.contains("/archives"))
    }

    @Test
    fun fileNamesAndFileTypesHelpers() {
        assertEquals("clip_name.mp4", FileNames.sanitize("clip/name.mp4"))
        assertEquals("video (1).mp4", FileNames.uniqueName(setOf("video.mp4"), "video.mp4"))
        assertEquals(FileCategory.VIDEO, FileTypes.category("master.mkv"))
        assertEquals(FileCategory.ARCHIVE, FileTypes.category("backup.tar.gz"))
        assertEquals("1.00 GB", FileTypes.formatBytes(1073741824L))
    }

    @Test
    fun transferTaskJsonRoundTripResetsRunningToPaused() {
        val task = TransferTask(
            id = "tx_1",
            direction = TransferDirection.DOWNLOAD,
            fileName = "episode.mp4",
            channelId = "2045678912",
            toolSlug = "video-editor",
            folderPath = "/renders",
            totalBytes = 1073741824L,
            transferredBytes = 536870912L,
            state = TransferState.RUNNING,
            sha256 = sampleSha,
            messageId = 42L,
        )
        val restored = TransferTask.fromJson(task.toJson())
        assertEquals(TransferState.PAUSED, restored.state)
        assertEquals(536870912L, restored.transferredBytes)
        assertEquals(0.5f, restored.progressFraction, 0.001f)
    }
}
