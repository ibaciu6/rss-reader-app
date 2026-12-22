package ro.ibaciu.reader

/** Plain-JVM checks for the pure D-pad/pointer policies.
 *  Run by tools/run_tests.sh (no JUnit dependency in this app). */
fun main() {
    // Selection: the selected-item jump clamps at both ends and
    // survives list shrinkage (mark-all-read, filter change).
    check(SelectionPolicy.move(0, 1, 10) == 1)
    check(SelectionPolicy.move(9, 1, 10) == 9)
    check(SelectionPolicy.move(0, -1, 10) == 0)
    check(SelectionPolicy.move(5, 10, 42) == 15)
    check(SelectionPolicy.move(5, -10, 42) == 0)
    check(SelectionPolicy.clamp(30, 12) == 11)
    check(SelectionPolicy.clamp(3, 0) == 0)
    check(SelectionPolicy.move(0, 1, 0) == 0)

    // Pointer: accelerates while held, clamps to viewport margin,
    // edge-scrolls only when pushed against an edge.
    check(PointerPolicy.speedPxPerSec(1200, 2f) > PointerPolicy.speedPxPerSec(0, 2f))
    val moved = PointerPolicy.move(
        PointerPolicy.Pos(100f, 100f), 1, 0, 16, 0, 1920, 1080, 2f, 20f,
    )
    check(moved.x > 100f && moved.y == 100f)
    val clamped = PointerPolicy.move(
        PointerPolicy.Pos(1910f, 1070f), 1, 1, 1000, 1200, 1920, 1080, 2f, 20f,
    )
    check(clamped.x <= 1900f && clamped.y <= 1060f)
    check(PointerPolicy.edgeScrollPx(PointerPolicy.Pos(500f, 540f), 1, 1080, 2f) == 0)
    check(PointerPolicy.edgeScrollPx(PointerPolicy.Pos(500f, 1070f), 1, 1080, 2f) > 0)
    check(PointerPolicy.edgeScrollPx(PointerPolicy.Pos(500f, 10f), -1, 1080, 2f) < 0)

    // Image URLs: relative/protocol-relative resolve, data: skipped.
    check(ImageUrlPolicy.resolve("//cdn.example.com/a.jpg", "") ==
        "https://cdn.example.com/a.jpg")
    check(ImageUrlPolicy.resolve("/img/a.jpg", "https://example.com/post/1") ==
        "https://example.com/img/a.jpg")
    check(ImageUrlPolicy.resolve("http://example.com/a.jpg", "") ==
        "http://example.com/a.jpg")
    check(ImageUrlPolicy.resolve("data:image/png;base64,xx", "") == null)
    check(ImageUrlPolicy.resolve("", "https://example.com/") == null)

    println("policy tests OK")
}
