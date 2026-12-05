package dojo.shelf

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Tab { Browse, MyList, Settings }
enum class BTab { Popular, New, Tags }
enum class LTab { ToWatch, Watched, Ratings }

/** One Sukebei result; [cached] null = not checked yet, [torrentId] = the RD torrent a cache check already added. */
data class Hit(val torrent: Torrent, val cached: Boolean? = null, val torrentId: String? = null)

/** Everything the screens show. The suspend functions are what the UI launches (and the tests call directly). */
class AppState(
    val http: Http,
    val store: Store,
    tpdbKey: String = "",
    rdToken: String = "",
    private val persist: (String, String) -> Unit = { _, _ -> },
    private val rdPause: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
) {
    var tpdbKey by mutableStateOf(tpdbKey)
    var rdToken by mutableStateOf(rdToken)

    var tab by mutableStateOf(Tab.Browse)
    var browseTab by mutableStateOf(BTab.Popular)
    var listTab by mutableStateOf(LTab.ToWatch)
    var query by mutableStateOf("")
    var tag by mutableStateOf<String?>(null)

    var items by mutableStateOf(emptyList<Title>())
    var hasMore by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    private var page = 1

    var title by mutableStateOf<Title?>(null)
    var playOpen by mutableStateOf(false)
    var rows by mutableStateOf(emptyList<Hit>())
    var playStatus by mutableStateOf<String?>(null)
    var playError by mutableStateOf<String?>(null)
    var streamUrl by mutableStateOf<String?>(null)

    /** Bumped after every store change so the screens read it again. */
    var storeVersion by mutableIntStateOf(0)
        private set

    private var tpdb = Tpdb(http, tpdbKey)
    private val rd get() = RealDebrid(http, rdToken, rdPause)

    val tagChips get() = items.flatMap { it.tags }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(24).map { it.key }
    val shown get() = tag?.let { t -> items.filter { t in it.tags } } ?: items

    fun saveKeys(tpdbKey: String, rdToken: String) {
        this.tpdbKey = tpdbKey.trim()
        this.rdToken = rdToken.trim()
        tpdb = Tpdb(http, this.tpdbKey)
        persist(this.tpdbKey, this.rdToken)
    }

    fun changeStore(edit: (Store) -> Unit) {
        edit(store)
        storeVersion++
    }

    suspend fun load(more: Boolean = false) {
        if (loading) return
        loading = true
        error = null
        if (!more) {
            page = 1
            items = emptyList()
        }
        try {
            val order = if (browseTab == BTab.New) Order.Added else Order.Released
            // the Tags tab reads three pages at once so there are tags to pick from
            val pages = if (browseTab == BTab.Tags && query.isBlank() && !more) 3 else 1
            repeat(pages) {
                val p = tpdb.browse(order, page++, query)
                items = (items + p.items).distinctBy { it.id }
                hasMore = p.hasMore
            }
        } catch (e: ShelfError) {
            error = e.message
        } catch (e: Exception) {
            error = "Could not read ThePornDB's answer: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            loading = false
        }
    }

    suspend fun openPlay(t: Title) {
        playOpen = true
        rows = emptyList()
        playError = null
        playStatus = "Looking on Sukebei…"
        try {
            rows = Sukebei.search(http, t.code).map { Hit(it) }
        } catch (e: ShelfError) {
            playError = e.message
        }
        playStatus = null
        if (rows.isEmpty() || playError != null) return
        if (rdToken.isBlank()) {
            playError = "No Real-Debrid token: add it in Settings"
            return
        }
        // the best few by seeders: is one of them already on Real-Debrid?
        for (i in 0 until minOf(CHECKED, rows.size)) {
            try {
                val id = rd.cachedId(rows[i].torrent.hash)
                rows = rows.mapIndexed { j, r -> if (j == i) r.copy(cached = id != null, torrentId = id) else r }
            } catch (e: ShelfError) {
                playError = e.message
                return
            }
        }
    }

    suspend fun pick(row: Hit) {
        val t = title ?: return
        playError = null
        playStatus = if (row.cached == true) "Real-Debrid has it: starting…" else "Sending it to Real-Debrid…"
        try {
            streamUrl = rd.streamUrl(row.torrent.hash, row.torrentId) { playStatus = it }
            changeStore { it.played(t) }
        } catch (e: ShelfError) {
            playError = e.message
        }
        playStatus = null
    }

    fun closePlayer(finished: Boolean) {
        streamUrl = null
        if (finished) title?.let { t -> changeStore { it.markWatched(t) } }
    }

    /** Back: closes the top layer; false when there is none. */
    fun back(): Boolean = when {
        streamUrl != null -> { streamUrl = null; true }
        playOpen -> { playOpen = false; true }
        title != null -> { title = null; true }
        else -> false
    }

    companion object {
        const val CHECKED = 6
    }
}
