package com.mobilegh.ui.screens

import com.mobilegh.R
import org.junit.Assert.assertEquals
import org.junit.Test

class TimelineIconTest {
    @Test fun labelsAndIssueStatesUseDistinctOcticons() {
        assertEquals(R.drawable.oc_tag, timelineIcon("labeled", null, false))
        assertEquals(R.drawable.oc_tag, timelineIcon("unlabeled", null, true))
        assertEquals(R.drawable.oc_issue_closed, timelineIcon("closed", "completed", false))
        assertEquals(R.drawable.oc_skip, timelineIcon("closed", "not_planned", false))
        assertEquals(R.drawable.oc_issue_reopened, timelineIcon("reopened", null, false))
        assertEquals(R.drawable.oc_git_pull_request_closed, timelineIcon("closed", null, true))
        assertEquals(R.drawable.oc_git_merge, timelineIcon("merged", null, true))
        assertEquals(R.drawable.oc_history, timelineIcon("future_event", null, false))
    }
}
