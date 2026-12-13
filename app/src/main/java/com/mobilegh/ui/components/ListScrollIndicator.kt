package com.mobilegh.ui.components

/** 滑块占轨道的比例（size）和滑块在可滚动范围内的位置（offset，0 为顶部，1 为底部）。 */
internal data class ScrollProgress(val size: Float, val offset: Float)

internal class ScrollMeasurements(knownSizes: Map<Int, Int> = emptyMap()) {
    private var indices = knownSizes.keys.toIntArray().apply { sort() }
    private var count = indices.size
    private var prefix = LongArray(count + 1)
    private var sortedHeights = IntArray(count) { position ->
        val height = knownSizes.getValue(indices[position])
        prefix[position + 1] = prefix[position] + height
        height
    }.apply { sort() }
    private val estimate get() = sortedHeights[count / 2].coerceAtLeast(1)
    private var width = -1
    private var spacing = 0
    private var padding = 0

    fun updateLayout(total: Int, widthPx: Int, spacingPx: Int, paddingPx: Int) {
        if (width >= 0 && width != widthPx) {
            count = 0
        } else if (count > 0 && indices[count - 1] >= total) {
            count = positionOf(total)
            for (position in 0 until count) sortedHeights[position] = heightAt(position)
            sortedHeights.sort(0, count)
        }
        width = widthPx
        spacing = spacingPx
        padding = paddingPx
    }

    private fun heightAt(position: Int) = (prefix[position + 1] - prefix[position]).toInt()

    private fun positionOf(index: Int): Int {
        if (count == 0 || index > indices[count - 1]) return count
        val offset = index - indices[0]
        if (offset in 0 until count && indices[offset] == index) return offset
        val found = indices.binarySearch(index, 0, count)
        return if (found >= 0) found else -found - 1
    }

    fun record(index: Int, height: Int) {
        val position = positionOf(index)
        if (position < count && indices[position] == index) {
            val old = heightAt(position)
            if (old == height) return
            val removed = sortedHeights.binarySearch(old, 0, count)
            sortedHeights.copyInto(sortedHeights, removed, removed + 1, count)
            val delta = height.toLong() - old
            for (end in position + 1..count) prefix[end] += delta
        } else {
            if (count == indices.size) {
                val capacity = maxOf(16, count * 2)
                indices = indices.copyOf(capacity)
                prefix = prefix.copyOf(capacity + 1)
                sortedHeights = sortedHeights.copyOf(capacity)
            }
            if (position < count) {
                indices.copyInto(indices, position + 1, position, count)
                for (end in count downTo position + 1) prefix[end + 1] = prefix[end] + height
            }
            indices[position] = index
            prefix[position + 1] = prefix[position] + height
            count++
        }
        val last = count - 1
        if (last == 0 || sortedHeights[last - 1] <= height) {
            sortedHeights[last] = height
        } else {
            val found = sortedHeights.binarySearch(height, 0, last)
            val insert = if (found >= 0) found else -found - 1
            sortedHeights.copyInto(sortedHeights, insert + 1, insert, last)
            sortedHeights[insert] = height
        }
    }

    private fun before(index: Int): Long {
        val measured = positionOf(index)
        return prefix[measured] + (index - measured).toLong() * estimate + index.toLong() * spacing
    }

    private fun contentHeight(total: Int) = before(total) - spacing + padding

    fun progress(total: Int, viewportPx: Float, firstIndex: Int, firstOffsetPx: Int, atEnd: Boolean): ScrollProgress? {
        if (total <= 0 || viewportPx <= 0f || count == 0) return null
        val content = contentHeight(total)
        val scrollable = content - viewportPx.toDouble()
        if (scrollable <= 0.0) return null
        val offset = when {
            atEnd -> 1f
            firstIndex == 0 && firstOffsetPx <= 0 -> 0f
            else -> ((before(firstIndex) + firstOffsetPx) / scrollable).toFloat().coerceIn(0f, 1f)
        }
        return ScrollProgress(size = (viewportPx / content).coerceIn(0.05f, 1f), offset = offset)
    }

    fun target(total: Int, viewportPx: Float, fraction: Float): Pair<Int, Int> {
        if (total <= 0 || count == 0 || fraction <= 0f) return 0 to 0
        val target = (contentHeight(total) - viewportPx.toDouble()).coerceAtLeast(0.0) * fraction.coerceAtMost(1f)
        var low = 0
        var high = total - 1
        while (low < high) {
            val mid = low + (high - low) / 2
            if (before(mid + 1) <= target) low = mid + 1 else high = mid
        }
        return low to (target - before(low)).toInt()
    }
}

internal fun estimateScrollProgress(
    total: Int,
    viewportPx: Float,
    firstIndex: Int,
    firstOffsetPx: Int,
    knownSizes: Map<Int, Int>,
    atEnd: Boolean,
): ScrollProgress? = ScrollMeasurements(knownSizes).progress(total, viewportPx, firstIndex, firstOffsetPx, atEnd)
