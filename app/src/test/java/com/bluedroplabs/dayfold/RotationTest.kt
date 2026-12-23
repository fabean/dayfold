package com.bluedroplabs.dayfold

import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class RotationTest {
    @Test fun overlappingGroupsAreOrderedAndDeduplicated() {
        val selection = Selection(listOf("a", "b"), listOf("b", "c"))
        val catalog = mapOf("a" to listOf("1", "2"), "b" to listOf("2", "3"), "c" to listOf("4"))
        assertEquals(listOf("a", "b", "c"), selection.ids)
        val (day, night) = selection.merge(catalog) { it }
        assertEquals(listOf("1", "2", "3"), day)
        assertEquals(listOf("2", "3", "4"), night)
        assertFalse(Selection(listOf("a")).scheduled)
    }

    @Test fun boundariesAreInclusiveAndWrapAtMidnight() {
        val hours = Hours()
        assertTrue(hours.isNight(LocalTime.of(6, 59)))
        assertFalse(hours.isNight(LocalTime.of(7, 0)))
        assertFalse(hours.isNight(LocalTime.of(19, 59)))
        assertTrue(hours.isNight(LocalTime.of(20, 0)))
        assertTrue(hours.isNight(LocalTime.MIDNIGHT))
        val reversed = Hours(18 * 60, 8 * 60)
        assertFalse(reversed.isNight(LocalTime.MIDNIGHT))
        assertTrue(reversed.isNight(LocalTime.NOON))
        assertThrows(IllegalArgumentException::class.java) { Hours(10, 10) }
    }

    @Test fun orientationAndExclusionsCombineAcrossPreviewVersions() {
        val files = listOf("tall-a", "wide-b", "square-c", "hidden-id-new")
        val tall = setOf("tall-a", "hidden-id-new")
        val wide = setOf("wide-b")
        val hidden = setOf("hidden-id-old".assetId())
        assertEquals(files.take(3), eligible(files, hidden, Orientation.ALL, tall, wide))
        assertEquals(listOf("tall-a"), eligible(files, hidden, Orientation.PORTRAIT, tall, wide))
        assertEquals(listOf("wide-b"), eligible(files, hidden, Orientation.LANDSCAPE, tall, wide))
        assertTrue(eligible(files, hidden + "wide", Orientation.LANDSCAPE, tall, wide).isEmpty())
    }

    @Test fun duplicateCommandAndTouchProduceOneAdvance() {
        val taps = TapPairs(300, 100)
        assertFalse(taps.accept(false, 100, 300f, 300f))
        assertFalse(taps.accept(true, 120, 300f, 300f))
        assertTrue(taps.accept(false, 260, 320f, 300f))
        assertFalse(taps.accept(true, 280, 320f, 300f))
        assertFalse(taps.accept(true, 1000, 250f, 400f))
        assertTrue(taps.accept(true, 1190, 255f, 405f))
    }

    @Test fun distantOrSlowTapsAndCancelledGesturesAreIgnored() {
        val taps = TapPairs(300, 100)
        assertFalse(taps.accept(false, 100, 10f, 10f))
        assertFalse(taps.accept(false, 200, 200f, 200f))
        assertFalse(taps.accept(false, 800, 200f, 200f))
        taps.reset()
        assertFalse(taps.accept(false, 990, 200f, 200f))
    }
}
