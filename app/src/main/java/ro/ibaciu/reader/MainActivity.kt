package ro.ibaciu.reader

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Html
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.*
import kotlin.concurrent.thread

// Catppuccin Mocha
object C {
    val base = Color.parseColor("#1E1E2E"); val mantle = Color.parseColor("#181825")
    val surface = Color.parseColor("#313244"); val overlay = Color.parseColor("#6C7086")
    val text = Color.parseColor("#CDD6F4"); val subtext = Color.parseColor("#A6ADC8")
    val mauve = Color.parseColor("#CBA6F7"); val blue = Color.parseColor("#89B4FA")
    val green = Color.parseColor("#A6E3A1"); val yellow = Color.parseColor("#F9E2AF")
}

class MainActivity : Activity() {
    private lateinit var store: Store
    private var articles: List<Article> = emptyList()
    private var filter: String = "unread"          // unread | all | starred | folder:X | feed:X
    private var query: String = ""
    private lateinit var list: ListView
    private lateinit var titleBar: TextView
    private lateinit var status: TextView
    private lateinit var navPanel: LinearLayout
    private lateinit var articlePanel: ScrollView
    private var current: Article? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        articles = store.all()
        setContentView(buildUi())
        render()
        list.post { list.requestFocus() }
        if (articles.isEmpty()) refresh() else status.text = "${articles.size} cached · tap ⟳ to refresh"
    }

    private val isTv: Boolean get() =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature("amazon.hardware.fire_tv") ||
            packageManager.hasSystemFeature("android.software.leanback")

    private fun focusableBg(bg: Int): android.graphics.drawable.StateListDrawable {
        val focused = GradientDrawable().apply {
            setColor(C.surface); cornerRadius = dp(14).toFloat()
            setStroke(dp(3), C.mauve)
        }
        return android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), rounded(bg))
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun rounded(bg: Int, radius: Int = 14): GradientDrawable =
        GradientDrawable().apply { setColor(bg); cornerRadius = dp(radius).toFloat() }

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(C.base) }
        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(C.mantle); setPadding(dp(8), dp(10), dp(8), dp(10))
        }
        top.addView(button("☰") { toggleNav() })
        titleBar = TextView(this).apply {
            text = "Unread"; setTextColor(C.text); textSize = 20f
            setTypeface(null, Typeface.BOLD); setPadding(dp(8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        top.addView(titleBar)
        top.addView(button("✓✓") { markAllRead() })
        top.addView(button("⟳") { refresh() })
        main.addView(top)

        val search = EditText(this).apply {
            hint = "Search articles"; setHintTextColor(C.overlay); setTextColor(C.text)
            background = rounded(C.surface, 12); setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(10), dp(12), dp(4)) }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { query = s?.toString() ?: ""; render() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        main.addView(search)

        status = TextView(this).apply {
            setTextColor(C.subtext); textSize = 12f; setPadding(dp(14), dp(4), dp(14), dp(4))
        }
        main.addView(status)

        list = ListView(this).apply {
            divider = null; selector = focusableBg(C.base); isFocusable = true; setPadding(dp(8), 0, dp(8), dp(12)); clipToPadding = false
            setOnItemClickListener { _, _, pos, _ -> openArticle(visible()[pos]) }
            setOnItemLongClickListener { _, _, pos, _ ->
                val a = visible()[pos]; a.starred = !a.starred; store.setStarred(a.id, a.starred)
                Toast.makeText(this@MainActivity, if (a.starred) "Starred" else "Unstarred", Toast.LENGTH_SHORT).show()
                render(); true
            }
        }
        main.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(main)

        navPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(C.mantle)
            visibility = View.GONE; setPadding(dp(16), dp(20), dp(16), dp(20))
            layoutParams = FrameLayout.LayoutParams(dp(300), -1, Gravity.START)
            elevation = dp(8).toFloat()
        }
        root.addView(navPanel)

        articlePanel = ScrollView(this).apply {
            setBackgroundColor(C.base); visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        root.addView(articlePanel)
        return root
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; setTextColor(C.text); background = focusableBg(C.surface)
        isFocusable = true; isFocusableInTouchMode = false
        minWidth = dp(48); minHeight = dp(48); setOnClickListener { onClick() }
    }

    private fun visible(): List<Article> {
        var v = when {
            filter == "unread" -> articles.filter { !it.read }
            filter == "starred" -> articles.filter { it.starred }
            filter.startsWith("folder:") -> articles.filter { it.folder == filter.drop(7) }
            filter.startsWith("feed:") -> articles.filter { it.feedTitle == filter.drop(5) }
            else -> articles
        }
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
        list.adapter = ArticleAdapter(items)
        val unread = articles.count { !it.read }
        status.text = "${items.size} shown · $unread unread · ${articles.size} total"
        buildNav()
    }

    private fun buildNav() {
        navPanel.removeAllViews()
        fun row(label: String, count: Int, f: String, bold: Boolean = false, indent: Int = 0) {
            val tv = TextView(this).apply {
                text = "$label   $count"; setTextColor(if (filter == f) C.mauve else C.text)
                textSize = 16f; setPadding(dp(8 + indent), dp(10), dp(8), dp(10))
                if (bold) setTypeface(null, Typeface.BOLD)
                isFocusable = true; background = focusableBg(C.mantle)
                setOnClickListener { filter = f; navPanel.visibility = View.GONE; render() }
            }
            navPanel.addView(tv)
        }
        row("● Unread", articles.count { !it.read }, "unread", true)
        row("All articles", articles.size, "all")
        row("★ Starred", articles.count { it.starred }, "starred")
        val scroll = ScrollView(this); val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        articles.groupBy { it.folder }.toSortedMap().forEach { (folder, arts) ->
            inner.addView(TextView(this).apply {
                text = "$folder   ${arts.count { !it.read }}"
                setTextColor(if (filter == "folder:$folder") C.mauve else C.blue)
                textSize = 15f; setTypeface(null, Typeface.BOLD); setPadding(dp(8), dp(16), dp(8), dp(6))
                setOnClickListener { filter = "folder:$folder"; navPanel.visibility = View.GONE; render() }
            })
            arts.groupBy { it.feedTitle }.toSortedMap().forEach { (feed, fa) ->
                inner.addView(TextView(this).apply {
                    text = "$feed   ${fa.count { !it.read }}"
                    setTextColor(if (filter == "feed:$feed") C.mauve else C.subtext)
                    textSize = 14f; setPadding(dp(24), dp(8), dp(8), dp(8))
                    isFocusable = true; background = focusableBg(C.mantle)
                    setOnClickListener { filter = "feed:$feed"; navPanel.visibility = View.GONE; render() }
                })
            }
        }
        scroll.addView(inner); navPanel.addView(scroll)
    }

    private fun toggleNav() {
        navPanel.visibility = if (navPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        if (navPanel.visibility == View.VISIBLE) navPanel.post { navPanel.getChildAt(0)?.requestFocus() }
        else list.requestFocus()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MENU -> { toggleNav(); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (articlePanel.visibility != View.VISIBLE) { refresh(); return true }
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN ->
                if (articlePanel.visibility == View.VISIBLE) { articlePanel.smoothScrollBy(0, dp(400)); return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP ->
                if (articlePanel.visibility == View.VISIBLE) { articlePanel.smoothScrollBy(0, -dp(400)); return true }
            KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_BOOKMARK -> {
                current?.let { it.starred = !it.starred; store.setStarred(it.id, it.starred)
                    Toast.makeText(this, if (it.starred) "Starred" else "Unstarred", Toast.LENGTH_SHORT).show() }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun refresh() {
        status.text = "Refreshing…"
        thread {
            try {
                val feeds = FeedEngine.parseOpml(FeedEngine.fetch(FeedEngine.OPML_URL))
                var n = 0
                for (feed in feeds) {
                    try {
                        FeedEngine.parseFeed(feed, FeedEngine.fetch(feed.xmlUrl)).forEach { store.upsert(it); n++ }
                    } catch (_: Exception) { /* one bad feed must not stop refresh */ }
                }
                val all = store.all()
                runOnUiThread { articles = all; render(); status.text = "Refreshed · $n items from ${feeds.size} feeds" }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Refresh failed: ${e.message}" }
            }
        }
    }

    private fun markAllRead() {
        val ids = visible().filter { !it.read }.map { it.id }
        store.markAllRead(ids); articles.forEach { if (it.id in ids) it.read = true }; render()
        Toast.makeText(this, "Marked ${ids.size} read", Toast.LENGTH_SHORT).show()
    }

    private fun openArticle(a: Article) {
        current = a
        if (!a.read) { a.read = true; store.setRead(a.id, true) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(32))
        }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(button("← Back") { articlePanel.visibility = View.GONE; render() })
        actions.addView(button(if (a.starred) "★" else "☆") {
            a.starred = !a.starred; store.setStarred(a.id, a.starred); openArticle(a)
        })
        actions.addView(button("Open original") {
            if (a.link.isNotBlank()) startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(a.link)))
        })
        col.addView(actions)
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
        col.addView(TextView(this).apply {
            text = Html.fromHtml(a.bodyHtml, Html.FROM_HTML_MODE_COMPACT)
            setTextColor(C.text); textSize = 17f; setLineSpacing(0f, 1.35f)
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
        })
        articlePanel.removeAllViews(); articlePanel.addView(col)
        articlePanel.visibility = View.VISIBLE; articlePanel.scrollTo(0, 0)
    }

    override fun onBackPressed() {
        when {
            articlePanel.visibility == View.VISIBLE -> { articlePanel.visibility = View.GONE; render() }
            navPanel.visibility == View.VISIBLE -> navPanel.visibility = View.GONE
            else -> super.onBackPressed()
        }
    }

    inner class ArticleAdapter(val items: List<Article>) : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val a = items[p]
            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; background = rounded(C.surface)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = AbsListView.LayoutParams(-1, -2).apply { }
            }
            val wrap = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; setPadding(0, dp(5), 0, dp(5))
            }
            card.addView(TextView(this@MainActivity).apply {
                val when_ = if (a.published > 0) DateUtils.getRelativeTimeSpanString(a.published) else ""
                text = "${if (a.read) "" else "● "}${a.feedTitle} · $when_${if (a.starred) "  ★" else ""}"
                setTextColor(if (a.read) C.overlay else C.green); textSize = 12f
            })
            card.addView(TextView(this@MainActivity).apply {
                text = a.title; setTextColor(if (a.read) C.subtext else C.text); textSize = 17f
                if (!a.read) setTypeface(null, Typeface.BOLD); setPadding(0, dp(4), 0, dp(4))
            })
            val ex = FeedEngine.excerpt(a.bodyHtml)
            if (ex.isNotBlank()) card.addView(TextView(this@MainActivity).apply {
                text = ex; setTextColor(C.subtext); textSize = 14f; maxLines = 3
            })
            wrap.addView(card); return wrap
        }
    }
}
