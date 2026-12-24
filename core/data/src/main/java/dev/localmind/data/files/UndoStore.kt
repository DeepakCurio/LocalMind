package dev.localmind.data.files

/**
 * Holds the bytes a write replaced, so the snackbar's Undo can put them back.
 *
 * Deliberately memory-only and small: this is a 5-second window, not a history.
 * Anything older than that belongs in the trash or the audit log.
 */
class UndoStore(private val maxEntries: Int = 8) {

    data class Entry(
        val path: String,
        /** null means the file did not exist before the write. */
        val previous: ByteArray?,
        val at: Long,
    )

    private val stack = ArrayDeque<Entry>()

    @Synchronized
    fun record(path: String, previous: ByteArray?) {
        stack.addLast(Entry(path, previous, System.currentTimeMillis()))
        while (stack.size > maxEntries) stack.removeFirst()
    }

    @Synchronized
    fun last(): Entry? = stack.lastOrNull()

    @Synchronized
    fun pop(): Entry? = stack.removeLastOrNull()

    @Synchronized
    fun clear() = stack.clear()
}
