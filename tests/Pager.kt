import io.herbert.leaf.reader.RenderQueue
import io.herbert.leaf.reader.RenderQueue.Submit

/**
 * Desktop test for the render scheduler. RenderQueue has no Android types so the same
 * queue logic the pager uses can be exercised on a plain JVM:
 *
 *   ./test.sh
 */

private var failures = 0

private fun check(name: String, ok: Boolean) {
    if (ok) {
        println("  ok    $name")
    } else {
        println("  FAIL  $name")
        failures++
    }
}

fun main() {
    println("render queue")

    val q = RenderQueue()
    check("starts empty", q.isEmpty && q.pendingCount == 0)
    check("idle next is null", q.next() == null)
    check("first submit starts", q.submit(1L) === Submit.Start)
    check("running is not empty", !q.isEmpty)
    check("duplicate running key", q.submit(1L) === Submit.Duplicate)

    val q2 = q.submit(2L)
    check("second submit queues", q2 is Submit.Queued && q2.dropped == null)
    check("pending count is one", q.pendingCount == 1)
    check("duplicate queued key", q.submit(2L) === Submit.Duplicate)
    check("duplicate queued key does not grow line", q.pendingCount == 1)

    // Default line holds four; the fifth extra key pushes out the oldest queued one.
    check("queue third", (q.submit(3L) as Submit.Queued).dropped == null)
    check("queue fourth", (q.submit(4L) as Submit.Queued).dropped == null)
    check("queue fifth", (q.submit(5L) as Submit.Queued).dropped == null)
    check("line bounded at four", q.pendingCount == 4)
    val overflow = q.submit(6L)
    check("overflow reports oldest dropped", overflow is Submit.Queued && overflow.dropped == 2L)
    check("overflow keeps line bounded", q.pendingCount == 4)

    check("done of another key is ignored", run { q.done(99L); q.submit(1L) === Submit.Duplicate })
    q.done(1L)
    check("next takes oldest kept key", q.next() == 3L)
    check("next does not change pending count", q.pendingCount == 3)
    check("running key is duplicate after next", q.submit(3L) === Submit.Duplicate)
    q.done(3L)
    check("next key in order", q.next() == 4L)
    q.done(4L)
    check("next key in order again", q.next() == 5L)
    q.done(5L)
    check("last key in order", q.next() == 6L)
    q.done(6L)
    check("queue empties after drain", q.isEmpty && q.next() == null)
    check("next on empty keeps queue empty", q.isEmpty)

    val r = RenderQueue()
    check("retain fixture starts", r.submit(10L) === Submit.Start)
    for (k in 11L..14L) r.submit(k)
    val dropped = r.retain(setOf(10L, 12L, 14L))
    check("retain drops unwanted pending keys", dropped == listOf(11L, 13L))
    check("retain keeps wanted keys", r.pendingCount == 2)
    check("retain leaves running key alone", r.submit(10L) === Submit.Duplicate)
    r.done(10L)
    check("retained order preserved", r.next() == 12L)
    r.done(12L)
    check("retained second key", r.next() == 14L)
    r.done(14L)
    check("queue empty after retain drain", r.isEmpty)
    val s = RenderQueue()
    s.submit(20L)
    for (k in 21L..23L) s.submit(k)
    check("retain can drop a whole line", s.retain(emptySet()) == listOf(21L, 22L, 23L))
    check("retain leaves only running", s.pendingCount == 0 && !s.isEmpty)
    s.clear()
    check("clear empties everything", s.isEmpty && s.pendingCount == 0 && s.next() == null)
    check("submit after clear starts fresh", s.submit(30L) === Submit.Start)

    val t = RenderQueue()
    t.submit(40L)
    t.submit(41L)
    t.submit(42L)
    t.clear()
    check("cleared queue forgets running key", t.submit(40L) === Submit.Start)
    check("cleared queue forgets pending key", (t.submit(41L) as? Submit.Queued)?.dropped == null)

    if (failures > 0) {
        println("\n$failures pager check(s) failed")
        kotlin.system.exitProcess(1)
    }
    println("\nall pager checks passed")
}
