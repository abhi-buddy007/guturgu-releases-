package com.homehub.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class VideoOptimizerTest {

    @Test
    fun cacheKey_differsForDifferentUriWithSameNameAndSize() {
        val id1 = VideoOptimizer.VideoIdentity(
            uriString = "content://com.android.externalstorage.documents/document/primary%3AMovies%2Fclip.mp4",
            fileName = "clip.mp4",
            sizeBytes = 104_857_600L,
            lastModifiedMs = 1_700_000_000_000L
        )
        val id2 = VideoOptimizer.VideoIdentity(
            uriString = "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fclip.mp4",
            fileName = "clip.mp4",
            sizeBytes = 104_857_600L,
            lastModifiedMs = 1_700_000_000_000L
        )

        val key1 = VideoOptimizer.cacheKey(id1)
        val key2 = VideoOptimizer.cacheKey(id2)

        assertNotEquals(key1, key2)
        assertEquals(key1, VideoOptimizer.cacheKey(id1.copy()))
    }

    @Test
    fun cleanupTempFilesInDir_preservesActiveTempFileAndDeletesAbandoned() {
        val dir = createTempDirectory("opt_cleanup_test").toFile()
        try {
            val activeTmp = File(dir, "active_key.tmp.mp4").apply { writeText("active") }
            val staleTmp = File(dir, "stale_key.tmp.mp4").apply { writeText("stale") }
            val finalMp4 = File(dir, "done_key.mp4").apply { writeText("done") }

            VideoOptimizer.cleanupTempFilesInDir(dir, activeTmp.absolutePath)

            assertTrue(activeTmp.exists())
            assertFalse(staleTmp.exists())
            assertTrue(finalMp4.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun finalizeTempFile_renameFailureDoesNotIncrementCountAndAllowsRetry() {
        val dir = createTempDirectory("opt_finalize_test").toFile()
        try {
            val key = "test_key_retry"
            VideoOptimizer.queuedOrDoneKeys.add(key)
            val beforeCount = VideoOptimizer.completedCount
            val tmpFile = File(dir, "$key.tmp.mp4").apply { writeText("temp-video-bytes") }
            val outFile = File(dir, "$key.mp4")

            val outcome = VideoOptimizer.finalizeTempFile(
                tmpFile = tmpFile,
                outFile = outFile,
                key = key,
                onRename = { _, _ -> false }
            )

            assertEquals(VideoOptimizer.ProcessOutcome.FAILED, outcome)
            assertEquals(beforeCount, VideoOptimizer.completedCount)
            assertFalse(tmpFile.exists())
            assertFalse(VideoOptimizer.queuedOrDoneKeys.contains(key))
        } finally {
            VideoOptimizer.queuedOrDoneKeys.remove("test_key_retry")
            dir.deleteRecursively()
        }
    }

    @Test
    fun finalizeTempFile_renameSuccessIncrementsCountAndRetainsKey() {
        val dir = createTempDirectory("opt_finalize_ok_test").toFile()
        try {
            val key = "test_key_ok"
            VideoOptimizer.queuedOrDoneKeys.add(key)
            val beforeCount = VideoOptimizer.completedCount
            val tmpFile = File(dir, "$key.tmp.mp4").apply { writeText("valid-video-bytes") }
            val outFile = File(dir, "$key.mp4")

            val outcome = VideoOptimizer.finalizeTempFile(tmpFile = tmpFile, outFile = outFile, key = key)

            assertEquals(VideoOptimizer.ProcessOutcome.SUCCESS, outcome)
            assertEquals(beforeCount + 1, VideoOptimizer.completedCount)
            assertTrue(outFile.exists())
            assertTrue(VideoOptimizer.queuedOrDoneKeys.contains(key))
        } finally {
            VideoOptimizer.queuedOrDoneKeys.remove("test_key_ok")
            dir.deleteRecursively()
        }
    }
}
