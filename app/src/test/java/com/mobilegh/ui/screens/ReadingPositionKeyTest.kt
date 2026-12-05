package com.mobilegh.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ReadingPositionKeyTest {
    @Test fun anUnspecifiedRefUsesOneStableReadingPositionRef() {
        assertNotEquals(readingPositionRef(null), readingPositionRef("main"))
        assertNotEquals(readingPositionRef(null), readingPositionRef("DEFAULT"))
        assertNotEquals(readingPositionRef("main"), readingPositionRef("dev"))
    }

    @Test fun keysAreStableAndDocumentSpecific() {
        assertEquals(readingPositionKey("README", "octo", "hello", "main"), readingPositionKey("README", "octo", "hello", "main"))
        assertNotEquals(
            readingPositionKey("README", "octo", "hello", "main"),
            readingPositionKey("WIKI", "octo", "hello", "Home"),
        )
        assertNotEquals(
            readingPositionKey("WIKI", "octo", "hello", "Home"),
            readingPositionKey("WIKI", "octo", "hello", "Guide"),
        )
        assertNotEquals(
            readingPositionKey("FILE", "octo", "hello", "main:README.md"),
            readingPositionKey("FILE", "octo", "hello", "main:docs/README.md"),
        )
        assertNotEquals(
            readingPositionKey("DIRECTORY", "octo", "hello", "main:src"),
            readingPositionKey("DIRECTORY", "octo", "hello", "main:test"),
        )
    }
}
