package com.mobilegh.ui.components

/** Only change display text. Keep ordinary accents, emoji and the original edit buffer intact. */
internal fun limitCombiningMarks(text: String): String {
    var marks = 0
    var start = 0
    var offset = 0
    var result: StringBuilder? = null
    while (offset < text.length) {
        val cp = text.codePointAt(offset)
        val next = offset + Character.charCount(cp)
        marks = if (cp < 0x300) 0 else when (Character.getType(cp)) {
            Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt() -> marks + 1
            else -> 0
        }
        if (marks > 3) {
            if (result == null) result = StringBuilder()
            result.append(text, start, offset)
            start = next
        }
        offset = next
    }
    return result?.append(text, start, text.length)?.toString() ?: text
}
