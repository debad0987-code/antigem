package ai.antigem.data.audio.speech

import ai.antigem.data.audio.SpeechSegment

/**
 * A short first request bounds the cost of a quick listen. Later blocks favor paragraph
 * boundaries, then sentence ends. Pack headings and short list items together.
 */
internal fun onlineBlocks(sentences: List<SpeechSegment>): List<SpeechSegment> {
    val result = ArrayList<SpeechSegment>()
    val block = StringBuilder()
    var paragraph = false
    fun emit() {
        if (block.isEmpty()) return
        result += SpeechSegment(block.toString(), paragraph)
        block.clear()
    }
    for (sentence in sentences) {
        val text = sentence.text
        var offset = 0
        while (offset < text.length) {
            val first = result.isEmpty()
            val cap = if (first) 160 else 420
            val minimum = if (first) 72 else 180
            val newLine = sentence.paragraphBreakBefore && offset == 0
            val gap = if (block.isEmpty()) 0 else 1
            val room = cap - block.length - gap
            val remaining = text.length - offset
            if (block.length >= minimum && (newLine || remaining > room || block.length >= cap * 3 / 4)) {
                emit()
                continue
            }
            // When a large sentence follows a short heading, fill the block instead of
            // making a separate synthesis request just for the heading.
            val end = if (remaining <= room) text.length else {
                val limit = offset + room
                var pos = limit
                while (pos > offset + room / 2 && !text[pos].isWhitespace() && text[pos - 1] !in ",;:，；、") pos--
                if (pos <= offset + room / 2) pos = limit
                if (text[pos].isLowSurrogate() && text[pos - 1].isHighSurrogate()) pos--
                pos
            }
            if (block.isEmpty()) paragraph = newLine else block.append(if (newLine) '\n' else ' ')
            block.append(text, offset, end)
            offset = end
            while (offset < text.length && text[offset].isWhitespace()) offset++
            if (offset < text.length) emit()
        }
    }
    emit()
    return result
}

/**
 * Give the next request at least ten seconds when possible. Estimate extra time for
 * a longer next block, especially after the deliberately short first request.
 * A brief listen should still cost only one request. Use the playback position as
 * a backstop for streams whose duration is unknown or overestimated.
 */
internal fun shouldPrefetch(
    elapsedMs: Int, durationMs: Int, speed: Float,
    latencyMs: Long, measuredChars: Int, nextChars: Int
): Boolean {
    if (elapsedMs <= 0) return false
    val played = elapsedMs / speed
    if (durationMs <= 0) return played >= 2_000f
    val total = durationMs / speed
    if (played < minOf(2_000f, total * .2f)) return false
    val remaining = (durationMs - elapsedMs) / speed
    val sizeFactor = (nextChars.toFloat() / measuredChars.coerceAtLeast(1)).coerceIn(1f, 3f)
    val estimate = latencyMs * sizeFactor * 1.35f + 1_500f
    return remaining <= maxOf(10_000f, estimate) || played >= 8_000f
}
