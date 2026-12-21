package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TasklistToggleTest {
    @Test fun togglesBothFormsAndPreservesCrlf() {
        val source = "- [ ] one\r\n* [X] two\r\n1. [x] three"
        assertEquals("- [x] one\r\n* [X] two\r\n1. [x] three", toggleTasklistCheckbox(source, 0))
        assertEquals("- [ ] one\r\n* [ ] two\r\n1. [x] three", toggleTasklistCheckbox(source, 1))
    }

    @Test fun skipsFencedAndIndentedCode() {
        val source = "```\n- [ ] fenced\n```\n    - [ ] code\n+ [ ] actual"
        assertEquals("```\n- [ ] fenced\n```\n    - [ ] code\n+ [x] actual", toggleTasklistCheckbox(source, 0))
        assertNull(toggleTasklistCheckbox(source, 1))
    }
}
