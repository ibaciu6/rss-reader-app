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

data class Feed(val title: String, val folder: String, val xmlUrl: String, val htmlUrl: String)
data class Article(
    val id: String, val feedTitle: String, val folder: String, val title: String,
    val link: String, val author: String, val published: Long, val bodyHtml: String,
    val imageUrl: String, var read: Boolean = false, var starred: Boolean = false
)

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

class Store(ctx: Context) : SQLiteOpenHelper(ctx, "reader.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE articles(id TEXT PRIMARY KEY, feed TEXT, folder TEXT, title TEXT,
               link TEXT, author TEXT, published INTEGER, body TEXT, image TEXT,
               read INTEGER DEFAULT 0, starred INTEGER DEFAULT 0)"""
        )
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}

    fun upsert(a: Article) {
        // Preserve read/starred on refresh: INSERT OR IGNORE then update content fields.
        writableDatabase.insertWithOnConflict("articles", null, values(a), SQLiteDatabase.CONFLICT_IGNORE)
        writableDatabase.update("articles", values(a, contentOnly = true), "id=?", arrayOf(a.id))
    }

    private fun values(a: Article, contentOnly: Boolean = false) = ContentValues().apply {
        put("id", a.id); put("feed", a.feedTitle); put("folder", a.folder); put("title", a.title)
        put("link", a.link); put("author", a.author); put("published", a.published)
        put("body", a.bodyHtml); put("image", a.imageUrl)
        if (!contentOnly) { put("read", if (a.read) 1 else 0); put("starred", if (a.starred) 1 else 0) }
    }

    fun all(): List<Article> {
        val out = mutableListOf<Article>()
        readableDatabase.query("articles", null, null, null, null, null, "published DESC").use { c ->
            while (c.moveToNext()) out += Article(
                c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4),
                c.getString(5) ?: "", c.getLong(6), c.getString(7) ?: "", c.getString(8) ?: "",
                c.getInt(9) == 1, c.getInt(10) == 1
            )
        }
        return out
    }

    fun setRead(id: String, read: Boolean) = update(id, "read", read)
    fun setStarred(id: String, starred: Boolean) = update(id, "starred", starred)
    private fun update(id: String, col: String, v: Boolean) {
        writableDatabase.update("articles", ContentValues().apply { put(col, if (v) 1 else 0) }, "id=?", arrayOf(id))
    }
    /** Batch-restore read/starred (Undo). */
    fun setStates(states: Map<String, Pair<Boolean, Boolean>>) {
        val db = writableDatabase; db.beginTransaction()
        try {
            states.forEach { (id, rs) ->
                db.update("articles", ContentValues().apply {
                    put("read", if (rs.first) 1 else 0)
                    put("starred", if (rs.second) 1 else 0)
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
}
