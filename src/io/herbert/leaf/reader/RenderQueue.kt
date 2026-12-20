package io.herbert.leaf.reader

/**
 * Scheduling state for the single page-render worker, kept free of Android types so it
 * can be driven directly from desktop tests. All methods are synchronised; the worker
 * thread and the UI thread both call in.
 *
 * At most one render is running and at most [maxPending] more wait in line. When a new
 * key arrives and the line is full, the oldest queued key is dropped, so a fast fling
 * leaves behind the pages the reader is heading towards rather than the ones it left.
 */
internal class RenderQueue(private val maxPending: Int = DEFAULT_MAX_PENDING) {

    sealed class Submit {
        /** This key is now running; the caller should render it. */
        object Start : Submit()

        /** Added to the line; [dropped] is the key pushed out to make room, if any. */
        class Queued(val dropped: Long?) : Submit()

        /** Already running or already queued; nothing to do. */
        object Duplicate : Submit()
    }

    private val pending = ArrayDeque<Long>()
    private var running: Long? = null

    @Synchronized
    fun submit(key: Long): Submit {
        if (running == key) return Submit.Duplicate
        if (key in pending) return Submit.Duplicate
        if (running == null && pending.isEmpty()) {
            running = key
            return Submit.Start
        }
        var dropped: Long? = null
        if (pending.size >= maxPending) dropped = pending.removeFirst()
        pending.addLast(key)
        return Submit.Queued(dropped)
    }

    /** The next queued key once the worker has finished the current one, or null. */
    @Synchronized
    fun next(): Long? {
        if (pending.isEmpty()) return null
        val k = pending.removeFirst()
        running = k
        return k
    }

    /** Marks [key] finished; ignored if the queue was already cleared or moved on. */
    @Synchronized
    fun done(key: Long) {
        if (running == key) running = null
    }

    /** Drops queued keys outside [wanted], returning the keys that were dropped. */
    @Synchronized
    fun retain(wanted: Set<Long>): List<Long> {
        if (pending.isEmpty()) return emptyList()
        val dropped = ArrayList<Long>()
        val it = pending.iterator()
        while (it.hasNext()) {
            val k = it.next()
            if (k !in wanted) {
                dropped.add(k)
                it.remove()
            }
        }
        return dropped
    }

    @Synchronized
    fun clear() {
        pending.clear()
        running = null
    }

    @get:Synchronized
    val isEmpty: Boolean
        get() = running == null && pending.isEmpty()

    @get:Synchronized
    val pendingCount: Int
        get() = pending.size

    private companion object {
        const val DEFAULT_MAX_PENDING = 4
    }
}
