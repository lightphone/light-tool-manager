package com.thelightphone.toolmanager

import com.thelightphone.filemanager.encodePathSegments
import io.ktor.http.Url
import kotlin.test.Test
import kotlin.test.assertEquals

class EncodePathSegmentsTest {

    @Test
    fun keepsSlashesAndEncodesEachSegment() {
        assertEquals("Folders/Folder%20008/a%3Fb%23c%25d", "Folders/Folder 008/a?b#c%d".encodePathSegments())
    }

    // The request signature covers Url.encodedPath, which must match what's actually sent
    @Test
    fun encodedPathMatchesTheWire() {
        val url = Url("https://h/api/files/" + "Folders/Folder 008".encodePathSegments())
        assertEquals("/api/files/Folders/Folder%20008", url.encodedPath)
    }
}
