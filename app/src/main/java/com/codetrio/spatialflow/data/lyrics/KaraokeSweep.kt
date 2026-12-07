package com.codetrio.spatialflow.data.lyrics

/** Geometry is built once per text layout, never once per playback frame. */
internal class KaraokeSweep(
    words: List<LyricWord>,
    textLength: Int,
    wordOffset: Int,
    glyphAt: (Int) -> Glyph
) {
    internal data class Glyph(
        val left: Float, val right: Float, val top: Float, val bottom: Float,
        val visualLine: Int, val rtl: Boolean
    )

    internal data class Span(
        val word: Int, val left: Float, val right: Float, val top: Float, val bottom: Float,
        val visualLine: Int, val rtl: Boolean, val distance: Float, val wordWidth: Float
    ) {
        val width: Float get() = right - left
        val feather: Float get() = (wordWidth * 0.18f).coerceIn(4f, 36f)
        fun front(progress: Float): Float = progress * (wordWidth + feather) - distance
    }

    private data class PendingSpan(val word: Int, val glyph: Glyph)
    private val timing = words.sortedBy { it.charRange.first }
    val spans: List<Span>
    val progress = FloatArray(timing.size)

    init {
        val pending = mutableListOf<PendingSpan>()
        if (timing.isNotEmpty()) {
            var word = 0
            for (index in 0 until textLength) {
                val absoluteIndex = index + wordOffset
                while (word + 1 < timing.size && timing[word + 1].charRange.first <= absoluteIndex) word++
                val glyph = glyphAt(index)
                if (glyph.right <= glyph.left) continue
                val last = pending.lastOrNull()
                if (last != null && last.word == word && last.glyph.visualLine == glyph.visualLine &&
                    last.glyph.rtl == glyph.rtl &&
                    glyph.left <= last.glyph.right + 1f && glyph.right >= last.glyph.left - 1f) {
                    pending[pending.lastIndex] = last.copy(glyph = glyph.copy(
                        left = minOf(last.glyph.left, glyph.left),
                        right = maxOf(last.glyph.right, glyph.right)
                    ))
                } else pending.add(PendingSpan(word, glyph))
            }
        }
        val widths = FloatArray(timing.size)
        pending.forEach { widths[it.word] += it.glyph.right - it.glyph.left }
        val distances = FloatArray(timing.size)
        spans = pending.map { (word, glyph) ->
            val span = Span(word, glyph.left, glyph.right, glyph.top, glyph.bottom,
                glyph.visualLine, glyph.rtl, distances[word], widths[word])
            distances[word] += span.width
            span
        }.sortedWith(compareBy<Span> { it.visualLine }.thenBy { it.left })
    }

    fun update(positionMs: Float) {
        for (index in timing.indices) {
            val word = timing[index]
            val linear = ((positionMs - word.absoluteStartTimeMs.toDouble()) /
                word.durationMs.coerceAtLeast(120L)).toFloat().coerceIn(0f, 1f)
            val remaining = 1f - linear
            progress[index] = 1f - remaining * remaining * remaining
        }
    }
}
