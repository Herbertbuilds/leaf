import io.herbert.leaf.Sniff

/** The manifest's VIEW filter must offer exactly the renderable types Sniff lists. */
fun main() {
    val manifest = java.io.File("AndroidManifest.xml").readText()
    val mimes = Regex("""<data\s+android:mimeType="([^"]+)"""")
        .findAll(manifest).map { it.groupValues[1] }.toSet()

    // octet-stream is a picker convenience, never promised in the VIEW filter.
    val promised = Sniff.MIME_TYPES.toSet() - "application/octet-stream"
    val missing = promised - mimes
    val extra = mimes - promised

    var failures = 0
    fun report(label: String, set: Set<String>) {
        if (set.isEmpty()) {
            println("  ok    $label")
        } else {
            failures++
            println("  FAIL  $label: ${set.sorted()}")
        }
    }
    println("manifest vs Sniff.MIME_TYPES")
    report("no Sniff type missing from the manifest", missing)
    report("no manifest type Sniff does not list", extra)

    if (failures > 0) {
        println("\n$failures format-table check(s) failed")
        kotlin.system.exitProcess(1)
    }
    println("\nall format-table checks passed")
}
