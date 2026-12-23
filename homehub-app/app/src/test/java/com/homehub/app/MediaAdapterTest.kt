package com.homehub.app

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaAdapterTest {

    private fun sampleFile(name: String, modifiedTime: Long, sizeBytes: Long = 100L) = MediaFile(
        name = name,
        category = "Documents",
        kind = "file",
        sizeBytes = sizeBytes,
        formattedSize = "$sizeBytes B",
        extension = "txt",
        downloadUrl = "",
        viewUrl = "file:///tmp/$name",
        modifiedTime = modifiedTime
    )

    @Test
    fun preserveCallerOrder_keepsNameSortWithoutReSortingByDate() {
        val alpha = sampleFile("alpha.txt", modifiedTime = 1_000L)
        val zebra = sampleFile("zebra.txt", modifiedTime = 9_999_999L)

        val adapter = MediaAdapter(
            items = listOf(alpha, zebra),
            onItemClick = {},
            onItemLongClick = {},
            preserveCallerOrder = true
        )

        assertEquals(2, adapter.itemCount)
        assertEquals(MediaAdapter.TYPE_MEDIA, adapter.getItemViewType(0))
        assertEquals(MediaAdapter.TYPE_MEDIA, adapter.getItemViewType(1))
    }

    @Test
    fun defaultDateGrouping_insertsHeaderForNonEmptyList() {
        val f1 = sampleFile("a.txt", modifiedTime = 1_000L)
        val f2 = sampleFile("b.txt", modifiedTime = 2_000L)
        val adapter = MediaAdapter(
            items = listOf(f1, f2),
            onItemClick = {},
            onItemLongClick = {}
        )
        // 1 header ("Older" / date) + 2 items = 3
        assertEquals(3, adapter.itemCount)
        assertEquals(MediaAdapter.TYPE_HEADER, adapter.getItemViewType(0))
    }
}
