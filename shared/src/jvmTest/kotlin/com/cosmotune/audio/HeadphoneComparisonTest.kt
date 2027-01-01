package com.cosmotune.audio

import kotlin.test.*

class HeadphoneComparisonTest {
    @Test fun exactMatchAndDisconnect() {
        val comparison = HeadphoneComparison
        assertNull(comparison.match("usb", "Sony WH-1000XM", 48_000))
        val matched = assertNotNull(comparison.match("usb", "Sony WH-1000XM5", 48_000))
        assertTrue(matched.flat.preampDb <= 0 && matched.fitted.preampDb <= 0)
        assertEquals(comparison.referenceDb(matched.flat, 48_000), comparison.referenceDb(matched.fitted, 48_000), .001f)
        comparison.listen(matched, true)
        assertSame(matched.fitted, comparison.current.value?.curve)
        comparison.outputChanged("earbuds")
        assertNull(comparison.current.value)
        comparison.listen(matched, false)
        comparison.outputChanged(null)
        assertNull(comparison.current.value)
    }
}
