package com.homehub.app

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalMediaScannerTest {

    @Test
    fun maxScanResults_is3000() {
        assertEquals(3000, LocalMediaScanner.MAX_SCAN_RESULTS)
    }
}
