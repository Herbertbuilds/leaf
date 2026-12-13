package io.herbert.leaf.reader

/** Pick the page a paginated reader is actually looking at, from the visible rows. */
object Paging {

    /**
     * A PDF page is usually taller than the viewport, so the previous page stays visible
     * at the top even when the reader is at the end of the next one. The page under the
     * viewport centre is the one being read; the first visible row is not.
     *
     * @param tops row top offsets, in order, relative to the list
     * @param bottoms matching row bottom offsets
     * @param centre y of the viewport centre, in the same coordinates
     * @param first adapter position of the first row
     * @return the position of the row containing [centre], or [first] when none does
     */
    fun pageAtCentre(tops: IntArray, bottoms: IntArray, centre: Int, first: Int): Int {
        val count = minOf(tops.size, bottoms.size)
        for (i in 0 until count) {
            if (centre >= tops[i] && centre < bottoms[i]) return first + i
        }
        return first
    }
}
