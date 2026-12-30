package ro.ibaciu.reader

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

data class Feed(val title: String, val folder: String, val xmlUrl: String,
                val htmlUrl: String, val sortOrder: Int = 0)
data class Article(
    val id: String, val feedTitle: String, val folder: String, val title: String,
    val link: String, val author: String, val published: Long, val bodyHtml: String,
    val imageUrl: String, var read: Boolean = false, var starred: Boolean = false,
    var muted: Boolean = false
)
data class SavedSearch(val name: String, val query: String, val scope: String)
data class Highlight(val id: Long, val guid: String, val quote: String,
                     val note: String, val color: String, val created: Long)
data class Rule(val id: Long, val keyword: String, val action: String,
                val value: String, val enabled: Boolean = true)

/** Pure tranche-3 policies (tags, rules, saved searches, OPML export,
 *  cache cap). Generic reader patterns, original implementation. */
object LibraryPolicy {
    fun normalizeTag(s: String): String =
        s.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), "-")
            .replace(Regex("[^a-z0-9\\-_]"), "").trim('-')
    val ruleActions = listOf("star", "tag", "mute", "notify")
    fun ruleMatches(rule: Rule, title: String, bodyText: String, feed: String): Boolean {
        if (!rule.enabled || rule.keyword.isBlank()) return false
        val k = rule.keyword.trim()
        return title.contains(k, true) || bodyText.contains(k, true) ||
            feed.contains(k, true)
    }
    /** Saved-search scope: all | unread | starred | folder:X | feed:X | tag:X */
    fun inScope(scope: String, read: Boolean, starred: Boolean,
                folder: String, feed: String, tags: Set<String>): Boolean = when {
        scope == "unread" -> !read
        scope == "starred" -> starred
        scope.startsWith("folder:") -> folder == scope.drop(7)
        scope.startsWith("feed:") -> feed == scope.drop(5)
        scope.startsWith("tag:") -> scope.drop(4) in tags
        else -> true
    }
    fun xmlEscape(s: String): String = s.replace("&", "&amp;")
        .replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    fun buildOpml(feeds: List<Feed>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\">\n")
        sb.append("<head><title>RSS Reader subscriptions</title></head>\n<body>\n")
        feeds.sortedWith(compareBy({ it.folder }, { it.sortOrder }, { it.title }))
            .groupBy { it.folder }.forEach { (folder, fs) ->
                sb.append("<outline text=\"${xmlEscape(folder)}\" title=\"${xmlEscape(folder)}\">\n")
                fs.forEach { f ->
                    sb.append("<outline type=\"rss\" text=\"${xmlEscape(f.title)}\" ")
                    sb.append("title=\"${xmlEscape(f.title)}\" xmlUrl=\"${xmlEscape(f.xmlUrl)}\"")
                    if (f.htmlUrl.isNotBlank())
                        sb.append(" htmlUrl=\"${xmlEscape(f.htmlUrl)}\"")
                    sb.append("/>\n")
                }
                sb.append("</outline>\n")
            }
        sb.append("</body>\n</opml>\n")
        return sb.toString()
    }
    val cacheCapsMb = listOf(16, 32, 64, 128)
    fun nextCacheCap(mb: Int): Int =
        cacheCapsMb[(cacheCapsMb.indexOf(mb).let { if (it < 0) 0 else it } + 1) % cacheCapsMb.size]
    val cacheCapLabels get() = cacheCapsMb.map { "${it}MB" }
    fun cacheCapIndex(mb: Int) = cacheCapsMb.indexOf(mb).let { if (it < 0) 0 else it }
    fun cacheCapAt(index: Int) = cacheCapsMb[index.coerceIn(0, cacheCapsMb.lastIndex)]
    fun normalizeQuote(s: String): String = s.replace(Regex("\\s+"), " ").trim().take(1000)
}

object FeedEngine {
    const val OPML_URL =
        "https://raw.githubusercontent.com/ibaciu6/rss-generator/main/feeds.opml"

    fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "RSSReader/0.1 (Android)")
        c.instanceFollowRedirects = true
        return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    fun parseOpml(xml: String): List<Feed> {
        val feeds = mutableListOf<Feed>(); var folder = "Feeds"
        val p = parser(xml)
        while (p.eventType != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG && p.name == "outline") {
                val type = p.getAttributeValue(null, "type")
                val text = p.getAttributeValue(null, "text") ?: p.getAttributeValue(null, "title") ?: ""
                val xmlUrl = p.getAttributeValue(null, "xmlUrl")
                if (type == "rss" && !xmlUrl.isNullOrBlank()) {
                    feeds += Feed(text, folder, xmlUrl, p.getAttributeValue(null, "htmlUrl") ?: "")
                } else if (text.isNotBlank()) folder = text
            }
            p.next()
        }
        return feeds
    }

    fun parseFeed(feed: Feed, xml: String): List<Article> {
        val out = mutableListOf<Article>(); val p = parser(xml)
        var inItem = false; var tag = ""
        var title = ""; var link = ""; var guid = ""; var author = ""
        var date = ""; var desc = ""; var content = ""; var image = ""
        while (p.eventType != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> {
                    tag = p.name ?: ""
                    if (tag == "item" || tag == "entry") {
                        inItem = true; title = ""; link = ""; guid = ""; author = ""
                        date = ""; desc = ""; content = ""; image = ""
                    } else if (inItem) {
                        when (tag) {
                            "link" -> p.getAttributeValue(null, "href")?.let { if (link.isBlank()) link = it }
                            "enclosure", "thumbnail", "content" ->
                                p.getAttributeValue(null, "url")?.let { if (image.isBlank()) image = it }
                        }
                    }
                }
                XmlPullParser.TEXT -> if (inItem) {
                    val t = p.text ?: ""
                    when (tag) {
                        "title" -> title += t
                        "link" -> if (t.isNotBlank()) link = t.trim()
                        "guid", "id" -> guid += t
                        "author", "creator", "name" -> if (author.isBlank()) author = t.trim()
                        "pubDate", "published", "updated", "date" -> if (date.isBlank()) date = t.trim()
                        "description", "summary" -> desc += t
                        "encoded", "content" -> content += t
                    }
                }
                XmlPullParser.END_TAG -> {
                    if ((p.name == "item" || p.name == "entry") && inItem) {
                        inItem = false
                        val body = content.ifBlank { desc }
                        if (image.isBlank()) image = firstImage(body)
                        val id = guid.trim().ifBlank { link }.ifBlank { feed.xmlUrl + title }
                        if (title.isNotBlank()) out += Article(
                            id, feed.title, feed.folder, stripTags(title).trim(), link.trim(),
                            author, parseDate(date), body, image
                        )
                    }
                    tag = ""
                }
            }
            p.next()
        }
        return out
    }

    private fun parser(xml: String): XmlPullParser {
        val f = XmlPullParserFactory.newInstance(); f.isNamespaceAware = true
        val p = f.newPullParser(); p.setInput(StringReader(xml)); return p
    }

    fun stripTags(s: String): String = s.replace(Regex("<[^>]+>"), " ")
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
        .replace(Regex("\\s+"), " ")

    fun excerpt(html: String, max: Int = 160): String {
        val t = stripTags(html).trim()
        return if (t.length <= max) t else t.take(max).trimEnd() + "…"
    }

    private fun firstImage(html: String): String =
        Regex("""<img[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1) ?: ""

    fun parseDate(s: String): Long {
        if (s.isBlank()) return 0
        val fmts = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz",
            "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd HH:mm:ss"
        )
        for (f in fmts) try {
            return SimpleDateFormat(f, Locale.US).parse(s)?.time ?: 0
        } catch (_: Exception) { }
        return 0
    }
}

class Store(ctx: Context) : SQLiteOpenHelper(ctx, "reader.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE articles(id TEXT PRIMARY KEY, feed TEXT, folder TEXT, title TEXT,
               link TEXT, author TEXT, published INTEGER, body TEXT, image TEXT,
               read INTEGER DEFAULT 0, starred INTEGER DEFAULT 0, muted INTEGER DEFAULT 0)"""
        )
        createLibraryTables(db)
    }
    private fun createLibraryTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS tags(guid TEXT, tag TEXT, PRIMARY KEY(guid,tag))")
        db.execSQL("""CREATE TABLE IF NOT EXISTS saved_searches(
            name TEXT PRIMARY KEY, query TEXT, scope TEXT)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS highlights(
            id INTEGER PRIMARY KEY AUTOINCREMENT, guid TEXT, quote TEXT,
            note TEXT, color TEXT, created INTEGER)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS rules(
            id INTEGER PRIMARY KEY AUTOINCREMENT, keyword TEXT, action TEXT,
            value TEXT, enabled INTEGER DEFAULT 1)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS feeds(
            xmlUrl TEXT PRIMARY KEY, title TEXT, folder TEXT, htmlUrl TEXT,
            sortOrder INTEGER DEFAULT 0)""")
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) {
            try { db.execSQL("ALTER TABLE articles ADD COLUMN muted INTEGER DEFAULT 0") }
            catch (_: Exception) { }
            createLibraryTables(db)
        }
    }

    fun upsert(a: Article) {
        writableDatabase.insertWithOnConflict("articles", null, values(a), SQLiteDatabase.CONFLICT_IGNORE)
        writableDatabase.update("articles", values(a, contentOnly = true), "id=?", arrayOf(a.id))
    }

    private fun values(a: Article, contentOnly: Boolean = false) = ContentValues().apply {
        put("id", a.id); put("feed", a.feedTitle); put("folder", a.folder); put("title", a.title)
        put("link", a.link); put("author", a.author); put("published", a.published)
        put("body", a.bodyHtml); put("image", a.imageUrl)
        if (!contentOnly) {
            put("read", if (a.read) 1 else 0); put("starred", if (a.starred) 1 else 0)
            put("muted", if (a.muted) 1 else 0)
        }
    }

    fun all(): List<Article> {
        val out = mutableListOf<Article>()
        readableDatabase.query("articles", null, null, null, null, null, "published DESC").use { c ->
            val mutedIdx = c.getColumnIndex("muted")
            while (c.moveToNext()) out += Article(
                c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4),
                c.getString(5) ?: "", c.getLong(6), c.getString(7) ?: "", c.getString(8) ?: "",
                c.getInt(9) == 1, c.getInt(10) == 1,
                mutedIdx >= 0 && c.getInt(mutedIdx) == 1
            )
        }
        return out
    }

    fun setRead(id: String, read: Boolean) = update(id, "read", read)
    fun setStarred(id: String, starred: Boolean) = update(id, "starred", starred)
    fun setMuted(id: String, muted: Boolean) = update(id, "muted", muted)
    private fun update(id: String, col: String, v: Boolean) {
        writableDatabase.update("articles", ContentValues().apply { put(col, if (v) 1 else 0) }, "id=?", arrayOf(id))
    }
    /** Batch-restore read/starred/muted (Undo). */
    fun setStates(states: Map<String, Triple<Boolean, Boolean, Boolean>>) {
        val db = writableDatabase; db.beginTransaction()
        try {
            states.forEach { (id, rs) ->
                db.update("articles", ContentValues().apply {
                    put("read", if (rs.first) 1 else 0)
                    put("starred", if (rs.second) 1 else 0)
                    put("muted", if (rs.third) 1 else 0)
                }, "id=?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun existingIds(): Set<String> {
        val out = mutableSetOf<String>()
        readableDatabase.query("articles", arrayOf("id"), null, null, null, null, null)
            .use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
    }
    fun markAllRead(ids: List<String>) {
        val db = writableDatabase; db.beginTransaction()
        try { ids.forEach { db.update("articles", ContentValues().apply { put("read", 1) }, "id=?", arrayOf(it)) }
            db.setTransactionSuccessful() } finally { db.endTransaction() }
    }

    // ---- Tags ----
    fun tagsByGuid(): Map<String, Set<String>> {
        val out = mutableMapOf<String, MutableSet<String>>()
        readableDatabase.query("tags", null, null, null, null, null, "tag").use { c ->
            while (c.moveToNext()) out.getOrPut(c.getString(0)) { mutableSetOf() } += c.getString(1)
        }
        return out
    }
    fun setTag(guid: String, tag: String, on: Boolean) {
        val t = LibraryPolicy.normalizeTag(tag); if (t.isBlank()) return
        if (on) writableDatabase.insertWithOnConflict("tags", null, ContentValues().apply {
            put("guid", guid); put("tag", t) }, SQLiteDatabase.CONFLICT_IGNORE)
        else writableDatabase.delete("tags", "guid=? AND tag=?", arrayOf(guid, t))
    }

    // ---- Saved searches ----
    fun savedSearches(): List<SavedSearch> {
        val out = mutableListOf<SavedSearch>()
        readableDatabase.query("saved_searches", null, null, null, null, null, "name").use { c ->
            while (c.moveToNext()) out += SavedSearch(
                c.getString(0), c.getString(1) ?: "", c.getString(2) ?: "all")
        }
        return out
    }
    fun saveSearch(s: SavedSearch) {
        writableDatabase.insertWithOnConflict("saved_searches", null, ContentValues().apply {
            put("name", s.name); put("query", s.query); put("scope", s.scope)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun deleteSearch(name: String) =
        writableDatabase.delete("saved_searches", "name=?", arrayOf(name))

    // ---- Highlights / notes ----
    fun highlights(): List<Highlight> {
        val out = mutableListOf<Highlight>()
        readableDatabase.query("highlights", null, null, null, null, null, "created DESC").use { c ->
            while (c.moveToNext()) out += Highlight(c.getLong(0), c.getString(1),
                c.getString(2) ?: "", c.getString(3) ?: "", c.getString(4) ?: "yellow",
                c.getLong(5))
        }
        return out
    }
    fun addHighlight(guid: String, quote: String, note: String, color: String = "yellow"): Long =
        writableDatabase.insert("highlights", null, ContentValues().apply {
            put("guid", guid); put("quote", LibraryPolicy.normalizeQuote(quote))
            put("note", note.trim()); put("color", color)
            put("created", System.currentTimeMillis())
        })
    fun deleteHighlight(id: Long) =
        writableDatabase.delete("highlights", "id=?", arrayOf(id.toString()))

    // ---- Rules ----
    fun rules(): List<Rule> {
        val out = mutableListOf<Rule>()
        readableDatabase.query("rules", null, null, null, null, null, "id").use { c ->
            while (c.moveToNext()) out += Rule(c.getLong(0), c.getString(1) ?: "",
                c.getString(2) ?: "star", c.getString(3) ?: "", c.getInt(4) == 1)
        }
        return out
    }
    fun addRule(keyword: String, action: String, value: String): Long =
        writableDatabase.insert("rules", null, ContentValues().apply {
            put("keyword", keyword.trim()); put("action", action)
            put("value", value.trim()); put("enabled", 1)
        })
    fun setRuleEnabled(id: Long, on: Boolean) {
        writableDatabase.update("rules", ContentValues().apply {
            put("enabled", if (on) 1 else 0) }, "id=?", arrayOf(id.toString()))
    }
    fun deleteRule(id: Long) =
        writableDatabase.delete("rules", "id=?", arrayOf(id.toString()))

    // ---- Feeds (app DB is source of truth; OPML export/import) ----
    fun feeds(): List<Feed> {
        val out = mutableListOf<Feed>()
        readableDatabase.query("feeds", null, null, null, null, null,
            "folder, sortOrder, title").use { c ->
            while (c.moveToNext()) out += Feed(c.getString(1) ?: "", c.getString(2) ?: "Feeds",
                c.getString(0), c.getString(3) ?: "", c.getInt(4))
        }
        return out
    }
    fun replaceFeeds(feeds: List<Feed>) {
        val db = writableDatabase; db.beginTransaction()
        try {
            db.delete("feeds", null, null)
            feeds.forEachIndexed { i, f -> db.insertWithOnConflict("feeds", null,
                feedValues(f.copy(sortOrder = if (f.sortOrder == 0) i else f.sortOrder)),
                SQLiteDatabase.CONFLICT_REPLACE) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun upsertFeed(f: Feed) {
        writableDatabase.insertWithOnConflict("feeds", null, feedValues(f),
            SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun deleteFeed(xmlUrl: String) =
        writableDatabase.delete("feeds", "xmlUrl=?", arrayOf(xmlUrl))
    private fun feedValues(f: Feed) = ContentValues().apply {
        put("xmlUrl", f.xmlUrl); put("title", f.title); put("folder", f.folder)
        put("htmlUrl", f.htmlUrl); put("sortOrder", f.sortOrder)
    }
}
