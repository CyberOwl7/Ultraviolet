package app.ultraviolet.ui.multi

import app.ultraviolet.R
import app.ultraviolet.language.AppTexts
import app.ultraviolet.ui.channel.ChatLine
import app.ultraviolet.ui.channel.sentAtMillis

/**
 * The multi-view chat's earlier messages: all rooms' together at the top, in time order, under one note. Each room's
 * arrive on their own, so the block above the note is put together again each time, from its lines as they are now
 * (deletions since kept). Plain logic (no Android), unit-tested.
 */
internal object MultiHistory {
    const val NOTE = "h:multi"

    /**
     * Puts a room's [fresh] lines (messages and cards for subs, raids, ..., in time order, none shown yet) into [lines],
     * keeping at most [max] earlier ones. Lines from a gap (the chat was hidden for a while) go among the live ones.
     */
    fun insert(lines: MutableList<ChatLine>, fresh: List<ChatLine>, max: Int) {
        val note = lines.indexOfFirst { it.key == NOTE }
        val liveFrom = (note + 1..lines.lastIndex).firstNotNullOfOrNull { (lines[it] as? ChatLine.Message)?.message?.timestampMillis } ?: Long.MAX_VALUE
        val (gap, past) = fresh.partition { (it.sentAtMillis ?: 0L) > liveFrom }
        for (line in gap) {
            val at = line.sentAtMillis ?: continue
            val index = lines.indexOfLast { (it.sentAtMillis ?: Long.MAX_VALUE) <= at } + 1
            lines.add(index, if (line is ChatLine.Message) line.copy(historical = false) else line)
        }
        if (past.isEmpty()) return
        // The gap's lines went under the note: the block is still what's above it.
        val block = lines.subList(0, note + 1)
        val earlier = block.dropLast(1)
        block.clear()
        lines.addAll(0, (earlier + past).sortedBy { it.sentAtMillis ?: 0L }.takeLast(max) + ChatLine.System(NOTE, AppTexts.get(R.string.line_earlier), false))
    }
}
