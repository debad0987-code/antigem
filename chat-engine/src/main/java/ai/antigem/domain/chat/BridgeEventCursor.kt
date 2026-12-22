package ai.antigem.domain.chat

/** First unapplied Codex or DeepSeek bridge event. Only a brand-new subscriber
 * skips replay (-1). An attached subscriber to an empty buffer needs event 0. */
class BridgeEventCursor {
    var since = -1L
        private set

    /** Return true when the bridge has restarted or evicted events we needed.
     * On an ordinary reconnect the advertised next number is ahead of replay.
     * Keep our position until those frames have actually arrived. */
    fun attached(bufferStart: Long, next: Long): Boolean {
        val missed = since >= 0 && since !in bufferStart..next
        if (since < 0 || since > next) since = next
        else if (since < bufferStart) since = bufferStart
        return missed
    }

    fun accept(sequence: Long): Boolean {
        if (sequence < since) return false
        since = sequence + 1
        return true
    }
}
