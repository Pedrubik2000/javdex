package dojo.shelf

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.File
import java.time.LocalDate
import javax.xml.parsers.DocumentBuilderFactory

/** One HTTP call; a fake in the tests. Returns (status code, body). */
fun interface Http {
    suspend fun call(method: String, url: String, headers: Map<String, String>, form: Map<String, String>): Pair<Int, String>
}

object OkHttpLayer : Http {
    private val client = OkHttpClient()

    // network on the IO threads, never the main one
    override suspend fun call(method: String, url: String, headers: Map<String, String>, form: Map<String, String>): Pair<Int, String> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Shelf)")
        headers.forEach { (k, v) -> req.header(k, v) }
        when (method) {
            "POST" -> req.post(FormBody.Builder().apply { form.forEach { add(it.key, it.value) } }.build())
            "DELETE" -> req.delete()
        }
        client.newCall(req.build()).execute().use { it.code to it.body!!.string() }
    }
}

/** Plain-words error the screens show as they are. */
class ShelfError(message: String) : Exception(message)

// ---- ThePornDB ----

data class Title(
    val id: String,
    val code: String,
    val name: String,
    val date: String,
    val poster: String?,
    val minutes: Int,
    val studio: String,
    val actresses: List<String>,
    val tags: List<String>,
)

data class TitlePage(val items: List<Title>, val hasMore: Boolean)

enum class Order(val param: String) { Released("recently_released"), Added("recently_created") }

/** ponytail: no tag filter or popularity sort exists on /jav (probed 2026-12-05): tags filter client-side, "Popular" = newest already released. */
class Tpdb(private val http: Http, private val key: String, private val today: () -> LocalDate = { LocalDate.now() }) {
    private var pastStart: Int? = null

    private suspend fun get(query: String): String {
        if (key.isBlank()) throw ShelfError("No ThePornDB key: add it in Settings")
        val (code, body) = try {
            http.call("GET", "https://api.theporndb.net/jav?$query", mapOf("Authorization" to "Bearer ${key.trim()}", "Accept" to "application/json"), emptyMap())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ShelfError("Could not reach ThePornDB: ${e.message ?: e.javaClass.simpleName}")
        }
        if (code == 401 || code == 403) throw ShelfError("ThePornDB refused the key: check it in Settings")
        if (code !in 200..299) throw ShelfError("ThePornDB answered HTTP $code")
        return body
    }

    suspend fun browse(order: Order, page: Int, query: String = ""): TitlePage {
        val q = if (query.isBlank()) "" else "&q=" + java.net.URLEncoder.encode(query.trim(), "UTF-8")
        // released titles: the list also holds not-yet-released ones first, so start where the past begins
        val p = if (order == Order.Released && query.isBlank()) (pastStart() - 1) / PER_PAGE + page else page
        val parsed = parsePage(get("per_page=$PER_PAGE&page=$p&orderBy=${order.param}$q"))
        return if (order == Order.Released) parsed.copy(items = parsed.items.filter { it.date <= today().toString() }) else parsed
    }

    /** Index (1-based) of the first title released today or earlier, by bisection with one-item pages. */
    private suspend fun pastStart(): Int = pastStart ?: run {
        var lo = 1
        var hi = 10_000
        while (lo < hi) {
            val mid = (lo + hi) / 2
            val d = parsePage(get("per_page=1&page=$mid&orderBy=${Order.Released.param}")).items.firstOrNull()?.date
            if (d == null || d <= today().toString()) hi = mid else lo = mid + 1
        }
        lo.also { pastStart = it }
    }

    companion object {
        const val PER_PAGE = 24

        fun parsePage(body: String): TitlePage {
            val root = JSONObject(body)
            val data = root.optJSONArray("data") ?: JSONArray()
            val items = List(data.length()) { parseTitle(data.getJSONObject(it)) }
            val meta = root.optJSONObject("meta")
            return TitlePage(items, meta != null && meta.optInt("current_page") < meta.optInt("last_page"))
        }

        private fun JSONObject.str(key: String) = if (isNull(key)) null else optString(key).ifBlank { null }

        fun parseTitle(o: JSONObject): Title {
            val code = (o.str("external_id") ?: "").uppercase()
            var name = o.str("title") ?: code
            // TPDB titles read "ABC-123: Name", "ABC-123 - Name" or just "ABC-123"
            if (code.isNotEmpty() && name.startsWith(code, ignoreCase = true)) name = name.drop(code.length).trimStart(':', '-', ' ').ifBlank { code }
            fun names(key: String) = o.optJSONArray(key)?.let { a -> List(a.length()) { a.getJSONObject(it).str("name") }.filterNotNull() }.orEmpty()
            return Title(
                id = o.getString("id"),
                code = code.ifEmpty { name },
                name = name,
                date = o.str("date") ?: "",
                poster = o.str("poster") ?: o.str("image"),
                minutes = o.optInt("duration") / 60,
                studio = o.optJSONObject("site")?.str("name") ?: "",
                actresses = names("performers"),
                tags = names("tags"),
            )
        }
    }
}

// ---- Sukebei (same RSS as Nyaa; adapted from kumahon's NyaaParser) ----

data class Torrent(val title: String, val hash: String, val size: String, val seeders: Int)

object Sukebei {
    fun parseRss(xml: String): List<Torrent> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        val items = doc.getElementsByTagName("item")
        fun Element.text(tag: String) = getElementsByTagName(tag).item(0)?.textContent.orEmpty()
        return List(items.length) { items.item(it) as Element }.mapNotNull { item ->
            val hash = item.text("nyaa:infoHash").lowercase().ifEmpty { return@mapNotNull null }
            Torrent(item.text("title"), hash, item.text("nyaa:size"), item.text("nyaa:seeders").toIntOrNull() ?: 0)
        }
    }

    suspend fun search(http: Http, code: String): List<Torrent> {
        val q = java.net.URLEncoder.encode(code, "UTF-8")
        val (status, body) = try {
            http.call("GET", "https://sukebei.nyaa.si/?page=rss&q=$q&s=seeders&o=desc", emptyMap(), emptyMap())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ShelfError("Could not reach Sukebei: ${e.message ?: e.javaClass.simpleName}")
        }
        if (status !in 200..299) throw ShelfError("Sukebei answered HTTP $status")
        return parseRss(body).sortedByDescending { it.seeders }
    }
}

// ---- Real-Debrid (flow adapted from kumahon's RealDebridImportJob.torrentFiles) ----

class RealDebrid(
    private val http: Http,
    private val token: String,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val stallPolls: Int = 120, // x pollMs
    private val pollMs: Long = 5_000,
) {
    private suspend fun api(method: String, path: String, form: Map<String, String> = emptyMap()): String {
        if (token.isBlank()) throw ShelfError("No Real-Debrid token: add it in Settings")
        val (code, body) = try {
            http.call(method, "https://api.real-debrid.com/rest/1.0$path", mapOf("Authorization" to "Bearer ${token.trim()}"), form)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ShelfError("Could not reach Real-Debrid: ${e.message ?: e.javaClass.simpleName}")
        }
        if (code == 401 || code == 403) throw ShelfError("Real-Debrid refused the token: check it in Settings")
        if (code !in 200..299) throw ShelfError("Real-Debrid $path: HTTP $code ${body.take(120)}")
        return body
    }

    private suspend fun addAndSelect(hash: String): String {
        val id = JSONObject(api("POST", "/torrents/addMagnet", mapOf("magnet" to "magnet:?xt=urn:btih:$hash"))).getString("id")
        try {
            // selecting while RD still converts the magnet fails: wait until it is past magnet_conversion
            var polls = 0
            while (true) {
                val status = info(id).getString("status")
                if (status in DEAD) throw ShelfError("Real-Debrid could not read this magnet ($status)")
                if (status != "magnet_conversion") break
                if (++polls > 20) throw ShelfError("Real-Debrid is slow to read this magnet: try again later")
                pause(1_000)
            }
            api("POST", "/torrents/selectFiles/$id", mapOf("files" to "all"))
        } catch (e: Throwable) { // never leave the torrent behind on RD
            delete(id)
            throw e
        }
        return id
    }

    private suspend fun info(id: String) = JSONObject(api("GET", "/torrents/info/$id"))

    /** Removes a torrent from the RD account; also runs for a cancelled caller, never throws. */
    suspend fun delete(id: String) = withContext(NonCancellable) { runCatching { api("DELETE", "/torrents/delete/$id") }; Unit }

    /**
     * RD turned its instantAvailability off, so "cached" = add the magnet, select the files and see whether it is
     * already "downloaded". A torrent that is not (or a cancelled check) is removed again. Returns the torrent id
     * when cached: the caller must delete it if it does not play it.
     */
    suspend fun cachedId(hash: String): String? {
        val id = addAndSelect(hash)
        var keep = false
        try {
            pause(1_500)
            if (info(id).getString("status") == "downloaded") { keep = true; return id }
            return null
        } finally {
            if (!keep) delete(id)
        }
    }

    /** Direct link of the biggest video of the torrent [hash] (or of the already added [knownId]); waits while RD fetches it. */
    suspend fun streamUrl(hash: String, knownId: String? = null, onStatus: (String) -> Unit = {}): String {
        val id = knownId ?: addAndSelect(hash)
        var polls = 0
        while (true) {
            val info = info(id)
            when (val s = info.getString("status")) {
                "downloaded" -> return playable(info)
                in DEAD -> throw ShelfError("Real-Debrid could not get this torrent ($s): pick another one")
                else -> {
                    onStatus("Real-Debrid is fetching it: $s ${info.optInt("progress")}%")
                    if (++polls > stallPolls) throw ShelfError("Real-Debrid got nothing more of this torrent: pick another one, or try later")
                    pause(pollMs)
                }
            }
        }
    }

    private val video = Regex("""(?i)\.(mkv|mp4|avi|wmv|m2ts|ts|mov|m4v|mpg|mpeg|flv|webm|3gp)$""")

    /** Biggest video first; every link is checked by the file name RD gives, so a .rar or .nfo never reaches the player. */
    private suspend fun playable(info: JSONObject): String {
        val files = info.getJSONArray("files").let { a -> List(a.length()) { a.getJSONObject(it) } }.filter { it.getInt("selected") == 1 }
        val links = info.getJSONArray("links").let { a -> List(a.length()) { a.getString(it) } }
        // ponytail: assumes one link per selected file (RD's usual); a torrent RD packs into an archive has fewer links, then each is tried
        val order = if (links.size == files.size) {
            files.indices.filter { video.containsMatchIn(files[it].getString("path")) }.sortedByDescending { files[it].getLong("bytes") }.map { links[it] }
        } else links
        for (link in order.take(4)) {
            val u = JSONObject(api("POST", "/unrestrict/link", mapOf("link" to link)))
            if (video.containsMatchIn(u.getString("filename"))) return u.getString("download")
        }
        throw ShelfError("This torrent has no video file Real-Debrid can stream (an archive?): pick another one")
    }

    private companion object {
        val DEAD = setOf("magnet_error", "error", "virus", "dead")
    }
}

// ---- Local list: a JSON file, no server ----

data class Saved(
    val title: Title,
    val toWatch: Boolean = false,
    val watched: Boolean = false,
    val rating: Int = 0,
    val played: List<Long> = emptyList(),
)

class Store(private val file: File? = null) {
    private val all = LinkedHashMap<String, Saved>()

    init {
        if (file?.exists() == true) try {
            JSONArray(file.readText()).let { a -> repeat(a.length()) { read(a.getJSONObject(it)).let { s -> all[s.title.id] = s } } }
        } catch (e: Exception) { // a cut or damaged file: keep it for a look and start empty instead of crashing every start
            all.clear()
            file.renameTo(File(file.path + ".bad"))
        }
    }

    fun get(t: Title) = all[t.id] ?: Saved(t)
    fun toWatch() = all.values.filter { it.toWatch }
    fun watched() = all.values.filter { it.watched }.sortedByDescending { it.played.lastOrNull() ?: 0 }
    fun rated() = all.values.filter { it.rating > 0 }.sortedByDescending { it.rating }
    fun history() = all.values.filter { it.played.isNotEmpty() }.sortedByDescending { it.played.last() }

    private fun edit(t: Title, change: (Saved) -> Saved) {
        all[t.id] = change(get(t))
        file?.let { // write beside it, then rename: a crash mid-write leaves the old file whole
            val tmp = File(it.path + ".tmp")
            tmp.writeText(JSONArray(all.values.map { s -> write(s) }).toString())
            java.nio.file.Files.move(tmp.toPath(), it.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }
    }

    fun toggleToWatch(t: Title) = edit(t) { it.copy(toWatch = !it.toWatch) }
    fun markWatched(t: Title) = edit(t) { it.copy(watched = true, toWatch = false) }
    fun rate(t: Title, stars: Int) = edit(t) { it.copy(rating = stars.coerceIn(0, 5), watched = it.watched || stars > 0, toWatch = it.toWatch && stars == 0) }
    fun played(t: Title, at: Long = System.currentTimeMillis()) = edit(t) { it.copy(played = it.played + at) }

    private fun write(s: Saved) = JSONObject()
        .put("id", s.title.id).put("code", s.title.code).put("name", s.title.name).put("date", s.title.date)
        .put("poster", s.title.poster ?: JSONObject.NULL).put("minutes", s.title.minutes).put("studio", s.title.studio)
        .put("actresses", JSONArray(s.title.actresses)).put("tags", JSONArray(s.title.tags))
        .put("toWatch", s.toWatch).put("watched", s.watched).put("rating", s.rating).put("played", JSONArray(s.played))

    private fun read(o: JSONObject): Saved {
        fun list(k: String) = o.getJSONArray(k).let { a -> List(a.length()) { a.getString(it) } }
        val t = Title(
            o.getString("id"), o.getString("code"), o.getString("name"), o.getString("date"),
            if (o.isNull("poster")) null else o.getString("poster"), o.getInt("minutes"), o.getString("studio"), list("actresses"), list("tags"),
        )
        return Saved(t, o.getBoolean("toWatch"), o.getBoolean("watched"), o.getInt("rating"), o.getJSONArray("played").let { a -> List(a.length()) { a.getLong(it) } })
    }
}
