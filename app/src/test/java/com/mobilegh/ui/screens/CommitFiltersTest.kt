package com.mobilegh.ui.screens

import com.mobilegh.data.ContributionDates
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class CommitFiltersTest {
    @Test fun dateFilterIncludesTheWholeLastDayAtUtcAndNormalizesAuthor() {
        val range = ContributionDates(LocalDate.parse("2024-02-28"), LocalDate.parse("2024-02-29"))
        assertEquals(CommitFilter("mona", "2024-02-28T00:00:00Z", "2024-02-29T23:59:59Z"), commitFilter(" @mona ", range))
        assertEquals(CommitFilter("user@example.com"), commitFilter(" user@example.com ", null))
        assertEquals(CommitFilter(), commitFilter(" ", null))
    }
}
