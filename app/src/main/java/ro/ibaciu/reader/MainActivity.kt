package ro.ibaciu.reader

import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.speech.tts.TextToSpeech
import java.util.Locale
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
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.graphics.Bitmap
import android.provider.MediaStore
import android.content.ContentValues
import android.view.ScaleGestureDetector
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

// Theme palette (mutable; ThemePolicy.apply swaps values, UI rebuilt).
object C {
    var base = 0; var mantle = 0; var surface = 0; var surfaceHi = 0
    var overlay = 0; var text = 0; var subtext = 0
    var mauve = 0; var blue = 0; var green = 0; var yellow = 0
    init { ThemePolicy.apply("catppuccin") }
}

/** Themes, same names as the web reader/player. Global sticky. */
object ThemePolicy {
    val names = listOf("catppuccin", "midnight", "slate", "light")
    fun normalize(v: String?) = if (v in names) v!! else "catppuccin"
    fun next(v: String) = names[(names.indexOf(normalize(v)) + 1) % names.size]
    fun label(v: String) = when (normalize(v)) {
        "midnight" -> "Midnight OLED"; "slate" -> "Slate"; "light" -> "Light"
        else -> "Catppuccin Mocha"
    }
    val labels get() = names.map { label(it) }
    fun indexOf(v: String) = names.indexOf(normalize(v))
    fun at(index: Int) = names[index.coerceIn(0, names.lastIndex)]
    fun apply(name: String) {
        // base, mantle, surface, surfaceHi, overlay, text, subtext,
        // mauve, blue, green, yellow
        val hex = when (normalize(name)) {
            "midnight" -> listOf("#000000","#050505","#121212","#1E1E1E","#5A5A5A",
                "#EDEDED","#A8A8A8","#CBA6F7","#89B4FA","#A6E3A1","#F9E2AF")
            "slate" -> listOf("#0F172A","#0B1120","#1E293B","#334155","#64748B",
                "#E2E8F0","#94A3B8","#C4B5FD","#7DD3FC","#86EFAC","#FDE68A")
            "light" -> listOf("#EFF1F5","#E6E9EF","#FFFFFF","#DCE0E8","#9CA0B0",
                "#4C4F69","#6C6F85","#8839EF","#1E66F5","#40A02B","#DF8E1D")
            else -> listOf("#1E1E2E","#181825","#313244","#45475A","#6C7086",
                "#CDD6F4","#A6ADC8","#CBA6F7","#89B4FA","#A6E3A1","#F9E2AF")
        }.map { Color.parseColor(it) }
        C.base = hex[0]; C.mantle = hex[1]; C.surface = hex[2]; C.surfaceHi = hex[3]
        C.overlay = hex[4]; C.text = hex[5]; C.subtext = hex[6]; C.mauve = hex[7]
        C.blue = hex[8]; C.green = hex[9]; C.yellow = hex[10]
    }
}

/** Pure tranche-2 policies: grouping, magazine columns, background
 *  interval, TTS speed. */
object GroupPolicy {
    val modes = listOf("none", "feed", "date")
    fun normalize(v: String?) = if (v in modes) v!! else "none"
    fun next(v: String) = modes[(modes.indexOf(normalize(v)) + 1) % modes.size]
    fun label(v: String) = when (normalize(v)) {
        "feed" -> "by feed"; "date" -> "by date"; else -> "none"
    }
    val labels = listOf("None", "By feed", "By date")
    fun indexOf(v: String) = modes.indexOf(normalize(v))
    fun at(index: Int) = modes[index.coerceIn(0, modes.lastIndex)]
    /** Date bucket relative to local midnight of [now]. */
    fun dateBucket(published: Long, now: Long, dayStart: Long): String = when {
        published >= dayStart -> "Today"
        published >= dayStart - 86_400_000L -> "Yesterday"
        else -> "Earlier"
    }
}
object MagazinePolicy {
    fun columns(widthDp: Int, isTv: Boolean): Int = when {
        widthDp >= 1100 -> 4
        widthDp >= 800 -> 3
        else -> 2
    }
    const val heroImageHeightDp = 200
    const val cellImageHeightDp = 110
}
object BgPolicy {
    val hours = listOf(0, 1, 3, 6)
    fun normalize(h: Int) = if (h in hours) h else 0
    fun next(h: Int) = hours[(hours.indexOf(normalize(h)) + 1) % hours.size]
    fun label(h: Int) = if (normalize(h) == 0) "off" else "every ${normalize(h)}h"
    val labels = listOf("Off", "Every 1h", "Every 3h", "Every 6h")
    fun indexOf(h: Int) = hours.indexOf(normalize(h))
    fun at(index: Int) = hours[index.coerceIn(0, hours.lastIndex)]
}
object TtsPolicy {
    val speeds = listOf(0.75f, 1f, 1.25f, 1.5f)
    fun clampIndex(i: Int) = i.coerceIn(0, speeds.lastIndex)
    fun speed(i: Int) = speeds[clampIndex(i)]
    fun label(i: Int) = "${speed(i)}x"
    val labels get() = speeds.indices.map { label(it) }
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
    val layouts = listOf("card", "list", "compact", "magazine")
    /** List is the default layout (fresh installs, unknown values,
     *  and the one-time migration of the old Card default). */
    const val defaultLayout = "list"
    fun normalize(v: String?) = if (v in layouts) v!! else defaultLayout
    fun next(v: String) = layouts[(layouts.indexOf(normalize(v)) + 1) % layouts.size]
    fun label(v: String) = normalize(v).replaceFirstChar { it.uppercase() }
    /** Drop-down (Spinner) mapping: position <-> layout value. */
    fun indexOf(v: String) = layouts.indexOf(normalize(v))
    fun at(index: Int) = layouts[index.coerceIn(0, layouts.lastIndex)]
    val labels get() = layouts.map { label(it) }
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
    val labels get() = sizes.map { "${it.toInt()}sp" }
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
    private val buttonImg = Regex(
        """<img[^>]+src=["'][^"']*/feeds/buttons/[^"']*["'][^>]*>""",
        RegexOption.IGNORE_CASE)
    private val altAttr = Regex("""alt=["']([^"']*)["']""", RegexOption.IGNORE_CASE)
    /** Visible text label, or — for generated PNG buttons, whose
     *  label lives only in the img alt — that alt text. Guarded by
     *  the feeds/buttons/ src so an article image whose alt happens
     *  to read "Play" is never claimed or stripped. */
    fun labelOf(inner: String): String {
        val text = normalize(inner)
        if (text.isNotEmpty()) return text
        val img = buttonImg.find(inner)?.value ?: return ""
        return normalize(altAttr.find(img)?.groupValues?.get(1) ?: "")
    }
    fun find(html: String, label: String): String? =
        anchor.findAll(html).firstOrNull {
            labelOf(it.groupValues[2]).equals(label, ignoreCase = true)
        }?.groupValues?.get(1)?.replace("&amp;", "&")
    fun strip(html: String): String {
        var out = anchor.replace(html) { m ->
            if (labels.any { labelOf(m.groupValues[2]).equals(it, true) }) "" else m.value
        }
        // Drop wrappers left empty by stripping (button rows).
        out = out.replace(Regex("""<(p|div)[^>]*>\s*(<br\s*/?>)?\s*</\1>""",
            RegexOption.IGNORE_CASE), "")
        return out
    }
    private val imgTag = Regex("""<img[^>]+>""", RegexOption.IGNORE_CASE)
    private val srcAttr = Regex("""src=["']([^"']*)["']""", RegexOption.IGNORE_CASE)
    private fun fileName(url: String) =
        url.replace("&amp;", "&").substringBefore('?').substringAfterLast('/')
    /** Remove the poster image from a streaming body: the article
     *  view shows it once as the hero above the coloured buttons
     *  (Inoreader order), so the in-body copy — often wrapped in the
     *  Play anchor, and possibly a different TMDb size (w342 body
     *  vs w500 thumbnail, same file name) — must not duplicate it.
     *  Generated PNG buttons are never claimed as the poster. */
    fun stripPoster(html: String, imageUrl: String): String {
        if (imageUrl.isBlank()) return html
        val target = imgTag.findAll(html).firstOrNull { m ->
            val src = srcAttr.find(m.value)?.groupValues?.get(1) ?: ""
            src.isNotBlank() && "/feeds/buttons/" !in src &&
                (src.replace("&amp;", "&") == imageUrl.replace("&amp;", "&") ||
                    fileName(src) == fileName(imageUrl))
        }?.value ?: return html
        var out = anchor.replace(html) { m ->
            if (target in m.groupValues[2]) "" else m.value
        }
        if (out == html) out = html.replace(target, "")
        out = out.replace(Regex("""<(p|div)[^>]*>\s*(<br\s*/?>)?\s*</\1>""",
            RegexOption.IGNORE_CASE), "")
        return out
    }
}

/** Coloured action buttons exactly as generated into the feeds and
 *  seen in Inoreader: Play/Trailer large under the poster, the rest
 *  smaller under them, all pastel with dark text in every theme. */
object ActionButtonPolicy {
    fun colorHex(label: String): String = when (label) {
        "Play" -> "#A6E3A1"
        "Trailer" -> "#CBA6F7"
        "Magnet" -> "#FAB387"
        "IMDb" -> "#F9E2AF"
        "TMDb" -> "#89B4FA"
        "EpGuides" -> "#94E2D5"
        else -> "#CDD6F4"
    }
    const val textHex = "#1E1E2E"
    fun isPrimary(label: String) = label == "Play" || label == "Trailer"
    /** Display label: Play keeps its ▶, as in the feed buttons. */
    fun displayLabel(label: String) = if (label == "Play") "▶ Play" else label
}

/** Pure drop-down mappings for Options: every value setting is a
 *  Spinner showing its current value (no tap-to-cycle), applying
 *  immediately and staying sticky/global. */
object OptionsPolicy {
    val boolLabels = listOf("Off", "On")
    fun boolIndex(v: Boolean) = if (v) 1 else 0
    fun boolAt(index: Int) = index.coerceIn(0, 1) == 1
    val sortLabels = listOf("Newest first", "Oldest first")
    fun sortIndex(newest: Boolean) = if (newest) 0 else 1
    fun sortAt(index: Int) = index.coerceIn(0, 1) == 0
    val widgetLabels = listOf("Unread only", "All articles")
    fun widgetIndex(unreadOnly: Boolean) = if (unreadOnly) 0 else 1
    fun widgetAt(index: Int) = index.coerceIn(0, 1) == 0
    // Row layout bounds: label and value share the row by weight so a
    // long value ("Catppuccin Mocha", a folder name) can never crush
    // the label to one character wide; both ellipsize inside bounds.
    const val labelWeight = 0.9f
    const val spinnerWeight = 1.3f
    const val labelMaxLines = 2
    const val closeLabel = "✕  Close"
    // Options stays open until Close (or BACK/outside tap): picking a
    // value or an action never dismisses it; theme rebuild reopens it.
    const val keepOpenUntilClose = true
}

/** Article top actions: large icon+label buttons, wrapped over
 *  multiple rows on phones instead of one crammed 48dp row. Wide
 *  screens (Fire TV) keep one row of the same large buttons. */
object ArticleToolbarPolicy {
    const val buttonHeightDp = 64
    const val libraryHeightDp = 56
    const val textSizeSp = 16f
    fun columns(widthDp: Int): Int = if (widthDp >= 900) 10 else 5
    fun rows(count: Int, widthDp: Int): Int =
        (count + columns(widthDp) - 1) / columns(widthDp)
}

/** Pure BACK layering: one BACK does exactly one thing, topmost
 *  layer first, and BACK never exits the app. Sidebar closed
 *  (root list or article open): BACK shows the feed sidebar —
 *  over an article, the article underneath stays open. Sidebar
 *  open: BACK collapses only the sidebar, the article/list
 *  underneath is untouched (no exiting a feed item and collapsing
 *  the sidebar at the same time, no "BACK again to exit"). */
object BackPolicy {
    fun next(state: String): String = when (state) {
        "image" -> "closeImage"
        "pointer" -> "exitPointer"
        "nav" -> "closeNav"
        "search" -> "clearSearch"
        else -> "openNav"
    }
}

/** One list row: a collapsible group header, a single article, or a
 *  magazine row of 1 (hero) to 4 articles side by side. */
sealed class Row {
    data class Header(val key: String, val title: String, val unread: Int,
                      val collapsed: Boolean) : Row()
    data class Single(val article: Article) : Row()
    data class Magazine(val articles: List<Article>, val hero: Boolean) : Row()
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
    private var layoutMode = LayoutPolicy.defaultLayout
    private var layoutSpinner: Spinner? = null
    private var unreadOnly = false
    private var sortNewest = true
    private var fontIndex = 2
    private var groupMode = "none"
    private var scrollMarksRead = false
    private var themeName = "catppuccin"
    private var bgHours = 0
    private var bgUnmeteredOnly = false
    private var ttsSpeedIndex = 1
    private val collapsedGroups = mutableSetOf<String>()
    private var selectedCol = 0
    private var undoSnapshot: Map<String, Triple<Boolean, Boolean, Boolean>>? = null
    // Tranche 3 library state (loaded from Store, refreshed on render paths).
    private var tagsByGuid: Map<String, Set<String>> = emptyMap()
    private var savedSearchList: List<SavedSearch> = emptyList()
    private var highlightList: List<Highlight> = emptyList()
    private var ruleList: List<Rule> = emptyList()
    private var feedList: List<Feed> = emptyList()
    private var cacheCapMb = 16
    private lateinit var imagePanel: FrameLayout
    private var imageUrlShown: String = ""
    private var bodyTextView: TextView? = null
    private lateinit var undoBar: LinearLayout
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsSpeaking = false
    private var refreshing = false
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
        // One-time migration: List becomes the default layout, so a
        // stored Card from the old default becomes List on first run
        // after this update. Afterwards the chosen layout is sticky.
        layoutMode = if (prefs.getBoolean("layoutListDefault", false))
            LayoutPolicy.normalize(prefs.getString("layout", LayoutPolicy.defaultLayout))
        else {
            prefs.edit().putString("layout", LayoutPolicy.defaultLayout)
                .putBoolean("layoutListDefault", true).apply()
            LayoutPolicy.defaultLayout
        }
        unreadOnly = prefs.getBoolean("unreadOnly", false)
        sortNewest = prefs.getBoolean("sortNewest", true)
        fontIndex = FontPolicy.clampIndex(prefs.getInt("fontIndex", 2))
        groupMode = GroupPolicy.normalize(prefs.getString("group", "none"))
        scrollMarksRead = prefs.getBoolean("scrollMarksRead", false)
        themeName = ThemePolicy.normalize(prefs.getString("theme", "catppuccin"))
        ThemePolicy.apply(themeName)
        bgHours = BgPolicy.normalize(prefs.getInt("bgHours", 0))
        bgUnmeteredOnly = prefs.getBoolean("bgUnmetered", false)
        ttsSpeedIndex = TtsPolicy.clampIndex(prefs.getInt("ttsSpeed", 1))
        collapsedGroups.addAll(prefs.getStringSet("collapsed", emptySet()) ?: emptySet())
        cacheCapMb = prefs.getInt("cacheCapMb", 16)
        ImageLoader.setCacheCapMb(cacheCapMb)
        reloadLibrary()
        BgRefresh.schedule(this)
        articles = store.all()
        handleOpenIntent(intent)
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
        topButtons.clear()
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
        val searchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        searchBox.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            .apply { setMargins(dp(12), dp(10), dp(4), dp(4)) }
        searchRow.addView(searchBox)
        searchRow.addView(button("💾") { saveCurrentSearch() }.apply {
            contentDescription = "Save search"
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(48))
                .apply { setMargins(0, dp(10), dp(12), dp(4)) }
        })
        main.addView(searchRow)

        status = TextView(this).apply {
            setTextColor(C.subtext); textSize = 12f; setPadding(dp(14), dp(4), dp(4), dp(4))
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        // Layout drop-down beside the status line: always visible,
        // shows the current layout, applies immediately on select.
        val spinner = Spinner(this).apply {
            contentDescription = "Layout"
            isFocusable = true; isFocusableInTouchMode = false
            background = focusableBg(C.surface)
            layoutParams = LinearLayout.LayoutParams(dp(118), dp(44))
                .apply { setMargins(0, dp(2), dp(12), dp(2)) }
            adapter = object : ArrayAdapter<String>(
                this@MainActivity, android.R.layout.simple_spinner_item,
                LayoutPolicy.labels) {
                override fun getView(pos: Int, convert: View?, parent: ViewGroup): View =
                    (super.getView(pos, convert, parent) as TextView).apply {
                        setTextColor(C.text); textSize = 14f
                        setPadding(dp(12), 0, dp(4), 0)
                    }
                override fun getDropDownView(
                    pos: Int, convert: View?, parent: ViewGroup,
                ): View = (super.getDropDownView(pos, convert, parent) as TextView).apply {
                    setTextColor(C.text); setBackgroundColor(C.surface)
                    textSize = 16f; setPadding(dp(14), dp(12), dp(14), dp(12))
                }
            }
            // Qualified: ViewGroup.getLayoutMode() (Int) would
            // otherwise shadow the activity's layoutMode field.
            setSelection(LayoutPolicy.indexOf(this@MainActivity.layoutMode))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?, view: View?, pos: Int, id: Long,
                ) {
                    val chosen = LayoutPolicy.at(pos)
                    // Programmatic sync fires this too; only a real
                    // change re-renders.
                    if (chosen != this@MainActivity.layoutMode) applyLayout(chosen)
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        layoutSpinner = spinner
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        statusRow.addView(status); statusRow.addView(spinner)
        main.addView(statusRow)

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
                selectedPos = pos; selectedCol = 0; openSelected()
            }
            setOnItemLongClickListener { _, _, pos, _ ->
                selectedPos = pos
                articleAtRow(pos)?.let { showArticleMenu(it) }
                true
            }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                private var lastFirst = 0
                override fun onScrollStateChanged(v: AbsListView?, state: Int) {}
                override fun onScroll(v: AbsListView?, first: Int, count: Int, total: Int) {
                    if (scrollMarksRead && first > lastFirst && count > 0)
                        markScrolledPast(first)
                    lastFirst = first
                }
            })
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
                                val a = articleAtRow(pos)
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
        imagePanel = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK); visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        root.addView(imagePanel)

        // Nav above the article so MENU works from inside an article.
        navPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(C.mantle)
            visibility = View.GONE; setPadding(dp(16), dp(20), dp(16), dp(20))
            layoutParams = FrameLayout.LayoutParams(dp(300), -1, Gravity.START)
            elevation = dp(8).toFloat()
        }
        root.addView(navPanel)

        undoBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(C.surfaceHi, 12); visibility = View.GONE
            setPadding(dp(16), dp(6), dp(8), dp(6)); elevation = dp(10).toFloat()
            layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                .apply { bottomMargin = dp(20) }
        }
        root.addView(undoBar)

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
            filter == "unread" -> articles.filter { !it.read && !it.muted }
            filter == "starred" -> articles.filter { it.starred }
            filter == "muted" -> articles.filter { it.muted }
            filter == "highlights" -> articles.filter { a ->
                highlightList.any { it.guid == a.id } }
            filter.startsWith("folder:") -> articles.filter { it.folder == filter.drop(7) }
            filter.startsWith("feed:") -> articles.filter { it.feedTitle == filter.drop(5) }
            filter.startsWith("tag:") -> articles.filter {
                filter.drop(4) in (tagsByGuid[it.id] ?: emptySet()) }
            filter.startsWith("saved:") -> {
                val saved = savedSearchList.firstOrNull { it.name == filter.drop(6) }
                if (saved == null) articles else articles.filter { a ->
                    LibraryPolicy.inScope(saved.scope, a.read, a.starred, a.folder,
                        a.feedTitle, tagsByGuid[a.id] ?: emptySet()) &&
                    (a.title.contains(saved.query, true) ||
                        a.feedTitle.contains(saved.query, true) ||
                        FeedEngine.excerpt(a.bodyHtml, 500).contains(saved.query, true))
                }
            }
            else -> articles
        }
        if (filter != "muted" && filter != "all") v = v.filter { !it.muted || filter == "starred" }
        if (unreadOnly) v = v.filter { !it.read }
        v = if (sortNewest) v.sortedByDescending { it.published }
            else v.sortedBy { it.published }
        if (query.isNotBlank()) v = v.filter {
            it.title.contains(query, true) || it.feedTitle.contains(query, true) ||
                FeedEngine.excerpt(it.bodyHtml, 500).contains(query, true)
        }
        return v
    }

    /** Display rows for the current filter/layout/grouping. Magazine
     *  chunks within each group: hero first, then column rows. */
    private fun rows(): List<Row> {
        val items = visible()
        val groups: List<Pair<String, List<Article>>> = when (groupMode) {
            "feed" -> items.groupBy { it.feedTitle }.entries
                .sortedByDescending { e -> e.value.maxOf { it.published } }
                .map { it.key to it.value }
            "date" -> {
                val cal = java.util.Calendar.getInstance()
                cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
                cal.set(java.util.Calendar.MINUTE, 0)
                cal.set(java.util.Calendar.SECOND, 0)
                cal.set(java.util.Calendar.MILLISECOND, 0)
                val dayStart = cal.timeInMillis; val now = System.currentTimeMillis()
                val order = listOf("Today", "Yesterday", "Earlier")
                items.groupBy { GroupPolicy.dateBucket(it.published, now, dayStart) }
                    .entries.sortedBy { order.indexOf(it.key) }.map { it.key to it.value }
            }
            else -> listOf("" to items)
        }
        val out = mutableListOf<Row>()
        val cols = MagazinePolicy.columns(
            resources.configuration.screenWidthDp, isTv)
        for ((key, arts) in groups) {
            if (arts.isEmpty()) continue
            val collapsed = groupMode != "none" && key in collapsedGroups
            if (groupMode != "none") out += Row.Header(
                key, key, arts.count { !it.read }, collapsed)
            if (collapsed) continue
            if (layoutMode == "magazine") {
                out += Row.Magazine(listOf(arts.first()), hero = true)
                arts.drop(1).chunked(cols).forEach { out += Row.Magazine(it, hero = false) }
            } else arts.forEach { out += Row.Single(it) }
        }
        return out
    }

    private fun articleAtRow(pos: Int): Article? = when (val r = rows().getOrNull(pos)) {
        is Row.Single -> r.article
        is Row.Magazine -> r.articles.getOrNull(selectedCol) ?: r.articles.firstOrNull()
        else -> null
    }

    private fun render() {
        titleBar.text = when {
            filter == "unread" -> "Unread"; filter == "all" -> "All articles"
            filter == "starred" -> "Starred"
            filter == "muted" -> "Muted"
            filter == "highlights" -> "Highlights"
            filter.startsWith("folder:") -> filter.drop(7)
            filter.startsWith("feed:") -> filter.drop(5)
            filter.startsWith("tag:") -> "#${filter.drop(4)}"
            filter.startsWith("saved:") -> "🔎 ${filter.drop(6)}"
            else -> "Reader"
        }
        val items = visible()
        val displayRows = rows()
        selectedPos = SelectionPolicy.clamp(selectedPos, displayRows.size)
        // Reuse one adapter: replacing it on every render reset the
        // ListView selection/scroll, another reason D-pad position
        // appeared lost.
        adapter.rows = displayRows
        adapter.notifyDataSetChanged()
        if (displayRows.isNotEmpty()) {
            list.setItemChecked(selectedPos, true)
            list.setSelection(selectedPos)
        }
        val unread = articles.count { !it.read && !it.muted }
        if (!refreshing) status.text =
            "${items.size} shown · $unread unread · ${LayoutPolicy.label(layoutMode)}" +
            (if (unreadOnly) " · unread only" else "") +
            (if (sortNewest) " · newest" else " · oldest") +
            if (displayRows.isNotEmpty()) " · ${selectedPos + 1}/${displayRows.size}" else ""
        emptyView.text = when {
            articles.isEmpty() -> "No cached articles yet.\nPull down or tap ⟳ to refresh."
            query.isNotBlank() -> "No matches for \"$query\"."
            unreadOnly -> "All caught up — no unread articles here."
            else -> "No articles here. Pull down or tap ⟳ to refresh."
        }
        list.post { refreshSelectionHighlight() }
        buildNav()
    }

    /** Paint the selection ring on the visible cards/headers/cells. */
    private fun refreshSelectionHighlight() {
        val displayRows = adapter.rows
        for (i in 0 until list.childCount) {
            val wrap = list.getChildAt(i) as? LinearLayout ?: continue
            val pos = list.firstVisiblePosition + i
            val row = displayRows.getOrNull(pos)
            if (row is Row.Magazine) {
                val inner = wrap.getChildAt(0) as? LinearLayout ?: continue
                for (c in 0 until inner.childCount) {
                    val cell = inner.getChildAt(c)
                    cell.background = if (pos == selectedPos &&
                        c == selectedCol.coerceAtMost(row.articles.lastIndex))
                        selectedCardBg() else rounded(C.surface)
                }
            } else {
                val card = wrap.getChildAt(0) ?: continue
                card.background = when {
                    pos == selectedPos -> selectedCardBg()
                    row is Row.Header -> rounded(C.mantle)
                    else -> rounded(C.surface)
                }
            }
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
        val displayRows = rows()
        if (displayRows.isEmpty()) return
        selectedPos = SelectionPolicy.move(selectedPos, delta, displayRows.size)
        selectedCol = 0
        list.requestFocus()
        list.setItemChecked(selectedPos, true)
        list.setSelection(selectedPos)
        list.smoothScrollToPosition(selectedPos)
        val label = when (val r = displayRows[selectedPos]) {
            is Row.Header -> r.title
            is Row.Single -> r.article.feedTitle
            is Row.Magazine -> r.articles.firstOrNull()?.feedTitle ?: ""
        }
        status.text = "${selectedPos + 1}/${displayRows.size} · $label"
        list.post { refreshSelectionHighlight() }
    }

    private fun openSelected() {
        val displayRows = rows()
        if (displayRows.isEmpty()) return
        selectedPos = SelectionPolicy.clamp(selectedPos, displayRows.size)
        when (val r = displayRows[selectedPos]) {
            is Row.Header -> toggleGroup(r.key)
            else -> articleAtRow(selectedPos)?.let { openArticle(it) }
        }
    }

    private fun toggleGroup(key: String) {
        if (key in collapsedGroups) collapsedGroups.remove(key)
        else collapsedGroups.add(key)
        prefs.edit().putStringSet("collapsed", collapsedGroups.toSet()).apply()
        render(); focusList()
    }

    /** Apply a layout chosen in the drop-down / Options: sticky
     *  globally across feeds, drop-down kept in sync. */
    private fun applyLayout(mode: String) {
        layoutMode = LayoutPolicy.normalize(mode)
        savePrefs()
        layoutSpinner?.let {
            if (it.selectedItemPosition != LayoutPolicy.indexOf(layoutMode))
                it.setSelection(LayoutPolicy.indexOf(layoutMode))
        }
        selectedPos = 0; selectedCol = 0; render()
    }

    private fun savePrefs() {
        prefs.edit().putString("layout", layoutMode)
            .putBoolean("unreadOnly", unreadOnly)
            .putBoolean("sortNewest", sortNewest)
            .putInt("fontIndex", fontIndex)
            .putString("group", groupMode)
            .putBoolean("scrollMarksRead", scrollMarksRead)
            .putString("theme", themeName)
            .putInt("bgHours", bgHours)
            .putBoolean("bgUnmetered", bgUnmeteredOnly)
            .putInt("ttsSpeed", ttsSpeedIndex).apply()
    }

    /** Snapshot read/starred for [targets], show Undo for 5s. Undo
     *  restores the exact previous set, not just the last item. */
    private fun offerUndo(label: String, targets: List<Article>) {
        if (targets.isEmpty()) return
        val fresh = targets.associate { it.id to Triple(it.read, it.starred, it.muted) }
        // Merge into a still-visible snapshot so scroll-marking in
        // steps undoes the whole run, earliest state winning.
        undoSnapshot = if (undoBar.visibility == View.VISIBLE && undoSnapshot != null)
            fresh + undoSnapshot!! else fresh
        undoBar.removeAllViews()
        undoBar.addView(TextView(this).apply {
            text = label; setTextColor(C.text); textSize = 14f
        })
        undoBar.addView(button("Undo") {
            val snap = undoSnapshot ?: return@button
            articles.forEach { a -> snap[a.id]?.let { (r, st, m) ->
                a.read = r; a.starred = st; a.muted = m } }
            store.setStates(snap)
            undoSnapshot = null; undoBar.visibility = View.GONE
            render()
            Toast.makeText(this, "Undone", Toast.LENGTH_SHORT).show()
        }.apply { layoutParams = LinearLayout.LayoutParams(-2, dp(44)) })
        undoBar.visibility = View.VISIBLE
        undoBar.bringToFront()
        if (pointerMode) cursorView.bringToFront()
        mainHandler.postDelayed({
            if (undoBar.visibility == View.VISIBLE) {
                undoBar.visibility = View.GONE; undoSnapshot = null
            }
        }, 5000)
    }

    /** Options: grouped icon rows; every value setting is a
     *  drop-down showing its current value and applying at once
     *  (global/sticky), actions keep a › affordance. No setting
     *  tap-to-cycles any more. */
    private fun showOptions() {
        val notify = prefs.getStringSet("notifyFolders", emptySet()) ?: emptySet()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.base); setPadding(dp(16), dp(8), dp(16), dp(16))
        }
        lateinit var dialog: AlertDialog
        fun section(label: String) {
            col.addView(TextView(this).apply {
                text = label.uppercase(); setTextColor(C.blue); textSize = 13f
                setTypeface(null, Typeface.BOLD); setPadding(dp(4), dp(18), 0, dp(8))
            })
        }
        fun iconView(icon: String) = TextView(this).apply {
            text = icon; setTextColor(C.mauve); textSize = 20f
            gravity = Gravity.CENTER; background = rounded(C.surface, 12)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                .apply { rightMargin = dp(10) }
        }
        fun labelView(label: String, subtitle: String?) =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, -2, OptionsPolicy.labelWeight)
                addView(TextView(this@MainActivity).apply {
                    text = label; setTextColor(C.text); textSize = 16f
                    maxLines = OptionsPolicy.labelMaxLines
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, 0, dp(8), 0)
                })
                if (subtitle != null) addView(TextView(this@MainActivity).apply {
                    text = subtitle; setTextColor(C.subtext); textSize = 13f
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            }
        fun dropdownRow(icon: String, label: String, labels: List<String>,
                        selected: Int, subtitle: String? = null,
                        onPick: (Int) -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8)); background = rounded(C.mantle)
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { bottomMargin = dp(6) }
            }
            row.addView(iconView(icon)); row.addView(labelView(label, subtitle))
            row.addView(Spinner(this).apply {
                contentDescription = label
                isFocusable = true; isFocusableInTouchMode = false
                background = focusableBg(C.surface)
                layoutParams = LinearLayout.LayoutParams(
                    0, dp(52), OptionsPolicy.spinnerWeight)
                adapter = object : ArrayAdapter<String>(
                    this@MainActivity, android.R.layout.simple_spinner_item, labels) {
                    override fun getView(pos: Int, convert: View?, parent: ViewGroup): View =
                        (super.getView(pos, convert, parent) as TextView).apply {
                            setTextColor(C.green); textSize = 15f; isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            setPadding(dp(12), 0, dp(4), 0)
                        }
                    override fun getDropDownView(
                        pos: Int, convert: View?, parent: ViewGroup,
                    ): View = (super.getDropDownView(pos, convert, parent) as TextView).apply {
                        setTextColor(C.text); setBackgroundColor(C.surface)
                        textSize = 16f; setPadding(dp(14), dp(14), dp(14), dp(14))
                    }
                }
                setSelection(selected.coerceIn(0, labels.lastIndex))
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(
                        parent: AdapterView<*>?, view: View?, pos: Int, id: Long,
                    ) { onPick(pos) }
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
            })
            col.addView(row)
        }
        fun actionRow(icon: String, label: String, subtitle: String? = null,
                      onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = focusableBg(C.mantle)
                isFocusable = true; isFocusableInTouchMode = false; isClickable = true
                contentDescription = label
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { bottomMargin = dp(6) }
                setOnClickListener { onClick() }
            }
            row.addView(iconView(icon)); row.addView(labelView(label, subtitle))
            row.addView(TextView(this).apply {
                text = "›"; setTextColor(C.subtext); textSize = 26f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(52))
            })
            col.addView(row)
        }
        fun refreshView(resetSelection: Boolean = true) {
            savePrefs()
            if (resetSelection) { selectedPos = 0; selectedCol = 0 }
            render()
            if (articlePanel.visibility == View.VISIBLE) current?.let { openArticle(it) }
        }

        section("View")
        dropdownRow("▦", "Layout", LayoutPolicy.labels,
            LayoutPolicy.indexOf(layoutMode)) { i ->
            val chosen = LayoutPolicy.at(i)
            if (chosen != layoutMode) applyLayout(chosen)
        }
        dropdownRow("≣", "Group", GroupPolicy.labels,
            GroupPolicy.indexOf(groupMode)) { i ->
            val chosen = GroupPolicy.at(i)
            if (chosen != groupMode) { groupMode = chosen; refreshView() }
        }
        dropdownRow("●", "Unread only", OptionsPolicy.boolLabels,
            OptionsPolicy.boolIndex(unreadOnly)) { i ->
            val chosen = OptionsPolicy.boolAt(i)
            if (chosen != unreadOnly) { unreadOnly = chosen; refreshView() }
        }
        dropdownRow("⇅", "Sort", OptionsPolicy.sortLabels,
            OptionsPolicy.sortIndex(sortNewest)) { i ->
            val chosen = OptionsPolicy.sortAt(i)
            if (chosen != sortNewest) { sortNewest = chosen; refreshView() }
        }

        section("Reading")
        dropdownRow("◐", "Theme", ThemePolicy.labels,
            ThemePolicy.indexOf(themeName)) { i ->
            val chosen = ThemePolicy.at(i)
            if (chosen != themeName) {
                themeName = chosen; ThemePolicy.apply(themeName); savePrefs()
                dialog.dismiss()
                // Rebuild so every surface picks up the palette, then
                // reopen Options (new palette) — it stays open until
                // Close is tapped, like every other setting.
                setContentView(buildUi()); render(); focusList()
                showOptions()
                Toast.makeText(this, ThemePolicy.label(themeName),
                    Toast.LENGTH_SHORT).show()
            }
        }
        dropdownRow("A", "Article font", FontPolicy.labels, fontIndex) { i ->
            if (i != fontIndex) {
                fontIndex = FontPolicy.clampIndex(i); refreshView(false)
            }
        }
        dropdownRow("🔊", "Listen speed", TtsPolicy.labels, ttsSpeedIndex) { i ->
            if (i != ttsSpeedIndex) {
                ttsSpeedIndex = TtsPolicy.clampIndex(i); savePrefs()
            }
        }
        dropdownRow("↕", "Scroll marks read", OptionsPolicy.boolLabels,
            OptionsPolicy.boolIndex(scrollMarksRead)) { i ->
            val chosen = OptionsPolicy.boolAt(i)
            if (chosen != scrollMarksRead) {
                scrollMarksRead = chosen; refreshView(false)
            }
        }

        section("Background")
        dropdownRow("↻", "Background refresh", BgPolicy.labels,
            BgPolicy.indexOf(bgHours)) { i ->
            val chosen = BgPolicy.at(i)
            if (chosen != bgHours) {
                bgHours = chosen; savePrefs()
                if (bgHours > 0) requestNotificationPermission()
                BgRefresh.schedule(this)
            }
        }
        dropdownRow("📶", "Unmetered only", OptionsPolicy.boolLabels,
            OptionsPolicy.boolIndex(bgUnmeteredOnly),
            "Background refresh on Wi-Fi / unmetered") { i ->
            val chosen = OptionsPolicy.boolAt(i)
            if (chosen != bgUnmeteredOnly) {
                bgUnmeteredOnly = chosen; savePrefs(); BgRefresh.schedule(this)
            }
        }
        actionRow("🔔", "Notify folders",
            if (notify.isEmpty()) "None selected" else notify.joinToString()) {
            chooseNotifyFolders()
        }

        section("Library")
        actionRow("⚖", "Rules", "${ruleList.size} rule(s)") { showRules() }
        actionRow("📰", "Manage feeds", "${feedList.size} feed(s)") {
            showFeedManager()
        }
        actionRow("＋", "Add feed by URL") { showAddFeed() }
        actionRow("⤴", "Export OPML", "Share subscriptions") {
            shareText("subscriptions.opml", LibraryPolicy.buildOpml(feedList))
        }
        actionRow("🔄", "Sync feeds", "From rss-generator OPML") { syncOpml() }
        actionRow("✎", "Export highlights", "Share") { exportHighlights() }

        section("Data")
        actionRow("💾", "Backup export", "Share JSON") {
            shareText("rss-reader-backup.json", backupJson())
        }
        actionRow("📥", "Backup import", "From file") { importBackup() }
        dropdownRow("🖼", "Image cache cap", LibraryPolicy.cacheCapLabels,
            LibraryPolicy.cacheCapIndex(cacheCapMb),
            "${ImageLoader.cacheSizeMb()}MB used") { i ->
            val chosen = LibraryPolicy.cacheCapAt(i)
            if (chosen != cacheCapMb) {
                cacheCapMb = chosen; ImageLoader.setCacheCapMb(cacheCapMb)
                prefs.edit().putInt("cacheCapMb", cacheCapMb).apply()
                Toast.makeText(this, "Cache cap ${cacheCapMb}MB",
                    Toast.LENGTH_SHORT).show()
            }
        }
        actionRow("🧹", "Clear image cache") {
            ImageLoader.clearCache()
            Toast.makeText(this, "Image cache cleared", Toast.LENGTH_SHORT).show()
        }
        actionRow("📴", "Offline folders", "Prefetch images") {
            chooseOfflineFolders()
        }
        val widgetFolders = listOf("All") +
            feedList.map { it.folder }.distinct().sorted()
        dropdownRow("🧩", "Widget folder", widgetFolders,
            widgetFolders.indexOf(prefs.getString("widgetFolder", "All") ?: "All")
                .let { if (it < 0) 0 else it }) { i ->
            val chosen = widgetFolders[i.coerceIn(0, widgetFolders.lastIndex)]
            if (chosen != prefs.getString("widgetFolder", "All")) {
                prefs.edit().putString("widgetFolder", chosen).apply()
                WidgetUpdater.update(this)
            }
        }
        dropdownRow("🧩", "Widget shows", OptionsPolicy.widgetLabels,
            OptionsPolicy.widgetIndex(prefs.getBoolean("widgetUnreadOnly", true))) { i ->
            val chosen = OptionsPolicy.widgetAt(i)
            if (chosen != prefs.getBoolean("widgetUnreadOnly", true)) {
                prefs.edit().putBoolean("widgetUnreadOnly", chosen).apply()
                WidgetUpdater.update(this)
            }
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(C.base); addView(col)
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setBackgroundColor(C.mantle); setPadding(dp(16), dp(10), dp(16), dp(10))
            addView(Button(this@MainActivity).apply {
                text = OptionsPolicy.closeLabel; setTextColor(C.green)
                textSize = 16f; isAllCaps = false
                background = focusableBg(C.surface)
                isFocusable = true; isFocusableInTouchMode = false
                contentDescription = "Close options"
                minimumWidth = dp(128)
                layoutParams = LinearLayout.LayoutParams(-2, dp(52))
                setOnClickListener { dialog.dismiss() }
            })
        }
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(C.base)
            addView(scroll); addView(footer)
        }
        dialog = AlertDialog.Builder(this)
            .setCustomTitle(TextView(this).apply {
                text = "⚙  Options"; setTextColor(C.text); textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setBackgroundColor(C.mantle); setPadding(dp(20), dp(16), dp(20), dp(16))
            })
            .setView(shell)
            .create()
        dialog.show()
    }

    private fun requestNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED)
            requestPermissions(
                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
    }

    private fun chooseNotifyFolders() {
        val folders = articles.map { it.folder }.distinct().sorted()
        val chosen = (prefs.getStringSet("notifyFolders", emptySet())
            ?: emptySet()).toMutableSet()
        val checked = folders.map { it in chosen }.toBooleanArray()
        AlertDialog.Builder(this).setTitle("Notify for new articles in")
            .setMultiChoiceItems(folders.toTypedArray(), checked) { _, i, on ->
                if (on) chosen.add(folders[i]) else chosen.remove(folders[i])
            }
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putStringSet("notifyFolders", chosen).apply()
                if (chosen.isNotEmpty()) requestNotificationPermission()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun markRead(a: Article) {
        if (a.read) return
        offerUndo("Marked read", listOf(a))
        a.read = true; store.setRead(a.id, true)
        render()
    }

    private fun toggleRead(a: Article) {
        offerUndo(if (a.read) "Marked unread" else "Marked read", listOf(a))
        a.read = !a.read; store.setRead(a.id, a.read)
        render()
    }

    /** Opt-in scroll tracking: rows scrolled fully past become read,
     *  with the same Undo. No re-render (would reset scroll). */
    private fun markScrolledPast(firstVisible: Int) {
        val displayRows = adapter.rows
        val targets = mutableListOf<Article>()
        for (i in 0 until firstVisible.coerceAtMost(displayRows.size)) {
            when (val r = displayRows[i]) {
                is Row.Single -> if (!r.article.read) targets += r.article
                is Row.Magazine -> targets += r.articles.filter { !it.read }
                is Row.Header -> {}
            }
        }
        if (targets.isEmpty()) return
        offerUndo("Marked ${targets.size} read (scrolled)", targets)
        targets.forEach { it.read = true }
        store.setStates(targets.associate { it.id to Triple(true, it.starred, it.muted) })
        adapter.notifyDataSetChanged()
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
        row("● Unread", articles.count { !it.read && !it.muted }, "unread", true)
        row("All articles", articles.size, "all")
        row("★ Starred", articles.count { it.starred }, "starred")
        row("✎ Highlights", highlightList.size, "highlights")
        if (articles.any { it.muted })
            row("🔇 Muted", articles.count { it.muted }, "muted")
        if (isTv) row("🖱 Pointer (hold MENU)", null, null) {
            navPanel.visibility = View.GONE; enterPointerMode()
        }
        val scroll = ScrollView(this); navScroll = scroll
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun section(label: String) = TextView(this).apply {
            text = label; setTextColor(C.blue); textSize = 15f
            setTypeface(null, Typeface.BOLD); setPadding(dp(8), dp(16), dp(8), dp(6))
        }
        fun navItem(label: String, count: Int, f: String, indent: Int = 24) =
            TextView(this).apply {
                text = "$label   $count"
                setTextColor(if (filter == f) C.mauve else C.subtext)
                textSize = 14f; setPadding(dp(indent), dp(8), dp(8), dp(8))
                isFocusable = true; isFocusableInTouchMode = false
                background = focusableBg(C.mantle)
                setOnClickListener { selectFilter(f) }
            }
        val allTags = tagsByGuid.values.flatten().groupingBy { it }.eachCount()
        if (allTags.isNotEmpty()) {
            inner.addView(section("Tags"))
            allTags.toSortedMap().forEach { (tag, n) ->
                inner.addView(navItem("#$tag", n, "tag:$tag")) }
        }
        if (savedSearchList.isNotEmpty()) {
            inner.addView(section("Saved searches"))
            savedSearchList.forEach { saved ->
                inner.addView(navItem("🔎 ${saved.name}", 0, "saved:${saved.name}")
                    .apply { text = "🔎 ${saved.name}" })
            }
        }
        // Folders/feeds from the managed feed list (empty feeds show too),
        // falling back to article folders before first OPML seed.
        val folderArts = articles.groupBy { it.folder }
        val folderNames = (feedList.map { it.folder } + folderArts.keys)
            .distinct().sorted()
        folderNames.forEach { folder ->
            val arts = folderArts[folder] ?: emptyList()
            inner.addView(TextView(this).apply {
                text = "$folder   ${arts.count { !it.read && !it.muted }}"
                setTextColor(if (filter == "folder:$folder") C.mauve else C.blue)
                textSize = 15f; setTypeface(null, Typeface.BOLD); setPadding(dp(8), dp(16), dp(8), dp(6))
                isFocusable = true; isFocusableInTouchMode = false
                background = focusableBg(C.mantle)
                setOnClickListener { selectFilter("folder:$folder") }
            })
            val feedNames = (feedList.filter { it.folder == folder }.map { it.title } +
                arts.map { it.feedTitle }).distinct().sorted()
            feedNames.forEach { feed ->
                val fa = arts.filter { it.feedTitle == feed }
                inner.addView(TextView(this).apply {
                    text = "$feed   ${fa.count { !it.read && !it.muted }}"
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
        val focusInTopBar = focus != null &&
            (topButtons.any { it === focus } || focus === layoutSpinner)
        val focusInArticleActions = focus?.tag == "articleAction"

        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (!articleOpen) { refresh(); return true }
                current?.let { toggleTts(it) }; return true
            }
            KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_BOOKMARK -> {
                val target = if (articleOpen) current
                    else articleAtRow(selectedPos)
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
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val r = rows().getOrNull(selectedPos)
                if (r is Row.Magazine && selectedCol > 0) {
                    selectedCol--; refreshSelectionHighlight()
                } else toggleNav()
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val r = rows().getOrNull(selectedPos)
                if (r is Row.Magazine && selectedCol < r.articles.lastIndex) {
                    selectedCol++; refreshSelectionHighlight()
                } else if (event.repeatCount == 0) openSelected()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.repeatCount == 0) openSelected()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** Layered BACK, intercepted before the focused view (search
     *  field, article links) can swallow it. One BACK does exactly
     *  one thing: image viewer closes, pointer exits, search
     *  clears. Otherwise BACK toggles the feed sidebar and never
     *  exits: sidebar closed (root or article) -> show it, article
     *  underneath stays open; sidebar open -> collapse only the
     *  sidebar, the pane underneath is untouched. */
    private fun handleBack(): Boolean {
        val state = when {
            imagePanel.visibility == View.VISIBLE -> "image"
            pointerMode -> "pointer"
            navPanel.visibility == View.VISIBLE -> "nav"
            articlePanel.visibility == View.VISIBLE -> "article"
            currentFocus === searchBox || query.isNotEmpty() -> "search"
            else -> "root"
        }
        when (BackPolicy.next(state)) {
            "closeImage" -> imagePanel.visibility = View.GONE
            "exitPointer" -> exitPointerMode()
            "closeNav" -> {
                // Collapse only the sidebar; whatever is underneath
                // (article or list) is left exactly as it was.
                navPanel.visibility = View.GONE
                if (articlePanel.visibility == View.VISIBLE) articlePanel.requestFocus()
                else focusList()
            }
            "openNav" -> {
                // Show the sidebar (over the article if one is open);
                // the pane underneath is left exactly as it was.
                if (navPanel.visibility != View.VISIBLE) toggleNav()
            }
            "clearSearch" -> {
                if (query.isNotEmpty()) searchBox.setText("")
                focusList()
            }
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

    /** Play opens rss-player-app when installed, browser otherwise. */
    private fun openWatch(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        try {
            startActivity(Intent(intent).setPackage("ro.ibaciu.player"))
        } catch (_: Exception) {
            try { startActivity(intent) } catch (_: Exception) {
                Toast.makeText(this, "No app can open this link",
                    Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun toggleTts(a: Article) {
        if (ttsSpeaking) { stopTts(); return }
        val speak = {
            tts?.setSpeechRate(TtsPolicy.speed(ttsSpeedIndex))
            val text = a.title + ". " + FeedEngine.stripTags(
                ArticleLinks.strip(a.bodyHtml)).take(6000)
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "article")
            ttsSpeaking = true
            Toast.makeText(this, "Listening · tap 🔊 or BACK to stop",
                Toast.LENGTH_SHORT).show()
        }
        if (tts == null) {
            tts = TextToSpeech(this) { status ->
                tts?.setOnUtteranceProgressListener(
                    object : android.speech.tts.UtteranceProgressListener() {
                        override fun onStart(id: String?) {}
                        override fun onDone(id: String?) { ttsSpeaking = false }
                        @Deprecated("Deprecated in Java")
                        override fun onError(id: String?) { ttsSpeaking = false }
                    })
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.language = Locale.getDefault()
                    runOnUiThread { speak() }
                } else runOnUiThread {
                    Toast.makeText(this, "Text-to-speech unavailable",
                        Toast.LENGTH_SHORT).show()
                }
            }
        } else if (ttsReady) speak()
    }

    private fun stopTts() {
        if (ttsSpeaking) { tts?.stop(); ttsSpeaking = false }
    }

    override fun onDestroy() {
        stopTts(); tts?.shutdown(); tts = null
        super.onDestroy()
    }

    private fun refresh() {
        if (refreshing) return
        refreshing = true
        progress.visibility = View.VISIBLE
        status.text = "Refreshing…"
        thread {
            try {
                // App DB is source of truth; seed from OPML once.
                var feeds = store.feeds()
                if (feeds.isEmpty()) {
                    feeds = FeedEngine.parseOpml(FeedEngine.fetch(FeedEngine.OPML_URL))
                    store.replaceFeeds(feeds)
                }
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
                applyRulesToStore()
                val all = store.all()
                val offline = prefs.getStringSet("offlineFolders", emptySet()) ?: emptySet()
                if (offline.isNotEmpty()) all.filter { it.folder in offline }
                    .take(200).forEach { ImageLoader.prefetch(it.imageUrl, it.link) }
                runOnUiThread {
                    refreshing = false; progress.visibility = View.GONE
                    articles = all; reloadLibrary(); render()
                    WidgetUpdater.update(this)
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
        val targets = visible().filter { !it.read }
        if (targets.isEmpty()) {
            Toast.makeText(this, "Nothing unread here", Toast.LENGTH_SHORT).show()
            return
        }
        offerUndo("Marked ${targets.size} read", targets)
        val ids = targets.map { it.id }
        store.markAllRead(ids); targets.forEach { it.read = true }; render()
    }

    private fun closeArticle() {
        stopTts()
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
        openArticle(items[next])
    }

    private fun openArticle(a: Article) {
        stopTts()
        current = a
        rows().forEachIndexed { i, r ->
            when (r) {
                is Row.Single -> if (r.article.id == a.id) {
                    selectedPos = i; selectedCol = 0 }
                is Row.Magazine -> r.articles.indexOfFirst { it.id == a.id }
                    .takeIf { it >= 0 }?.let { selectedPos = i; selectedCol = it }
                is Row.Header -> {}
            }
        }
        if (!a.read) { a.read = true; store.setRead(a.id, true) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(32))
        }
        // Large icon+label actions wrapped over multiple rows
        // (two rows of five on phones, one row on wide/TV) instead
        // of one crammed row of tiny buttons.
        fun action(label: String, desc: String = label,
                   heightDp: Int = ArticleToolbarPolicy.buttonHeightDp,
                   onClick: () -> Unit) =
            button(label, onClick).apply {
                tag = "articleAction"; contentDescription = desc
                minWidth = 0; minHeight = dp(heightDp)
                textSize = ArticleToolbarPolicy.textSizeSp
                setPadding(dp(2), dp(4), dp(2), dp(4))
                isSingleLine = false; gravity = Gravity.CENTER
                setLineSpacing(0f, 1.05f)
                layoutParams = LinearLayout.LayoutParams(0, dp(heightDp), 1f)
                    .apply { rightMargin = dp(6) }
            }
        val toolbarActions = listOf(
            action("←\nBack", "Back") { closeArticle() },
            action(if (a.starred) "★\nStar" else "☆\nStar", "Star") {
                a.starred = !a.starred; store.setStarred(a.id, a.starred); openArticle(a)
            },
            action("↗\nOriginal", "Open original") {
                if (a.link.isNotBlank())
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(a.link)))
            },
            action("⤴\nShare", "Share") {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, a.title)
                    putExtra(Intent.EXTRA_TEXT, "${a.title}\n${a.link}")
                }, "Share article"))
            },
            action("A-\nFont", "Smaller font") {
                fontIndex = FontPolicy.clampIndex(fontIndex - 1)
                savePrefs(); openArticle(a)
            },
            action("A+\nFont", "Larger font") {
                fontIndex = FontPolicy.clampIndex(fontIndex + 1)
                savePrefs(); openArticle(a)
            },
            action(if (a.read) "○\nUnread" else "●\nRead",
                if (a.read) "Mark unread" else "Mark read") {
                a.read = !a.read; store.setRead(a.id, a.read); openArticle(a)
            },
            action("🔊\nListen", "Listen") { toggleTts(a) },
            action("‹\nPrev", "Previous article") { stepArticle(-1) },
            action("›\nNext", "Next article") { stepArticle(1) },
        )
        val widthDp = (resources.displayMetrics.widthPixels /
            resources.displayMetrics.density).toInt()
        toolbarActions.chunked(ArticleToolbarPolicy.columns(widthDp))
            .forEach { chunk ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, dp(6))
                }
                chunk.forEach { row.addView(it) }
                col.addView(row)
            }
        // Streaming item (movie/episode): same order as Inoreader —
        // title, poster, large coloured Play/Trailer under the
        // poster, smaller coloured links under those, then body.
        val play = ArticleLinks.find(a.bodyHtml, "Play")
        val trailer = ArticleLinks.find(a.bodyHtml, "Trailer")
        val secondary = listOf("Magnet", "IMDb", "TMDb", "EpGuides")
            .mapNotNull { label -> ArticleLinks.find(a.bodyHtml, label)?.let { label to it } }
        val streaming = play != null || trailer != null || secondary.isNotEmpty()
        fun colouredAction(label: String, url: String, primary: Boolean): Button {
            val bg = Color.parseColor(ActionButtonPolicy.colorHex(label))
            val focused = GradientDrawable().apply {
                setColor(bg); cornerRadius = dp(14).toFloat()
                setStroke(dp(3), C.mauve)
            }
            return Button(this).apply {
                text = ActionButtonPolicy.displayLabel(label)
                setTextColor(Color.parseColor(ActionButtonPolicy.textHex))
                if (primary) setTypeface(null, Typeface.BOLD)
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), focused)
                    addState(intArrayOf(), rounded(bg))
                }
                tag = "articleAction"; contentDescription = label
                isFocusable = true; isFocusableInTouchMode = false
                minWidth = 0; minHeight = dp(if (primary) 56 else 44)
                textSize = if (primary) 18f else 14f
                setPadding(dp(6), 0, dp(6), 0); isSingleLine = true
                layoutParams = LinearLayout.LayoutParams(
                    0, dp(if (primary) 56 else 44), 1f)
                    .apply { rightMargin = dp(6) }
                setOnClickListener {
                    if (label == "Play") openWatch(url)
                    else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            }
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
        // Poster/hero: streaming items always (exactly one poster,
        // above the coloured buttons); other articles when the feed
        // provides the image outside the body.
        val showHero = a.imageUrl.isNotBlank() &&
            (streaming || !a.bodyHtml.contains(a.imageUrl))
        if (showHero) {
            val hero = ImageView(this).apply {
                // Hidden until a bitmap actually loads: a failed hero
                // must not leave a large empty placeholder block.
                visibility = View.GONE
                adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
                maxHeight = dp(if (streaming) 420 else 320)
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { bottomMargin = dp(if (streaming) 10 else 14) }
            }
            hero.setOnClickListener { showImageViewer(a.imageUrl, a.link) }
            col.addView(hero); ImageLoader.into(hero, a.imageUrl, a.link)
        }
        if (play != null || trailer != null) {
            val watch = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), 0, 0)
            }
            play?.let { watch.addView(colouredAction("Play", it, true)) }
            trailer?.let { watch.addView(colouredAction("Trailer", it, true)) }
            col.addView(watch)
        }
        if (secondary.isNotEmpty()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0)
            }
            secondary.forEach { (label, url) ->
                row.addView(colouredAction(label, url, false))
            }
            col.addView(row)
        }
        val libraryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0)
        }
        libraryRow.addView(action("🏷 Tags", "Tags",
            ArticleToolbarPolicy.libraryHeightDp) { showTagDialog(a) })
        libraryRow.addView(action("✎ Highlight", "Highlight",
            ArticleToolbarPolicy.libraryHeightDp) { showHighlightDialog(a) })
        if (a.imageUrl.isNotBlank())
            libraryRow.addView(action("🖼 Image", "Image",
                ArticleToolbarPolicy.libraryHeightDp) {
                showImageViewer(a.imageUrl, a.link)
            })
        col.addView(libraryRow)
        val myTags = tagsByGuid[a.id] ?: emptySet()
        if (myTags.isNotEmpty()) col.addView(TextView(this).apply {
            text = myTags.sorted().joinToString("  ") { "#$it" }
            setTextColor(C.mauve); textSize = 13f; setPadding(0, dp(8), 0, 0)
        })
        highlightList.filter { it.guid == a.id }.forEach { h ->
            col.addView(TextView(this).apply {
                text = "✎ “${h.quote}”" + if (h.note.isNotBlank()) "\nNote: ${h.note}" else ""
                setTextColor(C.yellow); textSize = 14f
                background = rounded(C.surface, 10)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { topMargin = dp(8) }
                setOnLongClickListener {
                    store.deleteHighlight(h.id); reloadLibrary(); openArticle(a); true
                }
            })
        }
        col.addView(TextView(this).apply {
            val maxW = (resources.displayMetrics.widthPixels - dp(36)).coerceAtLeast(dp(200))
            val bodyHtml = ArticleLinks.strip(
                if (streaming && showHero)
                    ArticleLinks.stripPoster(a.bodyHtml, a.imageUrl)
                else a.bodyHtml)
            text = Html.fromHtml(bodyHtml, Html.FROM_HTML_MODE_COMPACT,
                ImageLoader.getter(this, a.link, maxW), null)
            setTextColor(C.text); textSize = FontPolicy.size(fontIndex); setLineSpacing(0f, 1.35f)
            setPadding(0, dp(12), 0, 0)
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
            setTextIsSelectable(true)
            bodyTextView = this
        })
        articlePanel.removeAllViews(); articlePanel.addView(col)
        articlePanel.visibility = View.VISIBLE; articlePanel.scrollTo(0, 0)
        articlePanel.bringToFront()
        if (pointerMode) cursorView.bringToFront()
        articlePanel.post { if (!pointerMode) articlePanel.requestFocus() }
    }

    // ------------------------------------------------------------------
    // Tranche 3: library (tags/saved searches/highlights), rules,
    // feed management, image viewer, offline, backup, widget config.
    // Generic patterns, original implementation.
    // ------------------------------------------------------------------
    private fun reloadLibrary() {
        tagsByGuid = store.tagsByGuid()
        savedSearchList = store.savedSearches()
        highlightList = store.highlights()
        ruleList = store.rules()
        feedList = store.feeds()
    }

    private fun handleOpenIntent(intent: Intent?) {
        val guid = intent?.getStringExtra("openGuid") ?: return
        articles.firstOrNull { it.id == guid }?.let { a ->
            mainHandler.post { openArticle(a) }
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent); handleOpenIntent(intent)
    }

    private fun inputDialog(title: String, hint: String, initial: String = "",
                            ok: String = "Save", onOk: (String) -> Unit) {
        val input = EditText(this).apply {
            this.hint = hint; setText(initial); setSelection(text.length)
        }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton(ok) { _, _ -> onOk(input.text.toString()) }
            .setNegativeButton("Cancel", null).show()
        input.requestFocus()
    }

    private fun showArticleMenu(a: Article) {
        val items = arrayOf(
            if (a.read) "Mark unread" else "Mark read",
            if (a.starred) "Unstar" else "Star",
            "🏷 Tags…", "✎ Highlight / note…",
            if (a.muted) "Unmute" else "Mute",
        )
        AlertDialog.Builder(this).setTitle(a.title.take(60))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> toggleRead(a)
                    1 -> toggleStar(a)
                    2 -> showTagDialog(a)
                    3 -> showHighlightDialog(a)
                    4 -> {
                        offerUndo(if (a.muted) "Unmuted" else "Muted", listOf(a))
                        a.muted = !a.muted; store.setMuted(a.id, a.muted); render()
                    }
                }
            }.show()
    }

    private fun showTagDialog(a: Article) {
        val existing = tagsByGuid.values.flatten().distinct().sorted()
        val mine = (tagsByGuid[a.id] ?: emptySet()).toMutableSet()
        val items = (existing + "＋ New tag…").toTypedArray()
        val checked = existing.map { it in mine }.toBooleanArray() + false
        AlertDialog.Builder(this).setTitle("Tags")
            .setMultiChoiceItems(items, checked) { _, i, on ->
                if (i < existing.size) {
                    store.setTag(a.id, existing[i], on)
                    if (on) mine.add(existing[i]) else mine.remove(existing[i])
                }
            }
            .setPositiveButton("Done") { _, _ ->
                reloadLibrary(); render()
                if (current?.id == a.id &&
                    articlePanel.visibility == View.VISIBLE) openArticle(a)
            }
            .setNeutralButton("New tag") { _, _ ->
                inputDialog("New tag", "tag name") { name ->
                    val t = LibraryPolicy.normalizeTag(name)
                    if (t.isNotBlank()) {
                        store.setTag(a.id, t, true); reloadLibrary(); render()
                        if (current?.id == a.id &&
                            articlePanel.visibility == View.VISIBLE) openArticle(a)
                    }
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showHighlightDialog(a: Article) {
        val tv = bodyTextView
        val selected = if (tv != null && current?.id == a.id &&
            tv.selectionStart >= 0 && tv.selectionEnd > tv.selectionStart)
            tv.text.substring(tv.selectionStart, tv.selectionEnd)
        else FeedEngine.excerpt(a.bodyHtml, 240)
        val quoteInput = EditText(this).apply {
            hint = "Quote"; setText(selected); minLines = 2
        }
        val noteInput = EditText(this).apply { hint = "Note (optional)" }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(quoteInput); addView(noteInput)
        }
        AlertDialog.Builder(this).setTitle("Highlight / note").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val q = LibraryPolicy.normalizeQuote(quoteInput.text.toString())
                if (q.isNotBlank() || noteInput.text.isNotBlank()) {
                    store.addHighlight(a.id, q, noteInput.text.toString())
                    reloadLibrary(); render()
                    if (current?.id == a.id &&
                        articlePanel.visibility == View.VISIBLE) openArticle(a)
                    Toast.makeText(this, "Highlight saved", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun saveCurrentSearch() {
        if (query.isBlank()) {
            Toast.makeText(this, "Type a search first, then 💾",
                Toast.LENGTH_SHORT).show(); return
        }
        val scope = when {
            filter.startsWith("folder:") || filter.startsWith("feed:") ||
                filter.startsWith("tag:") -> filter
            filter in listOf("unread", "starred") -> filter
            else -> "all"
        }
        inputDialog("Save search", "Name", query) { name ->
            if (name.isNotBlank()) {
                store.saveSearch(SavedSearch(name.trim(), query, scope))
                reloadLibrary(); render()
                Toast.makeText(this, "Saved “${name.trim()}”",
                    Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun exportHighlights() {
        if (highlightList.isEmpty()) {
            Toast.makeText(this, "No highlights yet", Toast.LENGTH_SHORT).show(); return
        }
        val byId = articles.associateBy { it.id }
        val text = highlightList.joinToString("\n\n") { h ->
            val a = byId[h.guid]
            "“${h.quote}”" +
                (if (h.note.isNotBlank()) "\nNote: ${h.note}" else "") +
                (if (a != null) "\n— ${a.title}\n${a.link}" else "")
        }
        shareText("highlights.txt", text)
    }

    private fun shareText(name: String, text: String) {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, name)
            putExtra(Intent.EXTRA_TEXT, text)
        }, name))
    }

    // ---- Rules ----
    private fun showRules() {
        val labels = ruleList.map {
            "${if (it.enabled) "●" else "○"} “${it.keyword}” → ${it.action}" +
                if (it.value.isNotBlank()) " (${it.value})" else ""
        } + listOf("＋ New rule…", "Apply rules now")
        AlertDialog.Builder(this).setTitle("Rules (applied on refresh)")
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    which < ruleList.size -> showRuleActions(ruleList[which])
                    which == ruleList.size -> showNewRule()
                    else -> {
                        val n = applyRules(articles)
                        reloadLibrary(); render()
                        Toast.makeText(this, "Rules applied to $n articles",
                            Toast.LENGTH_SHORT).show()
                    }
                }
            }.setNegativeButton("Close", null).show()
    }

    private fun showRuleActions(rule: Rule) {
        AlertDialog.Builder(this)
            .setTitle("“${rule.keyword}” → ${rule.action}")
            .setItems(arrayOf(if (rule.enabled) "Disable" else "Enable",
                "Delete (unmutes nothing automatically)")) { _, which ->
                if (which == 0) store.setRuleEnabled(rule.id, !rule.enabled)
                else store.deleteRule(rule.id)
                reloadLibrary(); showRules()
            }.show()
    }

    private fun showNewRule() {
        inputDialog("New rule", "Keyword in title/body/feed", ok = "Next") { keyword ->
            if (keyword.isBlank()) return@inputDialog
            val actions = arrayOf("★ Auto-star", "🏷 Auto-tag…",
                "🔇 Mute (hide from Unread)", "🔔 Notify on refresh")
            AlertDialog.Builder(this).setTitle("When “${keyword.trim()}” matches")
                .setItems(actions) { _, which ->
                    val action = LibraryPolicy.ruleActions[which]
                    if (action == "tag") {
                        inputDialog("Auto-tag", "tag name") { tag ->
                            store.addRule(keyword, action,
                                LibraryPolicy.normalizeTag(tag))
                            reloadLibrary(); showRules()
                        }
                    } else {
                        store.addRule(keyword, action, "")
                        reloadLibrary(); showRules()
                    }
                }.show()
        }
    }

    /** Apply enabled rules; returns changed count. Mute/star changes
     *  are Undo-able when applied from the UI list. */
    private fun applyRules(targets: List<Article>): Int {
        if (ruleList.none { it.enabled }) return 0
        var changed = 0
        val undoTargets = mutableListOf<Article>()
        targets.forEach { a ->
            val body = FeedEngine.excerpt(a.bodyHtml, 800)
            ruleList.filter { LibraryPolicy.ruleMatches(it, a.title, body, a.feedTitle) }
                .forEach { rule ->
                    when (rule.action) {
                        "star" -> if (!a.starred) {
                            undoTargets += a; a.starred = true
                            store.setStarred(a.id, true); changed++ }
                        "mute" -> if (!a.muted) {
                            undoTargets += a; a.muted = true
                            store.setMuted(a.id, true); changed++ }
                        "tag" -> if (rule.value.isNotBlank() &&
                            rule.value !in (tagsByGuid[a.id] ?: emptySet())) {
                            store.setTag(a.id, rule.value, true); changed++ }
                        "notify" -> { /* counted in background refresh */ }
                    }
                }
        }
        if (undoTargets.isNotEmpty())
            offerUndo("Rules changed ${undoTargets.size}", undoTargets.distinct())
        reloadLibrary()
        return changed
    }

    private fun applyRulesToStore() {
        // Background-safe variant used after refresh (no Undo UI).
        val rules = store.rules().filter { it.enabled }
        if (rules.isEmpty()) return
        val tags = store.tagsByGuid()
        store.all().forEach { a ->
            val body = FeedEngine.excerpt(a.bodyHtml, 800)
            rules.filter { LibraryPolicy.ruleMatches(it, a.title, body, a.feedTitle) }
                .forEach { rule ->
                    when (rule.action) {
                        "star" -> if (!a.starred) store.setStarred(a.id, true)
                        "mute" -> if (!a.muted) store.setMuted(a.id, true)
                        "tag" -> if (rule.value.isNotBlank() &&
                            rule.value !in (tags[a.id] ?: emptySet()))
                            store.setTag(a.id, rule.value, true)
                    }
                }
        }
    }

    // ---- Feed management ----
    private fun showFeedManager() {
        if (feedList.isEmpty()) {
            Toast.makeText(this, "Refresh once to seed feeds from OPML",
                Toast.LENGTH_SHORT).show(); return
        }
        val labels = feedList.map { "${it.folder} / ${it.title}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Feeds (tap to edit)")
            .setItems(labels) { _, which -> showFeedActions(feedList[which]) }
            .setNegativeButton("Close", null).show()
    }

    private fun showFeedActions(feed: Feed) {
        AlertDialog.Builder(this).setTitle(feed.title)
            .setItems(arrayOf("Rename…", "Move to folder…", "Move up",
                "Move down", "Delete feed")) { _, which ->
                when (which) {
                    0 -> inputDialog("Rename feed", "Title", feed.title) { name ->
                        if (name.isNotBlank()) {
                            store.upsertFeed(feed.copy(title = name.trim()))
                            reloadLibrary(); render(); showFeedManager() } }
                    1 -> inputDialog("Move to folder", "Folder", feed.folder) { folder ->
                        if (folder.isNotBlank()) {
                            store.upsertFeed(feed.copy(folder = folder.trim()))
                            reloadLibrary(); render(); showFeedManager() } }
                    2, 3 -> {
                        val sorted = feedList.sortedWith(
                            compareBy({ it.folder }, { it.sortOrder }, { it.title }))
                            .toMutableList()
                        val i = sorted.indexOfFirst { it.xmlUrl == feed.xmlUrl }
                        val j = if (which == 2) i - 1 else i + 1
                        if (i >= 0 && j in sorted.indices) {
                            val tmp = sorted[i]; sorted[i] = sorted[j]; sorted[j] = tmp
                            store.replaceFeeds(sorted.mapIndexed { idx, f ->
                                f.copy(sortOrder = idx) })
                            reloadLibrary(); render()
                        }
                        showFeedManager()
                    }
                    4 -> AlertDialog.Builder(this)
                        .setTitle("Delete “${feed.title}”?")
                        .setMessage("Cached articles stay; it stops refreshing. " +
                            "Sync from OPML can bring it back.")
                        .setPositiveButton("Delete") { _, _ ->
                            store.deleteFeed(feed.xmlUrl)
                            reloadLibrary(); render(); showFeedManager() }
                        .setNegativeButton("Cancel", null).show()
                }
            }.show()
    }

    private fun showAddFeed() {
        val urlInput = EditText(this).apply { hint = "Feed URL (https://…)" }
        val folderInput = EditText(this).apply {
            hint = "Folder"; setText("Feeds") }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(urlInput); addView(folderInput)
        }
        AlertDialog.Builder(this).setTitle("Add feed").setView(box)
            .setPositiveButton("Validate & add") { _, _ ->
                val url = urlInput.text.toString().trim()
                val folder = folderInput.text.toString().trim().ifBlank { "Feeds" }
                if (!url.startsWith("http")) {
                    Toast.makeText(this, "Enter an http(s) feed URL",
                        Toast.LENGTH_SHORT).show(); return@setPositiveButton
                }
                status.text = "Validating feed…"
                thread {
                    try {
                        val xml = FeedEngine.fetch(url)
                        val probe = Feed("New feed", folder, url, "")
                        val items = FeedEngine.parseFeed(probe, xml)
                        val title = Regex("<title[^>]*>(.*?)</title>",
                            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                            .find(xml)?.groupValues?.get(1)
                            ?.let { FeedEngine.stripTags(it).trim() }
                            ?.ifBlank { null } ?: url
                        val feed = Feed(title, folder, url, "",
                            (feedList.maxOfOrNull { it.sortOrder } ?: 0) + 1)
                        store.upsertFeed(feed)
                        items.forEach { store.upsert(it.copy(
                            feedTitle = title, folder = folder)) }
                        runOnUiThread {
                            articles = store.all(); reloadLibrary(); render()
                            status.text = "Added $title · ${items.size} items"
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            status.text = "Feed validation failed: ${e.message}"
                            Toast.makeText(this, "Could not fetch/parse that feed",
                                Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun syncOpml() {
        AlertDialog.Builder(this).setTitle("Sync feeds from OPML?")
            .setMessage("Replaces the managed feed list with rss-generator's " +
                "feeds.opml. Local renames/moves/deletes are lost.")
            .setPositiveButton("Sync") { _, _ ->
                thread {
                    try {
                        val feeds = FeedEngine.parseOpml(
                            FeedEngine.fetch(FeedEngine.OPML_URL))
                        store.replaceFeeds(feeds)
                        runOnUiThread {
                            reloadLibrary(); render()
                            status.text = "Synced ${feeds.size} feeds from OPML"
                        }
                    } catch (e: Exception) {
                        runOnUiThread { status.text = "OPML sync failed: ${e.message}" }
                    }
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ---- Image viewer (zoom/pan, save/share) ----
    private fun showImageViewer(src: String, base: String) {
        val url = ImageUrlPolicy.resolve(src, base) ?: return
        imageUrlShown = url
        imagePanel.removeAllViews()
        val iv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.MATRIX
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        var scale = 1f; var tx = 0f; var ty = 0f
        fun applyMatrix() {
            iv.imageMatrix = android.graphics.Matrix().apply {
                postScale(scale, scale); postTranslate(tx, ty) }
        }
        val detector = ScaleGestureDetector(this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(d: ScaleGestureDetector): Boolean {
                    scale = (scale * d.scaleFactor).coerceIn(0.5f, 6f)
                    applyMatrix(); return true
                }
            })
        var lastX = 0f; var lastY = 0f
        iv.setOnTouchListener { _, ev ->
            detector.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastX = ev.x; lastY = ev.y }
                MotionEvent.ACTION_MOVE -> if (ev.pointerCount == 1) {
                    tx += ev.x - lastX; ty += ev.y - lastY
                    lastX = ev.x; lastY = ev.y; applyMatrix()
                }
            }
            true
        }
        imagePanel.addView(iv)
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
            setPadding(dp(12), dp(12), dp(12), dp(20))
        }
        bar.addView(button("← Close") { imagePanel.visibility = View.GONE }
            .apply { layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f) })
        bar.addView(button("⤴ Share") { shareText("Image", url) }
            .apply { layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f) })
        bar.addView(button("⬇ Save") { saveImage(url) }
            .apply { layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f) })
        imagePanel.addView(bar)
        imagePanel.visibility = View.VISIBLE; imagePanel.bringToFront()
        if (pointerMode) cursorView.bringToFront()
        ImageLoader.fetch(url) { bmp ->
            if (bmp == null) {
                Toast.makeText(this, "Image failed to load", Toast.LENGTH_SHORT).show()
                imagePanel.visibility = View.GONE
            } else {
                iv.setImageBitmap(bmp)
                iv.post {
                    val fit = minOf(iv.width.toFloat() / bmp.width,
                        iv.height.toFloat() / bmp.height)
                    scale = fit
                    tx = (iv.width - bmp.width * fit) / 2
                    ty = (iv.height - bmp.height * fit) / 2
                    applyMatrix()
                }
            }
        }
    }

    private fun saveImage(url: String) {
        ImageLoader.fetch(url) { bmp ->
            if (bmp == null) {
                Toast.makeText(this, "Nothing to save", Toast.LENGTH_SHORT).show()
                return@fetch
            }
            thread {
                var ok = false
                try {
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        val values = ContentValues().apply {
                            put(MediaStore.Images.Media.DISPLAY_NAME,
                                "rss-reader-${System.currentTimeMillis()}.jpg")
                            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                            put(MediaStore.Images.Media.RELATIVE_PATH,
                                "Pictures/RSS Reader")
                        }
                        val uri = contentResolver.insert(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        if (uri != null) contentResolver.openOutputStream(uri)?.use {
                            ok = bmp.compress(Bitmap.CompressFormat.JPEG, 92, it)
                        }
                    }
                } catch (_: Exception) { }
                runOnUiThread {
                    Toast.makeText(this,
                        if (ok) "Saved to Pictures/RSS Reader"
                        else "Save needs Android 10+; use Share instead",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---- Offline / widget config ----
    private fun chooseOfflineFolders() {
        val folders = (feedList.map { it.folder } + articles.map { it.folder })
            .distinct().sorted()
        val chosen = (prefs.getStringSet("offlineFolders", emptySet())
            ?: emptySet()).toMutableSet()
        val checked = folders.map { it in chosen }.toBooleanArray()
        AlertDialog.Builder(this).setTitle("Offline: prefetch images for")
            .setMultiChoiceItems(folders.toTypedArray(), checked) { _, i, on ->
                if (on) chosen.add(folders[i]) else chosen.remove(folders[i])
            }
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putStringSet("offlineFolders", chosen).apply()
                articles.filter { it.folder in chosen }.take(200)
                    .forEach { ImageLoader.prefetch(it.imageUrl, it.link) }
                Toast.makeText(this, "Prefetching ${chosen.size} folder(s)",
                    Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun chooseWidgetConfig() {
        val folders = listOf("All") + feedList.map { it.folder }.distinct().sorted()
        AlertDialog.Builder(this).setTitle("Widget folder")
            .setItems(folders.toTypedArray()) { _, which ->
                val unreadOnly = prefs.getBoolean("widgetUnreadOnly", true)
                AlertDialog.Builder(this).setTitle("Widget shows")
                    .setItems(arrayOf("Unread only", "All articles")) { _, w2 ->
                        prefs.edit().putString("widgetFolder", folders[which])
                            .putBoolean("widgetUnreadOnly", w2 == 0).apply()
                        WidgetUpdater.update(this)
                        Toast.makeText(this,
                            "Widget: ${folders[which]} · " +
                                if (w2 == 0) "unread" else "all",
                            Toast.LENGTH_SHORT).show()
                    }.show()
                @Suppress("UNUSED_EXPRESSION") unreadOnly
            }.show()
    }

    // ---- Backup / restore (local JSON, share + file picker) ----
    private fun backupJson(): String {
        val root = JSONObject()
        root.put("app", "rss-reader"); root.put("version", 1)
        root.put("read", JSONArray(articles.filter { it.read }.map { it.id }))
        root.put("starred", JSONArray(articles.filter { it.starred }.map { it.id }))
        root.put("muted", JSONArray(articles.filter { it.muted }.map { it.id }))
        root.put("tags", JSONArray().apply {
            tagsByGuid.forEach { (guid, tags) -> tags.forEach { tag ->
                put(JSONObject().put("guid", guid).put("tag", tag)) } }
        })
        root.put("savedSearches", JSONArray().apply {
            savedSearchList.forEach { put(JSONObject().put("name", it.name)
                .put("query", it.query).put("scope", it.scope)) }
        })
        root.put("highlights", JSONArray().apply {
            highlightList.forEach { put(JSONObject().put("guid", it.guid)
                .put("quote", it.quote).put("note", it.note)
                .put("color", it.color)) }
        })
        root.put("rules", JSONArray().apply {
            ruleList.forEach { put(JSONObject().put("keyword", it.keyword)
                .put("action", it.action).put("value", it.value)
                .put("enabled", it.enabled)) }
        })
        root.put("feeds", JSONArray().apply {
            feedList.forEach { put(JSONObject().put("title", it.title)
                .put("folder", it.folder).put("xmlUrl", it.xmlUrl)
                .put("htmlUrl", it.htmlUrl).put("sortOrder", it.sortOrder)) }
        })
        root.put("settings", JSONObject()
            .put("layout", layoutMode).put("theme", themeName)
            .put("group", groupMode).put("unreadOnly", unreadOnly)
            .put("sortNewest", sortNewest).put("fontIndex", fontIndex)
            .put("scrollMarksRead", scrollMarksRead)
            .put("bgHours", bgHours).put("cacheCapMb", cacheCapMb))
        return root.toString(2)
    }

    private fun importBackup() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            }, 41)
        } catch (_: Exception) {
            Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 41 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        thread {
            try {
                val text = contentResolver.openInputStream(uri)
                    ?.bufferedReader()?.use { it.readText() } ?: ""
                val root = JSONObject(text)
                fun ids(key: String): List<String> {
                    val arr = root.optJSONArray(key) ?: return emptyList()
                    return (0 until arr.length()).map { arr.optString(it) }
                }
                ids("read").forEach { store.setRead(it, true) }
                ids("starred").forEach { store.setStarred(it, true) }
                ids("muted").forEach { store.setMuted(it, true) }
                root.optJSONArray("tags")?.let { arr ->
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let {
                        store.setTag(it.optString("guid"), it.optString("tag"), true) }
                }
                root.optJSONArray("savedSearches")?.let { arr ->
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let {
                        store.saveSearch(SavedSearch(it.optString("name"),
                            it.optString("query"), it.optString("scope", "all"))) }
                }
                root.optJSONArray("highlights")?.let { arr ->
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let {
                        store.addHighlight(it.optString("guid"),
                            it.optString("quote"), it.optString("note"),
                            it.optString("color", "yellow")) }
                }
                root.optJSONArray("rules")?.let { arr ->
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let {
                        val id = store.addRule(it.optString("keyword"),
                            it.optString("action", "star"), it.optString("value"))
                        store.setRuleEnabled(id, it.optBoolean("enabled", true)) }
                }
                root.optJSONArray("feeds")?.let { arr ->
                    val feeds = (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.let {
                            Feed(it.optString("title"), it.optString("folder", "Feeds"),
                                it.optString("xmlUrl"), it.optString("htmlUrl"),
                                it.optInt("sortOrder", i))
                        }
                    }.filter { it.xmlUrl.isNotBlank() }
                    if (feeds.isNotEmpty()) store.replaceFeeds(feeds)
                }
                runOnUiThread {
                    articles = store.all(); reloadLibrary(); render()
                    WidgetUpdater.update(this)
                    Toast.makeText(this, "Backup imported", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Import failed: ${e.message}",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    inner class ArticleAdapter(var rows: List<Row>) : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(p: Int) = rows[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val wrap = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            when (val row = rows[p]) {
                is Row.Header -> wrap.addView(TextView(this@MainActivity).apply {
                    text = "${if (row.collapsed) "▸" else "▾"} ${row.title}" +
                        if (row.unread > 0) "   ${row.unread} unread" else ""
                    setTextColor(C.blue); textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    background = if (p == selectedPos) selectedCardBg() else rounded(C.mantle)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    isFocusable = false
                    setOnClickListener { selectedPos = p; toggleGroup(row.key) }
                })
                is Row.Single -> wrap.addView(articleCell(row.article, p, hero = false))
                is Row.Magazine -> {
                    val inner = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    row.articles.forEachIndexed { col, a ->
                        val cell = articleCell(a, p, hero = row.hero)
                        cell.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                            .apply { if (col > 0) leftMargin = dp(8) }
                        if (p == selectedPos &&
                            col == selectedCol.coerceAtMost(row.articles.lastIndex))
                            cell.background = selectedCardBg()
                        cell.setOnClickListener {
                            selectedPos = p; selectedCol = col; openArticle(a)
                        }
                        inner.addView(cell)
                    }
                    wrap.addView(inner)
                }
            }
            return wrap
        }

        /** One article card. Bounded image, title/meta always visible
         *  (v0.4.0 lesson). Magazine cells are vertical, hero wider. */
        private fun articleCell(a: Article, rowPos: Int, hero: Boolean): LinearLayout {
            val compact = layoutMode == "compact"
            val listMode = layoutMode == "list"
            val magazine = layoutMode == "magazine"
            val card = LinearLayout(this@MainActivity).apply {
                orientation = if (listMode) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                background = if (!magazine && rowPos == selectedPos)
                    selectedCardBg() else rounded(C.surface)
                setPadding(dp(if (compact) 10 else 14), dp(if (compact) 7 else 12),
                    dp(if (compact) 10 else 14), dp(if (compact) 7 else 12))
                if (!magazine) layoutParams = AbsListView.LayoutParams(-1, -2)
            }
            if (!compact && a.imageUrl.isNotBlank()) {
                val iv = ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(C.mantle)
                    layoutParams = when {
                        listMode -> LinearLayout.LayoutParams(dp(84), dp(84))
                            .apply { rightMargin = dp(12) }
                        hero -> LinearLayout.LayoutParams(-1,
                            dp(MagazinePolicy.heroImageHeightDp))
                            .apply { bottomMargin = dp(10) }
                        magazine -> LinearLayout.LayoutParams(-1,
                            dp(MagazinePolicy.cellImageHeightDp))
                            .apply { bottomMargin = dp(8) }
                        else -> LinearLayout.LayoutParams(-1,
                            dp(LayoutPolicy.cardImageHeightDp))
                            .apply { bottomMargin = dp(10) }
                    }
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
                val when_ = if (a.published > 0)
                    DateUtils.getRelativeTimeSpanString(a.published) else ""
                text = "${if (a.read) "" else "● "}${a.feedTitle} · $when_" +
                    if (a.starred) "  ★" else "" + (tagsByGuid[a.id]?.firstOrNull()?.let { "  #$it" } ?: "")
                setTextColor(if (a.read) C.overlay else C.green); textSize = 12f
                isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            textCol.addView(TextView(this@MainActivity).apply {
                text = a.title; setTextColor(if (a.read) C.subtext else C.text)
                textSize = if (compact) 15f else 17f
                if (!a.read) setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(4), 0, dp(4))
                maxLines = if (compact) 2 else 3
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            if (!compact && (!magazine || hero)) {
                val ex = FeedEngine.excerpt(a.bodyHtml)
                if (ex.isNotBlank()) textCol.addView(TextView(this@MainActivity).apply {
                    text = ex; setTextColor(C.subtext); textSize = 14f
                    maxLines = if (listMode) 2 else 3
                })
            }
            if (!compact) {
                val play = ArticleLinks.find(a.bodyHtml, "Play")
                val trailer = ArticleLinks.find(a.bodyHtml, "Trailer")
                if (play != null || trailer != null) {
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0)
                    }
                    fun chip(label: String, url: String, watch: Boolean) =
                        TextView(this@MainActivity).apply {
                            text = label
                            setTextColor(Color.parseColor(ActionButtonPolicy.textHex))
                            textSize = 14f
                            setTypeface(null, Typeface.BOLD)
                            background = rounded(Color.parseColor(
                                ActionButtonPolicy.colorHex(
                                    if (label.contains("Play")) "Play" else "Trailer")), 10)
                            setPadding(dp(14), dp(8), dp(14), dp(8))
                            layoutParams = LinearLayout.LayoutParams(-2, -2)
                                .apply { rightMargin = dp(8) }
                            isFocusable = false
                            setOnClickListener {
                                selectedPos = rowPos
                                if (watch) openWatch(url)
                                else startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }
                        }
                    play?.let { row.addView(chip("▶ Play", it, watch = true)) }
                    trailer?.let { row.addView(chip("Trailer", it, watch = false)) }
                    textCol.addView(row)
                }
            }
            card.addView(textCol)
            return card
        }
    }
}

/** Background refresh: periodic alarm (off/1h/3h/6h), optional
 *  unmetered-only, quiet notification only for opted-in folders.
 *  No account/cloud. */
object BgRefresh {
    fun schedule(ctx: Context) {
        val prefs = ctx.getSharedPreferences("reader", Context.MODE_PRIVATE)
        val hours = BgPolicy.normalize(prefs.getInt("bgHours", 0))
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            ctx, 42, Intent(ctx, RefreshReceiver::class.java)
                .setAction("ro.ibaciu.reader.REFRESH"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        am.cancel(pi)
        if (hours == 0) return
        am.setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            System.currentTimeMillis() + hours * 3_600_000L,
            hours * 3_600_000L, pi)
    }
}

class RefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            BgRefresh.schedule(context); return
        }
        if (intent?.action != "ro.ibaciu.reader.REFRESH") return
        val prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE)
        if (BgPolicy.normalize(prefs.getInt("bgHours", 0)) == 0) return
        if (prefs.getBoolean("bgUnmetered", false)) {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
                as ConnectivityManager
            @Suppress("DEPRECATION")
            if (cm.activeNetworkInfo?.isConnected != true || cm.isActiveNetworkMetered)
                return
        }
        val pending = goAsync()
        kotlin.concurrent.thread {
            try {
                val store = Store(context)
                val before = store.existingIds()
                val notifyFolders = prefs.getStringSet("notifyFolders", emptySet())
                    ?: emptySet()
                var fresh = 0
                var feeds = store.feeds()
                if (feeds.isEmpty()) {
                    feeds = FeedEngine.parseOpml(FeedEngine.fetch(FeedEngine.OPML_URL))
                    store.replaceFeeds(feeds)
                }
                val notifyRules = store.rules().filter {
                    it.enabled && it.action == "notify" }
                for (feed in feeds) try {
                    FeedEngine.parseFeed(feed, FeedEngine.fetch(feed.xmlUrl)).forEach { a ->
                        if (a.id !in before && (a.folder in notifyFolders ||
                            notifyRules.any { LibraryPolicy.ruleMatches(it, a.title,
                                FeedEngine.excerpt(a.bodyHtml, 800), a.feedTitle) }))
                            fresh++
                        store.upsert(a)
                    }
                } catch (_: Exception) { /* one bad feed must not stop refresh */ }
                // Apply star/tag/mute rules to the refreshed set.
                val rules = store.rules().filter { it.enabled }
                if (rules.isNotEmpty()) {
                    val tags = store.tagsByGuid()
                    store.all().forEach { a ->
                        rules.filter { LibraryPolicy.ruleMatches(it, a.title,
                            FeedEngine.excerpt(a.bodyHtml, 800), a.feedTitle) }
                            .forEach { rule ->
                                when (rule.action) {
                                    "star" -> if (!a.starred) store.setStarred(a.id, true)
                                    "mute" -> if (!a.muted) store.setMuted(a.id, true)
                                    "tag" -> if (rule.value.isNotBlank() &&
                                        rule.value !in (tags[a.id] ?: emptySet()))
                                        store.setTag(a.id, rule.value, true)
                                }
                            }
                    }
                }
                WidgetUpdater.update(context)
                if (fresh > 0) notify(context, fresh)
            } catch (_: Exception) { /* quiet: next alarm retries */ }
            finally { pending.finish() }
        }
    }

    private fun notify(ctx: Context, count: Int) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        nm.createNotificationChannel(NotificationChannel(
            "new-articles", "New articles", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(ctx, "new-articles")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("RSS Reader")
            .setContentText("$count new article${if (count == 1) "" else "s"}")
            .setContentIntent(open).setAutoCancel(true).build()
        try { nm.notify(1001, n) } catch (_: SecurityException) { }
    }
}

/** Home-screen widget (phone): unread count + latest titles for the
 *  configured folder; tap opens the reader. Fire TV has no widgets. */
object WidgetUpdater {
    fun update(ctx: Context) {
        try {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(
                ComponentName(ctx, ReaderWidgetProvider::class.java))
            if (ids.isNotEmpty()) ReaderWidgetProvider().onUpdate(ctx, mgr, ids)
        } catch (_: Exception) { }
    }
    fun views(ctx: Context): RemoteViews {
        val prefs = ctx.getSharedPreferences("reader", Context.MODE_PRIVATE)
        val folder = prefs.getString("widgetFolder", "All") ?: "All"
        val unreadOnly = prefs.getBoolean("widgetUnreadOnly", true)
        val store = Store(ctx)
        var items = store.all().filter { !it.muted }
        if (folder != "All") items = items.filter { it.folder == folder }
        val unread = items.count { !it.read }
        if (unreadOnly) items = items.filter { !it.read }
        // Resource ids by name: the manual kotlinc build has no R class.
        fun id(name: String, type: String) =
            ctx.resources.getIdentifier(name, type, ctx.packageName)
        val views = RemoteViews(ctx.packageName, id("widget_reader", "layout"))
        views.setTextViewText(id("widget_title", "id"),
            "RSS Reader · $unread unread" + if (folder != "All") " · $folder" else "")
        val latest = items.take(3)
        views.setTextViewText(id("widget_items", "id"),
            if (latest.isEmpty()) "All caught up"
            else latest.joinToString("\n") { "• ${it.title}" })
        val open = PendingIntent.getActivity(ctx, 5,
            Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        views.setOnClickPendingIntent(id("widget_root", "id"), open)
        return views
    }
}

class ReaderWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val views = WidgetUpdater.views(ctx)
        ids.forEach { mgr.updateAppWidget(it, views) }
    }
}

/** Widget config: folder + unread-only, same prefs as Options. */
class WidgetConfigActivity : Activity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        widgetId = intent.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val prefs = getSharedPreferences("reader", MODE_PRIVATE)
        val folders = listOf("All") + Store(this).feeds().map { it.folder }
            .distinct().sorted()
        AlertDialog.Builder(this).setTitle("Widget folder")
            .setItems(folders.toTypedArray()) { _, which ->
                AlertDialog.Builder(this).setTitle("Widget shows")
                    .setItems(arrayOf("Unread only", "All articles")) { _, w2 ->
                        prefs.edit().putString("widgetFolder", folders[which])
                            .putBoolean("widgetUnreadOnly", w2 == 0).apply()
                        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                            AppWidgetManager.getInstance(this)
                                .updateAppWidget(widgetId, WidgetUpdater.views(this))
                            setResult(RESULT_OK, Intent().putExtra(
                                AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
                        }
                        finish()
                    }
                    .setOnCancelListener { finish() }.show()
            }
            .setOnCancelListener { finish() }.show()
    }
}
