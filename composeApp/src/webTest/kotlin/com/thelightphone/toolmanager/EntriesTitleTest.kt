package com.thelightphone.toolmanager

import kotlin.test.Test
import kotlin.test.assertEquals

class EntriesTitleTest {

    @Test
    fun atRoot() {
        assertEquals("Photos", entriesTitle("Photos", "tools/photos", "tools/photos"))
    }

    @Test
    fun withinMaxDepth() {
        assertEquals("Photos / a", entriesTitle("Photos", "tools/photos", "tools/photos/a"))
        assertEquals("Photos / a / b / c", entriesTitle("Photos", "tools/photos", "tools/photos/a/b/c"))
    }

    @Test
    fun beyondMaxDepthTruncatesTheBeginning() {
        assertEquals(
            "Photos / ... / b / c / d",
            entriesTitle("Photos", "tools/photos", "tools/photos/a/b/c/d")
        )
        assertEquals(
            "Photos / ... / d / e / f",
            entriesTitle("Photos", "tools/photos", "tools/photos/a/b/c/d/e/f")
        )
    }
}
