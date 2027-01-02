package com.mobilegh.ui.screens

import com.mobilegh.data.User
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserListSearchTest {
    private val sample = User(
        login = "octocat",
        name = "Mona Lisa",
        bio = "Open source mascot",
        company = "GitHub",
        location = "San Francisco",
    )

    @Test fun matchesLoginWithOrWithoutAtPrefixAndProfileFields() {
        assertTrue(userMatchesQuery(sample, ""))
        assertTrue(userMatchesQuery(sample, "   "))
        assertTrue(userMatchesQuery(sample, "octo"))
        assertTrue(userMatchesQuery(sample, "@OCTOCAT"))
        assertTrue(userMatchesQuery(sample, "mona"))
        assertTrue(userMatchesQuery(sample, "mascot"))
        assertTrue(userMatchesQuery(sample, "github"))
        assertTrue(userMatchesQuery(sample, "francisco"))
        assertFalse(userMatchesQuery(sample, "nonexistent"))
        assertFalse(userMatchesQuery(sample, "@other"))
    }
}
