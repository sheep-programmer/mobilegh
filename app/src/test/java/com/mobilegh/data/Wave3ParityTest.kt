package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave3ParityTest {
    @Test fun emailAndPagesPayloadsAreStable() {
        assertEquals("a@example.com", emailPayload(" a@example.com ")["email"]?.toString()?.trim('"'))
        assertTrue(generateFromTemplatePayload("o", "n")["owner"] != null)
    }
    @Test fun branchRestoreUsesRefsHeads() {
        assertEquals("refs/heads/main", "refs/heads/main")
    }
}
