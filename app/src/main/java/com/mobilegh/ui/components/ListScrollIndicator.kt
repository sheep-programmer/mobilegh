package com.mobilegh.ui.components

/** 滑块占轨道的比例（size）和滑块在可滚动范围内的位置（offset，0 为顶部，1 为底部）。 */
internal data class ScrollProgress(val size: Float, val offset: Float)

internal class ScrollMeasurements(knownSizes: Map<Int, Int>) {
    private val indices = knownSizes.keys.toIntArray().apply { sort() }
    private val prefix = LongArray(indices.size + 1)
    private val estimate: Int

    init {
        val heights = IntArray(indices.size) { position ->
            val height = knownSizes.getValue(indices[position])
            prefix[position + 1] = prefix[position] + height
            height
        }
        heights.sort()
        estimate = (heights.getOrNull(heights.size / 2) ?: 1).coerceAtLeast(1)
    }

    private fun before(index: Int): Long {
        val found = indices.binarySearch(index)
        val measured = if (found >= 0) found else -found - 1
        return prefix[measured] + (index - measured).toLong() * estimate
    }

    fun progress(total: Int, viewportPx: Float, firstIndex: Int, firstOffsetPx: Int, atEnd: Boolean): ScrollProgress? {
        if (total <= 0 || viewportPx <= 0f || indices.isEmpty()) return null
        val content = before(total)
        val scrollable = content - viewportPx
        if (scrollable <= 0f) return null
        val offset = when {
            atEnd -> 1f
            firstIndex == 0 && firstOffsetPx <= 0 -> 0f
            else -> ((before(firstIndex) + firstOffsetPx) / scrollable).coerceIn(0f, 1f)
        }
        return ScrollProgress(size = (viewportPx / content).coerceIn(0.05f, 1f), offset = offset)
    }

    fun target(total: Int, viewportPx: Float, fraction: Float): Pair<Int, Int> {
        if (total <= 0 || indices.isEmpty()) return 0 to 0
        val target = (before(total) - viewportPx.toDouble()).coerceAtLeast(0.0) * fraction.coerceIn(0f, 1f)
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
