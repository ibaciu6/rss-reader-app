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

    // Tranche 1: layout cycle, swipe, font, Play/Trailer links.
    // List is the default layout; drop-down position maps both ways.
    check(LayoutPolicy.defaultLayout == "list")
    check(LayoutPolicy.normalize(null) == "list")
    check(LayoutPolicy.normalize("bogus") == "list")
    check(LayoutPolicy.normalize("card") == "card")
    check(LayoutPolicy.next("card") == "list")
    check(LayoutPolicy.next("compact") == "magazine")
    check(LayoutPolicy.next("magazine") == "card")
    check(LayoutPolicy.labels == listOf("Card", "List", "Compact", "Magazine"))
    check(LayoutPolicy.indexOf("list") == 1)
    check(LayoutPolicy.at(1) == "list")
    check(LayoutPolicy.at(99) == "magazine" && LayoutPolicy.at(-1) == "card")
    check(LayoutPolicy.layouts.all { LayoutPolicy.at(LayoutPolicy.indexOf(it)) == it })
    check(SwipePolicy.action(200f, 10f, 72f) == "read")
    check(SwipePolicy.action(-200f, 10f, 72f) == "star")
    check(SwipePolicy.action(200f, 200f, 72f) == null)
    check(SwipePolicy.action(30f, 0f, 72f) == null)
    check(SwipePolicy.isPull(200f, 10f, 90f))
    check(!SwipePolicy.isPull(200f, 200f, 90f))
    check(FontPolicy.clampIndex(99) == FontPolicy.sizes.lastIndex)
    check(FontPolicy.size(-1) == FontPolicy.sizes.first())
    val html = "<a href=\"https://x/play?a=1&amp;b=2\">▶ Play</a> " +
        "<a href='https://y/t'>Trailer</a>"
    check(ArticleLinks.find(html, "Play") == "https://x/play?a=1&b=2")
    check(ArticleLinks.find(html, "Trailer") == "https://y/t")
    check(ArticleLinks.find(html, "Magnet") == null)

    check(LayoutPolicy.textColWeight(listMode = true) == 1f)
    check(LayoutPolicy.textColWeight(listMode = false) == 0f)
    check(LayoutPolicy.cardImageHeightDp in 120..200)
    check(LayoutPolicy.toolbarHeightDp >= LayoutPolicy.topButtonDp)

    // Generated action anchors are stripped from the body (native
    // buttons replace them); ordinary article links survive.
    val body = "<p><a href='https://x/p'>▶ Play</a><a href='https://x/t'>Trailer</a></p>" +
        "<p><a href='https://x/i'>IMDb</a><a href='https://x/m'>TMDb</a></p>" +
        "<p>Read <a href='https://example.com/a'>this article</a> and " +
        "<a href='https://example.com/ps'>PlayStation news</a>.</p>"
    val stripped = ArticleLinks.strip(body)
    check(!stripped.contains("Play</a>") && !stripped.contains("Trailer"))
    check(!stripped.contains("IMDb") && !stripped.contains("TMDb"))
    check(stripped.contains("this article") && stripped.contains("PlayStation news"))
    check(ArticleLinks.find(body, "IMDb") == "https://x/i")
    check(ArticleLinks.find(body, "Play") == "https://x/p")

    // PNG buttons: label only in img alt (feeds/buttons/ src).
    fun png(label: String, file: String, href: String) =
        "<a href='$href' target='_blank'><img src=" +
        "'https://ibaciu6.github.io/rss-generator/feeds/buttons/$file.png' " +
        "alt='$label' width='180' height='64'></a>"
    val pngBody = "<p>" + png("▶ Play", "play", "https://x/play?a=1&amp;b=2") +
        png("Trailer", "trailer", "https://x/t") + "</p><p>" +
        png("Magnet", "magnet", "magnet:?xt=1") +
        png("IMDb", "imdb", "https://x/i") +
        png("TMDb", "tmdb", "https://x/m") +
        png("EpGuides", "epguides", "https://x/e") + "</p>" +
        "<p><a href='https://example.com/photo'>" +
        "<img src='https://example.com/play.jpg' alt='Play'></a> keep</p>"
    check(ArticleLinks.find(pngBody, "Play") == "https://x/play?a=1&b=2")
    check(ArticleLinks.find(pngBody, "Trailer") == "https://x/t")
    check(ArticleLinks.find(pngBody, "Magnet") == "magnet:?xt=1")
    check(ArticleLinks.find(pngBody, "IMDb") == "https://x/i")
    check(ArticleLinks.find(pngBody, "TMDb") == "https://x/m")
    check(ArticleLinks.find(pngBody, "EpGuides") == "https://x/e")
    val pngStripped = ArticleLinks.strip(pngBody)
    check(!pngStripped.contains("feeds/buttons/"))
    check(pngStripped.contains("example.com/photo") && pngStripped.contains("keep"))

    // BACK never exits: root and article BACK show the sidebar
    // (article underneath stays open), sidebar-open BACK collapses
    // only the sidebar (no double-BACK exit, pane untouched).
    check(BackPolicy.next("root") == "openNav")
    check(BackPolicy.next("article") == "openNav")
    check(BackPolicy.next("nav") == "closeNav")
    check(BackPolicy.next("pointer") == "exitPointer")
    check(BackPolicy.next("search") == "clearSearch")
    check(BackPolicy.next("image") == "closeImage")

    // Coloured buttons match the feed/Inoreader colours.
    check(ActionButtonPolicy.colorHex("Play") == "#A6E3A1")
    check(ActionButtonPolicy.colorHex("Trailer") == "#CBA6F7")
    check(ActionButtonPolicy.colorHex("Magnet") == "#FAB387")
    check(ActionButtonPolicy.colorHex("IMDb") == "#F9E2AF")
    check(ActionButtonPolicy.colorHex("TMDb") == "#89B4FA")
    check(ActionButtonPolicy.colorHex("EpGuides") == "#94E2D5")
    check(ActionButtonPolicy.isPrimary("Play") && ActionButtonPolicy.isPrimary("Trailer"))
    check(!ActionButtonPolicy.isPrimary("IMDb"))
    check(ActionButtonPolicy.displayLabel("Play") == "▶ Play")
    check(ActionButtonPolicy.displayLabel("Trailer") == "Trailer")

    // Poster stripped from the body when shown as hero: wrapped in
    // the Play anchor, TMDb size variant, PNG buttons untouched,
    // unrelated images kept.
    val posterBody = "<p><a href='https://x/play'>" +
        "<img src='https://image.tmdb.org/t/p/w342/abc.jpg' alt='Poster'></a></p>" +
        png("▶ Play", "play", "https://x/play") +
        "<p>Synopsis <img src='https://example.com/still.jpg'></p>"
    val noPoster = ArticleLinks.stripPoster(
        posterBody, "https://image.tmdb.org/t/p/w500/abc.jpg")
    check(!noPoster.contains("abc.jpg"))
    check(noPoster.contains("feeds/buttons/play.png"))
    check(noPoster.contains("still.jpg") && noPoster.contains("Synopsis"))
    check(ArticleLinks.stripPoster(posterBody, "") == posterBody)
    check(ArticleLinks.stripPoster(posterBody, "https://x/other.jpg") == posterBody)

    // Tranche 2: grouping, magazine columns, themes, bg, TTS.
    check(GroupPolicy.next("none") == "feed")
    check(GroupPolicy.next("date") == "none")
    check(GroupPolicy.normalize("bogus") == "none")
    val dayStart = 1_700_000_000_000L
    check(GroupPolicy.dateBucket(dayStart + 1000, dayStart + 2000, dayStart) == "Today")
    check(GroupPolicy.dateBucket(dayStart - 1000, dayStart + 2000, dayStart) == "Yesterday")
    check(GroupPolicy.dateBucket(dayStart - 90_000_000L, dayStart, dayStart) == "Earlier")
    check(MagazinePolicy.columns(390, false) == 2)
    check(MagazinePolicy.columns(960, true) == 3)
    check(MagazinePolicy.columns(1280, true) == 4)
    check(MagazinePolicy.heroImageHeightDp in 140..240)
    check(MagazinePolicy.cellImageHeightDp in 80..160)
    check(ThemePolicy.next("catppuccin") == "midnight")
    check(ThemePolicy.next("light") == "catppuccin")
    check(ThemePolicy.normalize("bogus") == "catppuccin")
    check(BgPolicy.next(0) == 1 && BgPolicy.next(6) == 0)
    check(BgPolicy.normalize(2) == 0)
    check(TtsPolicy.speed(99) == 1.5f && TtsPolicy.speed(-1) == 0.75f)

    // Tranche 3: tags, rules, saved-search scope, OPML export, cache.
    check(LibraryPolicy.normalizeTag("  Tech News! ") == "tech-news")
    check(LibraryPolicy.normalizeTag("AI") == "ai")
    val starRule = Rule(1, "kotlin", "star", "")
    check(LibraryPolicy.ruleMatches(starRule, "Kotlin 2.0", "", "Blog"))
    check(LibraryPolicy.ruleMatches(starRule, "News", "about KOTLIN", "Blog"))
    check(!LibraryPolicy.ruleMatches(starRule, "News", "other", "Blog"))
    check(!LibraryPolicy.ruleMatches(Rule(2, "x", "mute", "", false), "x", "", ""))
    check(LibraryPolicy.inScope("unread", false, false, "F", "Feed", emptySet()))
    check(!LibraryPolicy.inScope("unread", true, false, "F", "Feed", emptySet()))
    check(LibraryPolicy.inScope("folder:Tech", true, false, "Tech", "Feed", emptySet()))
    check(LibraryPolicy.inScope("tag:ai", true, false, "F", "Feed", setOf("ai")))
    check(!LibraryPolicy.inScope("tag:ai", true, false, "F", "Feed", setOf("ml")))
    val opml = LibraryPolicy.buildOpml(listOf(
        Feed("A & B", "Tech", "https://x/feed?a=1&b=2", "https://x/", 0),
        Feed("C", "News", "https://y/rss", "", 1)))
    check(opml.contains("A &amp; B") && opml.contains("a=1&amp;b=2"))
    check(opml.contains("text=\"Tech\"") && opml.contains("text=\"News\""))
    check(LibraryPolicy.nextCacheCap(16) == 32)
    check(LibraryPolicy.nextCacheCap(128) == 16)
    check(LibraryPolicy.normalizeQuote(" a\n  b ") == "a b")

    // Options drop-downs: every value setting maps both ways,
    // no tap-to-cycle (labels shown are the values applied).
    check(OptionsPolicy.boolLabels == listOf("Off", "On"))
    check(OptionsPolicy.boolIndex(true) == 1 && OptionsPolicy.boolAt(1))
    check(OptionsPolicy.boolIndex(false) == 0 && !OptionsPolicy.boolAt(0))
    check(OptionsPolicy.sortAt(OptionsPolicy.sortIndex(true)))
    check(!OptionsPolicy.sortAt(OptionsPolicy.sortIndex(false)))
    check(OptionsPolicy.widgetAt(OptionsPolicy.widgetIndex(true)))
    check(!OptionsPolicy.widgetAt(OptionsPolicy.widgetIndex(false)))
    // Options rows bounded both sides: long values cannot crush labels
    check(OptionsPolicy.labelWeight > 0f && OptionsPolicy.spinnerWeight > 0f)
    check(OptionsPolicy.labelWeight + OptionsPolicy.spinnerWeight > 1f)
    check(OptionsPolicy.labelMaxLines == 2)
    check(OptionsPolicy.closeLabel.contains("✕"))
    check(OptionsPolicy.keepOpenUntilClose)
    check(GroupPolicy.labels == listOf("None", "By feed", "By date"))
    check(GroupPolicy.modes.all { GroupPolicy.at(GroupPolicy.indexOf(it)) == it })
    check(ThemePolicy.names.all { ThemePolicy.at(ThemePolicy.indexOf(it)) == it })
    check(ThemePolicy.labels.size == ThemePolicy.names.size)
    check(BgPolicy.hours.all { BgPolicy.at(BgPolicy.indexOf(it)) == it })
    check(BgPolicy.labels == listOf("Off", "Every 1h", "Every 3h", "Every 6h"))
    check(FontPolicy.labels == listOf("14sp", "16sp", "17sp", "19sp", "21sp", "24sp"))
    check(TtsPolicy.labels == listOf("0.75x", "1.0x", "1.25x", "1.5x"))
    check(LibraryPolicy.cacheCapLabels == listOf("16MB", "32MB", "64MB", "128MB"))
    check(LibraryPolicy.cacheCapsMb.all {
        LibraryPolicy.cacheCapAt(LibraryPolicy.cacheCapIndex(it)) == it })
    check(LibraryPolicy.cacheCapAt(99) == 128 && LibraryPolicy.cacheCapAt(-1) == 16)

    // Article top buttons: large, two rows of five on a phone,
    // one row on wide/TV, never the old crammed 48dp row.
    check(ArticleToolbarPolicy.buttonHeightDp >= 60)
    check(ArticleToolbarPolicy.libraryHeightDp >= 52)
    check(ArticleToolbarPolicy.columns(390) == 5)
    check(ArticleToolbarPolicy.rows(10, 390) == 2)
    check(ArticleToolbarPolicy.columns(960) == 10)
    check(ArticleToolbarPolicy.rows(10, 960) == 1)
    check(ArticleToolbarPolicy.textSizeSp >= 16f)

    println("policy tests OK")
}
