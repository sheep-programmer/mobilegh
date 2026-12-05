package com.mobilegh.ui.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.entryLazyListState
import com.mobilegh.nav.entryScrollState

/** Ref used for reading-position identity; unspecified refs must not change when metadata arrives. */
internal fun readingPositionRef(ref: String?): String = if (ref == null) "default" else "ref:$ref"

/** Stable key for a scrollable repository document owned by the current navigation entry. */
internal fun readingPositionKey(
    kind: String,
    owner: String,
    name: String,
    document: String,
): String = "reading:$kind:${owner.lowercase()}/${name.lowercase()}:$document"

@Suppress("UNCHECKED_CAST")
@Composable
internal fun rememberEntryScrollState(key: String, initial: Int = 0): ScrollState {
    val entry = LocalEntry.current
    return remember(entry, key, initial) { entryScrollState(entry, key, initial) }
}

@Suppress("UNCHECKED_CAST")
@Composable
internal fun rememberEntryLazyListState(key: String, initialIndex: Int = 0, initialOffset: Int = 0): LazyListState {
    val entry = LocalEntry.current
    return remember(entry, key, initialIndex, initialOffset) { entryLazyListState(entry, key, initialIndex, initialOffset) }
}
