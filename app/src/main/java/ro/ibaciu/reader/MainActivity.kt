package ro.ibaciu.reader

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Html
import android.text.format.DateUtils
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import kotlin.concurrent.thread

// Catppuccin Mocha
object C {
    val base = Color.parseColor("#1E1E2E"); val mantle = Color.parseColor("#181825")
    val surface = Color.parseColor("#313244"); val surfaceHi = Color.parseColor("#45475A")
    val overlay = Color.parseColor("#6C7086")
    val text = Color.parseColor("#CDD6F4"); val subtext = Color.parseColor("#A6ADC8")
    val mauve = Color.parseColor("#CBA6F7"); val blue = Color.parseColor("#89B4FA")
    val green = Color.parseColor("#A6E3A1"); val yellow = Color.parseColor("#F9E2AF")
}

/** Pure selection maths for the article list (unit-testable logic,
 *  kept free of Android types). */
object SelectionPolicy {
    fun clamp(pos: Int, count: Int): Int =
        if (count <= 0) 0 else pos.coerceIn(0, count - 1)

    fun move(pos: Int, delta: Int, count: Int): Int = clamp(pos + delta, count)
}

/** Pure virtual-pointer maths, same behaviour as rss-player-app:
 *  precise at first, accelerates while a direction is held. */
object PointerPolicy {
    data class Pos(val x: Float, val y: Float)

    fun speedPxPerSec(heldMs: Long, density: Float): Float {
        val t = heldMs.coerceIn(0L, 1200L) / 1200f
        return (260f + (1150f - 260f) * t * t) * density
    }

    fun move(
        pos: Pos, dirX: Int, dirY: Int, dtMs: Long, heldMs: Long,
        width: Int, height: Int, density: Float, marginPx: Float,
    ): Pos {
        if (width <= 0 || height <= 0) return pos
        val dist = speedPxPerSec(heldMs, density) * dtMs / 1000f
        val scale = if (dirX != 0 && dirY != 0) 0.7071f else 1f
        return Pos(
            (pos.x + dirX * dist * scale)
                .coerceIn(marginPx, (width - marginPx).coerceAtLeast(marginPx)),
            (pos.y + dirY * dist * scale)
                .coerceIn(marginPx, (height - marginPx).coerceAtLeast(marginPx)),
        )
    }

    fun edgeScrollPx(pos: Pos, dirY: Int, height: Int, density: Float): Int {
        if (height <= 0 || dirY == 0) return 0
        val edge = 28f * density
        val atEdge = (dirY < 0 && pos.y <= edge) || (dirY > 0 && pos.y >= height - edge)
        return if (atEdge) (dirY * 14f * density).toInt() else 0
    }
}

/** Pure tranche-1 policies (layout, swipe, font, action links). */
object LayoutPolicy {
    // Bounded chrome/card sizes (dp): a weighted text column inside a
    // vertical card, or an unbounded toolbar, inflates the item/top
    // bar to fill the screen and pushes title/meta below the fold.
    const val toolbarHeightDp = 56
    const val topButtonDp = 48
    const val cardImageHeightDp = 170
    fun textColWeight(listMode: Boolean) = if (listMode) 1f else 0f
    val layouts = listOf("card", "list", "compact")
    fun normalize(v: String?) = if (v in layouts) v!! else "card"
    fun next(v: String) = layouts[(layouts.indexOf(normalize(v)) + 1) % layouts.size]
    fun label(v: String) = normalize(v).replaceFirstChar { it.uppercase() }
}
object SwipePolicy {
    // right = mark read, left = star; vertical-dominant = scroll/pull.
    fun action(dx: Float, dy: Float, thresholdPx: Float): String? = when {
        kotlin.math.abs(dx) < thresholdPx -> null
        kotlin.math.abs(dx) < kotlin.math.abs(dy) * 1.5f -> null
        dx > 0 -> "read"; else -> "star"
    }
    fun isPull(dy: Float, dx: Float, thresholdPx: Float) =
        dy > thresholdPx && dy > kotlin.math.abs(dx) * 1.5f
}
object FontPolicy {
    val sizes = listOf(14f, 16f, 17f, 19f, 21f, 24f)
    fun clampIndex(i: Int) = i.coerceIn(0, sizes.lastIndex)
    fun size(i: Int) = sizes[clampIndex(i)]
}
object ArticleLinks {
    /** Action hrefs generated into streaming feed bodies. They are
     *  rendered as native buttons, so the anchors must be stripped
     *  from the body or they duplicate as concatenated links
     *  ("PlayTrailer", "IMDbTMDb") under the poster. */
    val labels = listOf("Play", "Trailer", "Magnet", "IMDb", "TMDb", "EpGuides")
    private val anchor = Regex("""<a[^>]+href=["']([^"']+)["'][^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    fun normalize(text: String): String = text.replace(Regex("<[^>]+>"), "")
        .replace("▶", "").replace("&nbsp;", " ").trim()
    fun find(html: String, label: String): String? =
        anchor.findAll(html).firstOrNull {
            normalize(it.groupValues[2]).equals(label, ignoreCase = true)
        }?.groupValues?.get(1)?.replace("&amp;", "&")
    fun strip(html: String): String {
        var out = anchor.replace(html) { m ->
            if (labels.any { normalize(m.groupValues[2]).equals(it, true) }) "" else m.value
        }
        // Drop wrappers left empty by stripping (button rows).
        out = out.replace(Regex("""<(p|div)[^>]*>\s*(<br\s*/?>)?\s*</\1>""",
            RegexOption.IGNORE_CASE), "")
        return out
    }
}

/** Pure BACK layering: BACK surfaces the feed sidebar instead of
 *  exiting; closing the sidebar arms a short exit window so a
 *  second BACK really leaves. */
object BackPolicy {
    fun next(state: String, exitArmed: Boolean): String = when (state) {
        "pointer" -> "exitPointer"
        "nav" -> "closeNav"
        "article" -> "articleToNav"
        "search" -> "clearSearch"
        else -> if (exitArmed) "exit" else "openNav"
    }
}

class MainActivity : Activity() {
    private lateinit var store: Store
    private var articles: List<Article> = emptyList()
    private var filter: String = "unread"          // unread | all | starred | folder:X | feed:X
    private var query: String = ""
    private lateinit var rootView: FrameLayout
    private lateinit var list: ListView
    private lateinit var adapter: ArticleAdapter
    private lateinit var titleBar: TextView
    private lateinit var status: TextView
    private lateinit var searchBox: EditText
    private lateinit var navPanel: LinearLayout
    private var navScroll: ScrollView? = null
    private lateinit var articlePanel: ScrollView
    private val topButtons = mutableListOf<Button>()
    private var current: Article? = null
    private val prefs by lazy { getSharedPreferences("reader", MODE_PRIVATE) }
    private var layoutMode = "card"
    private var unreadOnly = false
    private var sortNewest = true
    private var fontIndex = 2
    private var refreshing = false
    private var backExitArmedUntil = 0L
    private lateinit var progress: ProgressBar
    private lateinit var emptyView: TextView

    // D-pad selection. The ListView selector is drawn *behind* the
    // opaque card background, so the old selector-only highlight was
    // invisible on Fire TV and selection appeared not to move. The
    // selected card itself is highlighted instead, driven by this
    // explicit position (see refreshSelectionHighlight).
    private var selectedPos = 0

    // Virtual pointer (Fire TV), same model as rss-player-app.
    private lateinit var cursorView: CursorView
    private var pointerMode = false
    private var cursorPos = PointerPolicy.Pos(0f, 0f)
    private val heldDirs = mutableSetOf<Int>()
    private var holdStartMs = 0L
    private var lastTickMs = 0L
    private var lastHoverMs = 0L
    private var menuDownMs = 0L
    private var menuLongFired = false
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        layoutMode = LayoutPolicy.normalize(prefs.getString("layout", "card"))
        unreadOnly = prefs.getBoolean("unreadOnly", false)
        sortNewest = prefs.getBoolean("sortNewest", true)
        fontIndex = FontPolicy.clampIndex(prefs.getInt("fontIndex", 2))
        articles = store.all()
        setContentView(buildUi())
        render()
        focusList()
        if (articles.isEmpty()) refresh()
        else status.text = "${articles.size} cached · tap ⟳ to refresh" +
            if (isTv) " · D-pad selects, OK opens, MENU nav, hold MENU pointer" else ""
    }

    private val isTv: Boolean get() =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature("amazon.hardware.fire_tv") ||
            packageManager.hasSystemFeature("android.software.leanback")

    private fun focusableBg(bg: Int): StateListDrawable {
        val focused = GradientDrawable().apply {
            setColor(C.surfaceHi); cornerRadius = dp(14).toFloat()
            setStroke(dp(3), C.mauve)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), rounded(bg))
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun rounded(bg: Int, radius: Int = 14): GradientDrawable =
        GradientDrawable().apply { setColor(bg); cornerRadius = dp(radius).toFloat() }

    /** Selected article card: lighter fill + thick mauve ring, on the
     *  card itself so it cannot be hidden behind it. */
    private fun selectedCardBg(): GradientDrawable = GradientDrawable().apply {
        setColor(C.surfaceHi); cornerRadius = dp(14).toFloat()
        setStroke(dp(3), C.mauve)
    }

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(C.base) }
        rootView = root
        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(C.mantle); setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(-1, dp(LayoutPolicy.toolbarHeightDp))
        }
        top.addView(topButton("☰") { toggleNav() })
        titleBar = TextView(this).apply {
            text = "Unread"; setTextColor(C.text); textSize = 20f
            setTypeface(null, Typeface.BOLD); setPadding(dp(8), 0, 0, 0)
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        top.addView(titleBar)
        if (isTv) top.addView(topButton("🖱") { enterPointerMode() })
        top.addView(topButton("⚙") { showOptions() })
        top.addView(topButton("✓✓") { markAllRead() })
        top.addView(topButton("⟳") { refresh() })
        main.addView(top)

        searchBox = EditText(this).apply {
            hint = "Search articles"; setHintTextColor(C.overlay); setTextColor(C.text)
            background = rounded(C.surface, 12); setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(10), dp(12), dp(4)) }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) {
                    query = s?.toString() ?: ""; selectedPos = 0; render()
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true; visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(-1, dp(4))
        }
        main.addView(progress)
        main.addView(searchBox)

        status = TextView(this).apply {
            setTextColor(C.subtext); textSize = 12f; setPadding(dp(14), dp(4), dp(14), dp(4))
        }
        main.addView(status)

        adapter = ArticleAdapter(emptyList())
        list = ListView(this).apply {
            divider = null
            // No selector: selection is painted on the card itself.
            selector = ColorDrawable(Color.TRANSPARENT)
            isFocusable = true; isFocusableInTouchMode = false
            itemsCanFocus = false
            choiceMode = AbsListView.CHOICE_MODE_SINGLE
            setPadding(dp(8), 0, dp(8), dp(12)); clipToPadding = false
            this.adapter = this@MainActivity.adapter
            setOnItemClickListener { _, _, pos, _ ->
                selectedPos = pos; openArticle(visible()[pos])
            }
            setOnItemLongClickListener { _, _, pos, _ ->
                selectedPos = pos; toggleStar(visible()[pos]); true
            }
            setOnItemSelectedListener(object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?, view: View?, pos: Int, id: Long,
                ) {
                    if (pos != selectedPos) { selectedPos = pos; refreshSelectionHighlight() }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            })
        }
        emptyView = TextView(this).apply {
            text = "No articles here. Pull down or tap ⟳ to refresh."
            setTextColor(C.subtext); textSize = 16f; gravity = Gravity.CENTER
            setPadding(dp(24), dp(48), dp(24), dp(48)); visibility = View.GONE
        }
        list.emptyView = emptyView
        var downX = 0f; var downY = 0f
        list.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y; false }
                MotionEvent.ACTION_MOVE -> {
                    val dy = ev.y - downY
                    if (list.firstVisiblePosition == 0 &&
                        (list.getChildAt(0)?.top ?: 0) >= 0 && dy > dp(24)
                    ) status.text = if (SwipePolicy.isPull(dy, ev.x - downX, dp(90).toFloat()))
                        "Release to refresh" else "Pull to refresh…"
                    false
                }
                MotionEvent.ACTION_UP -> {
                    val dx = ev.x - downX; val dy = ev.y - downY
                    val atTop = list.firstVisiblePosition == 0 &&
                        (list.getChildAt(0)?.top ?: 0) >= 0
                    when {
                        atTop && SwipePolicy.isPull(dy, dx, dp(90).toFloat()) -> {
                            refresh(); true
                        }
                        else -> {
                            val act = SwipePolicy.action(dx, dy, dp(72).toFloat())
                            val pos = list.pointToPosition(downX.toInt(), downY.toInt())
                            if (act != null && pos != AdapterView.INVALID_POSITION) {
                                selectedPos = pos
                                val a = visible().getOrNull(pos)
                                if (a != null) {
                                    if (act == "read") markRead(a) else toggleStar(a)
                                }
                                true
                            } else false
                        }
                    }
                }
                else -> false
            }
        }
        main.addView(emptyView)
        main.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(main, FrameLayout.LayoutParams(-1, -1))

        articlePanel = ScrollView(this).apply {
            setBackgroundColor(C.base); visibility = View.GONE
            isFocusable = true; isFocusableInTouchMode = false
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        root.addView(articlePanel)

        // Nav above the article so MENU works from inside an article.
        navPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(C.mantle)
            visibility = View.GONE; setPadding(dp(16), dp(20), dp(16), dp(20))
            layoutParams = FrameLayout.LayoutParams(dp(300), -1, Gravity.START)
            elevation = dp(8).toFloat()
        }
        root.addView(navPanel)

        cursorView = CursorView(this).apply { visibility = View.GONE }
        root.addView(cursorView, FrameLayout.LayoutParams(-1, -1))
        return root
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; setTextColor(C.text); background = focusableBg(C.surface)
        isFocusable = true; isFocusableInTouchMode = false
        minWidth = dp(48); minHeight = dp(48); setPadding(dp(12), 0, dp(12), 0)
        layoutParams = LinearLayout.LayoutParams(-2, dp(48))
        setOnClickListener { onClick() }
    }

    private fun topButton(label: String, onClick: () -> Unit): Button =
        button(label, onClick).also {
            it.minWidth = 0; it.minHeight = 0; it.setPadding(0, 0, 0, 0)
            it.textSize = 18f
            it.layoutParams = LinearLayout.LayoutParams(
                dp(LayoutPolicy.topButtonDp), dp(LayoutPolicy.topButtonDp))
            topButtons.add(it)
        }

    private fun visible(): List<Article> {
        var v = when {
            filter == "unread" -> articles.filter { !it.read }
            filter == "starred" -> articles.filter { it.starred }
            filter.startsWith("folder:") -> articles.filter { it.folder == filter.drop(7) }
            filter.startsWith("feed:") -> articles.filter { it.feedTitle == filter.drop(5) }
            else -> articles
        }
        if (unreadOnly) v = v.filter { !it.read }
        v = if (sortNewest) v.sortedByDescending { it.published }
            else v.sortedBy { it.published }
        if (query.isNotBlank()) v = v.filter {
            it.title.contains(query, true) || it.feedTitle.contains(query, true) ||
                FeedEngine.excerpt(it.bodyHtml, 500).contains(query, true)
        }
        return v
    }

    private fun render() {
        titleBar.text = when {
            filter == "unread" -> "Unread"; filter == "all" -> "All articles"
            filter == "starred" -> "Starred"
            filter.startsWith("folder:") -> filter.drop(7)
            filter.startsWith("feed:") -> filter.drop(5); else -> "Reader"
        }
        val items = visible()
        selectedPos = SelectionPolicy.clamp(selectedPos, items.size)
        // Reuse one adapter: replacing it on every render reset the
        // ListView selection/scroll, another reason D-pad position
        // appeared lost.
        adapter.items = items
        adapter.notifyDataSetChanged()
        if (items.isNotEmpty()) {
            list.setItemChecked(selectedPos, true)
            list.setSelection(selectedPos)
        }
        val unread = articles.count { !it.read }
        if (!refreshing) status.text =
            "${items.size} shown · $unread unread · ${LayoutPolicy.label(layoutMode)}" +
            (if (unreadOnly) " · unread only" else "") +
            (if (sortNewest) " · newest" else " · oldest") +
            if (items.isNotEmpty()) " · ${selectedPos + 1}/${items.size}" else ""
        emptyView.text = when {
            articles.isEmpty() -> "No cached articles yet.\nPull down or tap ⟳ to refresh."
            query.isNotBlank() -> "No matches for \"$query\"."
            unreadOnly -> "All caught up — no unread articles here."
            else -> "No articles here. Pull down or tap ⟳ to refresh."
        }
        list.post { refreshSelectionHighlight() }
        buildNav()
    }

    /** Paint the selection ring on the visible cards. */
    private fun refreshSelectionHighlight() {
        for (i in 0 until list.childCount) {
            val wrap = list.getChildAt(i) as? LinearLayout ?: continue
            val card = wrap.getChildAt(0) ?: continue
            val pos = list.firstVisiblePosition + i
            card.background = if (pos == selectedPos) selectedCardBg() else rounded(C.surface)
        }
    }

    private fun focusList() {
        list.post {
            list.requestFocus()
            if (adapter.count > 0) {
                list.setSelection(selectedPos)
                list.setItemChecked(selectedPos, true)
            }
            refreshSelectionHighlight()
        }
    }

    /** Move the D-pad selection by [delta] items and scroll it into
     *  view. This is the selected-item jump the remote drives. */
    private fun moveSelection(delta: Int) {
        val items = visible()
        if (items.isEmpty()) return
        selectedPos = SelectionPolicy.move(selectedPos, delta, items.size)
        list.requestFocus()
        list.setItemChecked(selectedPos, true)
        list.setSelection(selectedPos)
        list.smoothScrollToPosition(selectedPos)
        status.text = "${selectedPos + 1}/${items.size} · ${items[selectedPos].feedTitle}"
        list.post { refreshSelectionHighlight() }
    }

    private fun openSelected() {
        val items = visible()
        if (items.isEmpty()) return
        selectedPos = SelectionPolicy.clamp(selectedPos, items.size)
        openArticle(items[selectedPos])
    }

    private fun savePrefs() {
        prefs.edit().putString("layout", layoutMode)
            .putBoolean("unreadOnly", unreadOnly)
            .putBoolean("sortNewest", sortNewest)
            .putInt("fontIndex", fontIndex).apply()
    }

    /** Secondary view options, global/sticky across feeds. */
    private fun showOptions() {
        val items = arrayOf(
            "Layout: ${LayoutPolicy.label(layoutMode)} (tap to change)",
            "Unread only: ${if (unreadOnly) "on" else "off"}",
            "Sort: ${if (sortNewest) "newest first" else "oldest first"}",
            "Article font: ${FontPolicy.size(fontIndex).toInt()}sp (tap to enlarge)",
        )
        AlertDialog.Builder(this).setTitle("Options")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> layoutMode = LayoutPolicy.next(layoutMode)
                    1 -> unreadOnly = !unreadOnly
                    2 -> sortNewest = !sortNewest
                    3 -> fontIndex = FontPolicy.clampIndex(
                        if (fontIndex >= FontPolicy.sizes.lastIndex) 0 else fontIndex + 1)
                }
                savePrefs(); selectedPos = 0; render()
                if (articlePanel.visibility == View.VISIBLE) current?.let { openArticle(it) }
            }.setNegativeButton("Close", null).show()
    }

    private fun markRead(a: Article) {
        if (!a.read) { a.read = true; store.setRead(a.id, true) }
        Toast.makeText(this, "Marked read", Toast.LENGTH_SHORT).show()
        render()
    }

    private fun toggleStar(a: Article) {
        a.starred = !a.starred; store.setStarred(a.id, a.starred)
        Toast.makeText(this, if (a.starred) "Starred" else "Unstarred", Toast.LENGTH_SHORT).show()
        render()
    }

    private fun buildNav() {
        navPanel.removeAllViews()
        fun row(label: String, count: Int?, f: String?, bold: Boolean = false, indent: Int = 0,
                action: (() -> Unit)? = null) {
            val tv = TextView(this).apply {
                text = if (count != null) "$label   $count" else label
                setTextColor(if (f != null && filter == f) C.mauve else C.text)
                textSize = 16f; setPadding(dp(8 + indent), dp(10), dp(8), dp(10))
                if (bold) setTypeface(null, Typeface.BOLD)
                isFocusable = true; isFocusableInTouchMode = false
                background = focusableBg(C.mantle)
                setOnClickListener {
                    if (action != null) action()
                    else if (f != null) selectFilter(f)
                }
            }
            navPanel.addView(tv)
        }
        row("● Unread", articles.count { !it.read }, "unread", true)
        row("All articles", articles.size, "all")
        row("★ Starred", articles.count { it.starred }, "starred")
        if (isTv) row("🖱 Pointer (hold MENU)", null, null) {
            navPanel.visibility = View.GONE; enterPointerMode()
        }
        val scroll = ScrollView(this); navScroll = scroll
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        articles.groupBy { it.folder }.toSortedMap().forEach { (folder, arts) ->
            inner.addView(TextView(this).apply {
                text = "$folder   ${arts.count { !it.read }}"
                setTextColor(if (filter == "folder:$folder") C.mauve else C.blue)
                textSize = 15f; setTypeface(null, Typeface.BOLD); setPadding(dp(8), dp(16), dp(8), dp(6))
                isFocusable = true; isFocusableInTouchMode = false
                background = focusableBg(C.mantle)
                setOnClickListener { selectFilter("folder:$folder") }
            })
            arts.groupBy { it.feedTitle }.toSortedMap().forEach { (feed, fa) ->
                inner.addView(TextView(this).apply {
                    text = "$feed   ${fa.count { !it.read }}"
                    setTextColor(if (filter == "feed:$feed") C.mauve else C.subtext)
                    textSize = 14f; setPadding(dp(24), dp(8), dp(8), dp(8))
                    isFocusable = true; isFocusableInTouchMode = false
                    background = focusableBg(C.mantle)
                    setOnClickListener { selectFilter("feed:$feed") }
                })
            }
        }
        scroll.addView(inner); navPanel.addView(scroll)
    }

    private fun selectFilter(f: String) {
        filter = f; selectedPos = 0
        navPanel.visibility = View.GONE
        articlePanel.visibility = View.GONE; current = null
        render(); focusList()
    }

    private fun toggleNav() {
        navPanel.visibility = if (navPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        if (navPanel.visibility == View.VISIBLE) {
            navPanel.bringToFront()
            if (pointerMode) cursorView.bringToFront()
            navPanel.post { navPanel.getChildAt(0)?.requestFocus() }
        } else if (articlePanel.visibility == View.VISIBLE) {
            articlePanel.requestFocus()
        } else focusList()
    }

    // ------------------------------------------------------------------
    // Remote keys. dispatchKeyEvent runs ahead of the focused view, so
    // BACK/MENU/D-pad work even when focus sits in the search field,
    // on a link in the article, or nowhere useful — the same BACK
    // intercept rss-player-app uses against the embed iframe trap.
    // ------------------------------------------------------------------
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (pointerMode) return dispatchPointerKey(event)

        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            // Short press: nav toggle. Long press (600ms): pointer.
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount == 0) {
                        menuDownMs = SystemClock.uptimeMillis()
                        menuLongFired = false
                        mainHandler.postDelayed({
                            if (menuDownMs > 0L && !menuLongFired) {
                                menuLongFired = true
                                navPanel.visibility = View.GONE
                                enterPointerMode()
                            }
                        }, 600)
                    }
                    return true
                }
                KeyEvent.ACTION_UP -> {
                    val wasLong = menuLongFired
                    menuDownMs = 0L; menuLongFired = false
                    if (!wasLong) toggleNav()
                    return true
                }
            }
            return true
        }

        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                if (!handleBack()) super.onBackPressed()
            }
            return true
        }

        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)

        val navOpen = navPanel.visibility == View.VISIBLE
        val articleOpen = articlePanel.visibility == View.VISIBLE
        val focus = currentFocus
        val focusInTopBar = focus != null && topButtons.any { it === focus }
        val focusInArticleActions = focus?.tag == "articleAction"

        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (!articleOpen) { refresh(); return true }
            }
            KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_BOOKMARK -> {
                val target = if (articleOpen) current
                    else visible().getOrNull(selectedPos)
                target?.let { toggleStar(it); if (articleOpen) openArticle(it) }
                return true
            }
        }

        if (navOpen) {
            // System focus walks the nav rows; RIGHT/BACK leave it.
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) { toggleNav(); return true }
            return super.dispatchKeyEvent(event)
        }

        if (articleOpen) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN,
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    articlePanel.smoothScrollBy(0, dp(400)); return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP,
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    if (articlePanel.scrollY <= 0 && !focusInArticleActions) {
                        // At the top, UP reaches the article actions.
                        (articlePanel.getChildAt(0) as? LinearLayout)
                            ?.getChildAt(0)?.let { row ->
                                (row as? LinearLayout)?.getChildAt(0)?.requestFocus()
                            }
                    } else articlePanel.smoothScrollBy(0, -dp(400))
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (!focusInArticleActions) { stepArticle(-1); return true }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (!focusInArticleActions) { stepArticle(1); return true }
                }
                KeyEvent.KEYCODE_MEDIA_NEXT -> { stepArticle(1); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { stepArticle(-1); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (!focusInArticleActions) {
                        current?.let {
                            if (it.link.isNotBlank())
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it.link)))
                        }
                        return true
                    }
                }
            }
            return super.dispatchKeyEvent(event)
        }

        // Article list.
        if (focus === searchBox) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> { focusList(); return true }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    topButtons.firstOrNull()?.requestFocus(); return true
                }
            }
            return super.dispatchKeyEvent(event)
        }
        if (focusInTopBar) {
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) { focusList(); return true }
            return super.dispatchKeyEvent(event)
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> { moveSelection(1); return true }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (selectedPos <= 0) topButtons.firstOrNull()?.requestFocus()
                else moveSelection(-1)
                return true
            }
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                moveSelection(10); return true
            }
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                moveSelection(-10); return true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { moveSelection(1); return true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { moveSelection(-1); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { toggleNav(); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.repeatCount == 0) openSelected()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** Layered BACK, intercepted before the focused view (search
     *  field, article links) can swallow it. BACK shows the feed
     *  sidebar (from article or list); BACK in the sidebar closes
     *  it and arms exit, so an immediate second BACK leaves. */
    private fun handleBack(): Boolean {
        val state = when {
            pointerMode -> "pointer"
            navPanel.visibility == View.VISIBLE -> "nav"
            articlePanel.visibility == View.VISIBLE -> "article"
            currentFocus === searchBox || query.isNotEmpty() -> "search"
            else -> "root"
        }
        when (BackPolicy.next(state, SystemClock.uptimeMillis() < backExitArmedUntil)) {
            "exitPointer" -> exitPointerMode()
            "closeNav" -> {
                navPanel.visibility = View.GONE
                backExitArmedUntil = SystemClock.uptimeMillis() + 2500
                if (articlePanel.visibility == View.VISIBLE) articlePanel.requestFocus()
                else focusList()
                Toast.makeText(this, "BACK again to exit", Toast.LENGTH_SHORT).show()
            }
            "articleToNav" -> {
                articlePanel.visibility = View.GONE; current = null
                render(); toggleNav()
            }
            "clearSearch" -> {
                if (query.isNotEmpty()) searchBox.setText("")
                focusList()
            }
            "openNav" -> toggleNav()
            else -> return false
        }
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!handleBack()) super.onBackPressed()
    }

    // ------------------------------------------------------------------
    // Virtual pointer (Fire TV), ported from rss-player-app: D-pad
    // cursor, OK taps at the cursor (native touch dispatch, so list
    // items, buttons, search and article links all work), BACK/MENU
    // exit, edge-scrolls the list/article/nav.
    // ------------------------------------------------------------------
    private val pointerTick = object : Runnable {
        override fun run() {
            if (!pointerMode || heldDirs.isEmpty()) return
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastTickMs).coerceIn(1L, 50L)
            lastTickMs = now
            val dirX = (if (KeyEvent.KEYCODE_DPAD_RIGHT in heldDirs) 1 else 0) -
                (if (KeyEvent.KEYCODE_DPAD_LEFT in heldDirs) 1 else 0)
            val dirY = (if (KeyEvent.KEYCODE_DPAD_DOWN in heldDirs) 1 else 0) -
                (if (KeyEvent.KEYCODE_DPAD_UP in heldDirs) 1 else 0)
            val density = resources.displayMetrics.density
            cursorPos = PointerPolicy.move(
                cursorPos, dirX, dirY, dt, now - holdStartMs,
                cursorView.width, cursorView.height, density, dp(10).toFloat(),
            )
            cursorView.setCursor(cursorPos.x, cursorPos.y)
            val scroll = PointerPolicy.edgeScrollPx(
                cursorPos, dirY, cursorView.height, density,
            )
            if (scroll != 0) when {
                navPanel.visibility == View.VISIBLE -> navScroll?.smoothScrollBy(0, scroll)
                articlePanel.visibility == View.VISIBLE -> articlePanel.smoothScrollBy(0, scroll)
                else -> list.smoothScrollBy(scroll, 0)
            }
            if (now - lastHoverMs > 90) {
                lastHoverMs = now
                dispatchHover(cursorPos.x, cursorPos.y)
            }
            mainHandler.postDelayed(this, 16)
        }
    }

    private fun dispatchPointerKey(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (heldDirs.isEmpty()) {
                        holdStartMs = SystemClock.uptimeMillis()
                        lastTickMs = holdStartMs
                        mainHandler.post(pointerTick)
                    }
                    heldDirs.add(event.keyCode)
                } else if (event.action == KeyEvent.ACTION_UP) {
                    heldDirs.remove(event.keyCode)
                }
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) tapAtCursor()
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    exitPointerMode()
                }
            }
        }
        return true
    }

    private fun enterPointerMode() {
        pointerMode = true
        heldDirs.clear()
        if (cursorPos.x == 0f && cursorPos.y == 0f) {
            val w = if (cursorView.width > 0) cursorView.width
                else resources.displayMetrics.widthPixels
            val h = if (cursorView.height > 0) cursorView.height
                else resources.displayMetrics.heightPixels
            cursorPos = PointerPolicy.Pos(w / 2f, h / 2f)
        }
        cursorView.setCursor(cursorPos.x, cursorPos.y)
        cursorView.visibility = View.VISIBLE
        cursorView.bringToFront()
        Toast.makeText(this, "Pointer: D-pad moves, OK taps, BACK exits", Toast.LENGTH_SHORT).show()
    }

    private fun exitPointerMode() {
        pointerMode = false
        heldDirs.clear()
        cursorView.visibility = View.GONE
        when {
            navPanel.visibility == View.VISIBLE ->
                navPanel.post { navPanel.getChildAt(0)?.requestFocus() }
            articlePanel.visibility == View.VISIBLE -> articlePanel.requestFocus()
            else -> focusList()
        }
    }

    private fun dispatchHover(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, x, y, 0)
        ev.source = InputDevice.SOURCE_MOUSE
        rootView.dispatchGenericMotionEvent(ev)
        ev.recycle()
    }

    private fun tapAtCursor() {
        val x = cursorPos.x; val y = cursorPos.y
        dispatchHover(x, y)
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        down.source = InputDevice.SOURCE_TOUCHSCREEN
        rootView.dispatchTouchEvent(down)
        down.recycle()
        cursorView.flash()
        mainHandler.postDelayed({
            val up = MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0,
            )
            up.source = InputDevice.SOURCE_TOUCHSCREEN
            rootView.dispatchTouchEvent(up)
            up.recycle()
        }, 70)
    }

    /** High-contrast cursor ring, readable from the sofa. Never
     *  consumes touches: pointer taps must reach the UI under it. */
    private inner class CursorView(context: Context) : View(context) {
        private var cx = 0f
        private var cy = 0f
        private var flashUntil = 0L
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = dp(3).toFloat(); color = C.yellow
        }
        private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = dp(6).toFloat()
            color = Color.argb(200, 0x11, 0x11, 0x1b)
        }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL; color = Color.WHITE
        }

        init { isFocusable = false; isClickable = false }

        fun setCursor(x: Float, y: Float) { cx = x; cy = y; invalidate() }
        fun flash() { flashUntil = SystemClock.uptimeMillis() + 180; invalidate() }

        override fun dispatchTouchEvent(ev: MotionEvent?): Boolean = false
        override fun dispatchGenericMotionEvent(ev: MotionEvent?): Boolean = false

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val r = dp(if (SystemClock.uptimeMillis() < flashUntil) 13 else 17).toFloat()
            canvas.drawCircle(cx, cy, r, outline)
            canvas.drawCircle(cx, cy, r, ring)
            val tick = dp(7).toFloat()
            canvas.drawLine(cx - r - tick, cy, cx - r + tick / 2, cy, ring)
            canvas.drawLine(cx + r - tick / 2, cy, cx + r + tick, cy, ring)
            canvas.drawLine(cx, cy - r - tick, cx, cy - r + tick / 2, ring)
            canvas.drawLine(cx, cy + r - tick / 2, cx, cy + r + tick, ring)
            canvas.drawCircle(cx, cy, dp(3).toFloat(), dot)
            if (SystemClock.uptimeMillis() < flashUntil) postInvalidateDelayed(60)
        }
    }

    private fun refresh() {
        if (refreshing) return
        refreshing = true
        progress.visibility = View.VISIBLE
        status.text = "Refreshing…"
        thread {
            try {
                val feeds = FeedEngine.parseOpml(FeedEngine.fetch(FeedEngine.OPML_URL))
                var n = 0; var done = 0
                for (feed in feeds) {
                    done++
                    runOnUiThread {
                        status.text = "Refreshing $done/${feeds.size} · ${feed.title}"
                    }
                    try {
                        FeedEngine.parseFeed(feed, FeedEngine.fetch(feed.xmlUrl)).forEach { store.upsert(it); n++ }
                    } catch (_: Exception) { /* one bad feed must not stop refresh */ }
                }
                val all = store.all()
                runOnUiThread {
                    refreshing = false; progress.visibility = View.GONE
                    articles = all; render()
                    status.text = "Refreshed · $n items from ${feeds.size} feeds"
                    if (isTv && articlePanel.visibility != View.VISIBLE &&
                        navPanel.visibility != View.VISIBLE &&
                        currentFocus !== searchBox && !pointerMode
                    ) focusList()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    refreshing = false; progress.visibility = View.GONE
                    status.text = "Refresh failed: ${e.message} · showing cached"
                    Toast.makeText(this@MainActivity, "Refresh failed", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun markAllRead() {
        val ids = visible().filter { !it.read }.map { it.id }
        store.markAllRead(ids); articles.forEach { if (it.id in ids) it.read = true }; render()
        Toast.makeText(this, "Marked ${ids.size} read", Toast.LENGTH_SHORT).show()
    }

    private fun closeArticle() {
        articlePanel.visibility = View.GONE
        current = null
        render(); focusList()
    }

    private fun stepArticle(delta: Int) {
        val items = visible()
        val idx = items.indexOfFirst { it.id == current?.id }
        if (idx < 0) return
        val next = idx + delta
        if (next !in items.indices) {
            Toast.makeText(
                this, if (delta > 0) "Last article" else "First article", Toast.LENGTH_SHORT,
            ).show()
            return
        }
        selectedPos = next
        openArticle(items[next])
    }

    private fun openArticle(a: Article) {
        current = a
        val idx = visible().indexOfFirst { it.id == a.id }
        if (idx >= 0) selectedPos = idx
        if (!a.read) { a.read = true; store.setRead(a.id, true) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(32))
        }
        // Compact weighted actions: every button fits the phone
        // width (no horizontal scroll, nothing cut off at the edge).
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun action(label: String, weight: Float = 1f, desc: String = label,
                   onClick: () -> Unit) =
            button(label, onClick).apply {
                tag = "articleAction"; contentDescription = desc
                minWidth = 0; minHeight = dp(48); textSize = 15f
                setPadding(dp(2), 0, dp(2), 0); isSingleLine = true
                layoutParams = LinearLayout.LayoutParams(0, dp(48), weight)
                    .apply { rightMargin = dp(4) }
            }
        actions.addView(action("←", 0.8f, "Back") { closeArticle() })
        actions.addView(action(if (a.starred) "★" else "☆", 0.8f, "Star") {
            a.starred = !a.starred; store.setStarred(a.id, a.starred); openArticle(a)
        })
        actions.addView(action("↗ Original", 1.7f, "Open original") {
            if (a.link.isNotBlank()) startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(a.link)))
        })
        actions.addView(action("⤴", 0.8f, "Share") {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, a.title)
                putExtra(Intent.EXTRA_TEXT, "${a.title}\n${a.link}")
            }, "Share article"))
        })
        actions.addView(action("A-", 0.8f, "Smaller font") {
            fontIndex = FontPolicy.clampIndex(fontIndex - 1); savePrefs(); openArticle(a)
        })
        actions.addView(action("A+", 0.8f, "Larger font") {
            fontIndex = FontPolicy.clampIndex(fontIndex + 1); savePrefs(); openArticle(a)
        })
        actions.addView(action("‹", 0.7f, "Previous article") { stepArticle(-1) })
        actions.addView(action("›", 0.7f, "Next article") { stepArticle(1) })
        col.addView(actions)
        val play = ArticleLinks.find(a.bodyHtml, "Play")
        val trailer = ArticleLinks.find(a.bodyHtml, "Trailer")
        if (play != null || trailer != null) {
            val watch = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0)
            }
            play?.let { url -> watch.addView(action("▶ Play", 1f) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }) }
            trailer?.let { url -> watch.addView(action("Trailer", 1f) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }) }
            col.addView(watch)
        }
        val secondary = listOf("Magnet", "IMDb", "TMDb", "EpGuides")
            .mapNotNull { label -> ArticleLinks.find(a.bodyHtml, label)?.let { label to it } }
        if (secondary.isNotEmpty()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0)
            }
            secondary.forEach { (label, url) ->
                row.addView(action(label, 1f) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) })
            }
            col.addView(row)
        }
        col.addView(TextView(this).apply {
            text = "${a.folder} · ${a.feedTitle}"; setTextColor(C.blue); textSize = 13f
            setPadding(0, dp(16), 0, dp(6))
        })
        col.addView(TextView(this).apply {
            text = a.title; setTextColor(C.text); textSize = 24f; setTypeface(null, Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            val when_ = if (a.published > 0) DateUtils.getRelativeTimeSpanString(a.published) else ""
            text = listOf(a.author, when_.toString()).filter { it.isNotBlank() }.joinToString(" · ")
            setTextColor(C.subtext); textSize = 13f; setPadding(0, dp(8), 0, dp(14))
        })
        // Hero image when the feed provides one outside the body.
        if (a.imageUrl.isNotBlank() && !a.bodyHtml.contains(a.imageUrl)) {
            val hero = ImageView(this).apply {
                // Hidden until a bitmap actually loads: a failed hero
                // must not leave a large empty placeholder block.
                visibility = View.GONE
                adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
                maxHeight = dp(320)
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { bottomMargin = dp(14) }
            }
            col.addView(hero); ImageLoader.into(hero, a.imageUrl, a.link)
        }
        col.addView(TextView(this).apply {
            val maxW = (resources.displayMetrics.widthPixels - dp(36)).coerceAtLeast(dp(200))
            text = Html.fromHtml(ArticleLinks.strip(a.bodyHtml), Html.FROM_HTML_MODE_COMPACT,
                ImageLoader.getter(this, a.link, maxW), null)
            setTextColor(C.text); textSize = FontPolicy.size(fontIndex); setLineSpacing(0f, 1.35f)
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
        })
        articlePanel.removeAllViews(); articlePanel.addView(col)
        articlePanel.visibility = View.VISIBLE; articlePanel.scrollTo(0, 0)
        articlePanel.bringToFront()
        if (pointerMode) cursorView.bringToFront()
        articlePanel.post { if (!pointerMode) articlePanel.requestFocus() }
    }

    inner class ArticleAdapter(var items: List<Article>) : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val a = items[p]
            val compact = layoutMode == "compact"
            val listMode = layoutMode == "list"
            val card = LinearLayout(this@MainActivity).apply {
                orientation = if (listMode) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                background = if (p == selectedPos) selectedCardBg() else rounded(C.surface)
                setPadding(dp(if (compact) 10 else 14), dp(if (compact) 7 else 12),
                    dp(if (compact) 10 else 14), dp(if (compact) 7 else 12))
                layoutParams = AbsListView.LayoutParams(-1, -2)
            }
            val wrap = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(if (compact) 2 else 5), 0, dp(if (compact) 2 else 5))
            }
            // Thumbnail/poster (not in compact). Card: full-width hero;
            // list: side thumb. Recycle-safe via ImageLoader tag check.
            if (!compact && a.imageUrl.isNotBlank()) {
                val iv = ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(C.mantle)
                    layoutParams = if (listMode)
                        LinearLayout.LayoutParams(dp(84), dp(84)).apply { rightMargin = dp(12) }
                    else LinearLayout.LayoutParams(-1, dp(LayoutPolicy.cardImageHeightDp)).apply { bottomMargin = dp(10) }
                }
                card.addView(iv); ImageLoader.into(iv, a.imageUrl, a.link)
            }
            val textCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                // Weight only in horizontal (list) cards: in a vertical
                // card weight applies to height and inflates the item.
                layoutParams = if (listMode) LinearLayout.LayoutParams(0, -2, 1f)
                    else LinearLayout.LayoutParams(-1, -2)
            }
            textCol.addView(TextView(this@MainActivity).apply {
                val when_ = if (a.published > 0) DateUtils.getRelativeTimeSpanString(a.published) else ""
                text = "${if (a.read) "" else "● "}${a.feedTitle} · $when_${if (a.starred) "  ★" else ""}"
                setTextColor(if (a.read) C.overlay else C.green); textSize = 12f
                isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            textCol.addView(TextView(this@MainActivity).apply {
                text = a.title; setTextColor(if (a.read) C.subtext else C.text)
                textSize = if (compact) 15f else 17f
                if (!a.read) setTypeface(null, Typeface.BOLD); setPadding(0, dp(4), 0, dp(4))
                maxLines = if (compact) 2 else 3
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            if (!compact) {
                val ex = FeedEngine.excerpt(a.bodyHtml)
                if (ex.isNotBlank()) textCol.addView(TextView(this@MainActivity).apply {
                    text = ex; setTextColor(C.subtext); textSize = 14f
                    maxLines = if (listMode) 2 else 3
                })
                val play = ArticleLinks.find(a.bodyHtml, "Play")
                val trailer = ArticleLinks.find(a.bodyHtml, "Trailer")
                if (play != null || trailer != null) {
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0)
                    }
                    fun chip(label: String, url: String) = TextView(this@MainActivity).apply {
                        text = label; setTextColor(C.base); textSize = 14f
                        setTypeface(null, Typeface.BOLD)
                        background = rounded(if (label.contains("Play")) C.green else C.mauve, 10)
                        setPadding(dp(14), dp(8), dp(14), dp(8))
                        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }
                        isFocusable = false
                        setOnClickListener {
                            selectedPos = p
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                    }
                    play?.let { row.addView(chip("▶ Play", it)) }
                    trailer?.let { row.addView(chip("Trailer", it)) }
                    textCol.addView(row)
                }
            }
            card.addView(textCol)
            wrap.addView(card); return wrap
        }
    }
}
