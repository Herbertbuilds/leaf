package io.herbert.leaf.reader

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.Executors

/**
 * Renders pages off the UI thread, caches a few of them by (page, width), and collapses
 * duplicate requests from views that are being recycled quickly while flinging. Queued
 * work is bounded so a fast fling drops old pages instead of rendering them all.
 */
class PageCache(private val source: PageSource, maxBytes: Int) {

    private val lru = object : LruCache<Long, Bitmap>(maxBytes) {
        override fun sizeOf(key: Long, value: Bitmap): Int = value.byteCount
    }

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "leaf-render").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val queue = RenderQueue()
    private val waiters = HashMap<Long, MutableList<(Bitmap?) -> Unit>>()

    @Volatile
    private var closed = false

    fun peek(index: Int, width: Int): Bitmap? = lru.get(key(index, width))

    fun request(index: Int, width: Int, callback: (Bitmap?) -> Unit) {
        if (closed) return
        val k = key(index, width)
        lru.get(k)?.let {
            callback(it)
            return
        }
        var start = false
        var hit: Bitmap? = null
        var droppedWaiters: List<(Bitmap?) -> Unit>? = null
        synchronized(lock) {
            if (closed) return
            hit = lru.get(k)
            if (hit == null) {
                waiters.getOrPut(k) { ArrayList() }.add(callback)
                when (val r = queue.submit(k)) {
                    is RenderQueue.Submit.Start -> start = true
                    is RenderQueue.Submit.Queued -> {
                        r.dropped?.let { droppedWaiters = waiters.remove(it) }
                    }
                    is RenderQueue.Submit.Duplicate -> Unit
                }
            }
        }
        val cached = hit
        if (cached != null) {
            callback(cached)
            return
        }
        droppedWaiters?.let { list ->
            main.post {
                if (closed) return@post
                list.forEach { it(null) }
            }
        }
        if (!start) return
        try {
            worker.execute { pump(k) }
        } catch (_: Throwable) {
            // The cache was closed while submitting; its waiters were already dropped.
            val left = synchronized(lock) { waiters.remove(k) }
            left?.let { list ->
                main.post {
                    if (closed) return@post
                    list.forEach { it(null) }
                }
            }
        }
    }

    /**
     * A view no longer needs this callback (it was rebound or recycled). If no other view
     * waits on the same page, drop it from the queue before the worker gets to it.
     */
    fun cancel(index: Int, width: Int, callback: (Bitmap?) -> Unit) {
        val k = key(index, width)
        synchronized(lock) {
            val list = waiters[k] ?: return
            if (!list.remove(callback)) return
            if (list.isNotEmpty()) return
            waiters.remove(k)
            queue.retain(waiters.keys)
        }
    }

    private fun pump(first: Long) {
        var k: Long? = first
        while (k != null) {
            val cur = k
            val bmp = try {
                if (closed) null else source.render(indexOf(cur), widthOf(cur))
            } catch (_: Throwable) {
                // A bad page must never take the reader down; the view just stays blank.
                null
            }
            val callbacks: List<(Bitmap?) -> Unit>
            synchronized(lock) {
                if (bmp != null && !closed) lru.put(cur, bmp)
                callbacks = waiters.remove(cur) ?: emptyList()
                queue.done(cur)
                k = queue.next()
            }
            if (callbacks.isNotEmpty()) {
                main.post {
                    if (closed) return@post
                    // A failed render must still answer the caller that asked for it, or its
                    // page stays a placeholder until the row is rebound.
                    callbacks.forEach { it(bmp) }
                }
            }
        }
    }

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            queue.clear()
            waiters.clear()
        }
        // Let a render that is already running finish before the source is torn down:
        // closing a PdfRenderer under a live render is a native crash on some devices.
        try {
            worker.execute {
                try {
                    source.close()
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
            try {
                source.close()
            } catch (_: Throwable) {
            }
        }
        worker.shutdown()
    }

    private fun indexOf(k: Long): Int = (k and 0xFFFFFFFFL).toInt()

    private fun widthOf(k: Long): Int = (k ushr 32).toInt()

    private fun key(index: Int, width: Int): Long =
        (width.toLong() shl 32) or (index.toLong() and 0xFFFFFFFFL)
}
