package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PullParityTest {
    @Test fun groupsAnnotationsByFileAndEndLine() {
        val a = CheckAnnotation(path = "src/A.kt", startLine = 2, endLine = 3, message = "x")
        assertEquals(listOf(a), groupCheckRunAnnotations(listOf(a))[AnnotationLocation("src/A.kt", 3)])
    }

    @Test fun removesWhitespaceOnlyPairs() {
        assertEquals("@@ -1 +1 @@\n a\n+b", filterDiffWhitespace("@@ -1 +1 @@\n-a  \n+a\n a\n+b"))
    }

    @Test fun templateOrderIsStable() {
        assertEquals("first", resolvePullRequestTemplate(mapOf("pull_request_template.md" to "last", ".github/PULL_REQUEST_TEMPLATE.md" to "first")))
    }
}
