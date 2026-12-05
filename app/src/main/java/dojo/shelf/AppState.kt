package dojo.shelf

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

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
    val scope: CoroutineScope = CoroutineScope(SupervisorJob()),
    private val persist: (String, String) -> Unit = { _, _ -> },
    private val rdPause: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    availFile: java.io.File? = null,
    now: () -> Long = System::currentTimeMillis,
    private val gapMs: Long = 1_000, // between two Sukebei questions: it rate-limits
    private val errorPauseMs: Long = 2_000,
    hideComing: Boolean = false,
    private val persistHide: (Boolean) -> Unit = {},
) {
    val avail = AvailCache(availFile, now)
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
    private var loadJob: Job? = null
    private var loadGen = 0
    private var checkJob: Job? = null

    // ---- availability: one Sukebei question at a time, newest loads first ----
    var hideComing by mutableStateOf(hideComing)
        private set
    /** Codes waiting for (or in) a Sukebei question: the screens show them as "checking". */
    var pending by mutableStateOf(emptySet<String>())
        private set
    var availVersion by mutableIntStateOf(0)
        private set
    private val queue = ArrayDeque<String>()
    private val failed = HashSet<String>() // the last check of these failed: shown as "couldn't check", whatever an older answer said
    private var blockedUntil = 0L // Sukebei said 429: no questions until then
    private var running = false
    private var worker: Job? = null
    private var extraPages = 0

    fun availOf(code: String): Avail {
        availVersion // redraw when a check ends
        val e = avail.get(code)
        return when {
            code in pending -> Avail.Checking
            code in failed -> Avail.Unknown
            e != null && avail.fresh(code) -> if (e.playable) Avail.Playable(e.n, e.best, e.rd) else Avail.NotYet
            e != null && !e.playable -> Avail.NotYet // older than 6 h: shown as before while it waits to be asked again
            else -> Avail.Unknown
        }
    }

    /** Titles still to ask about go to the FRONT (the newest load first), in the order given. */
    fun enqueue(codes: List<String>) {
        if (avail.nowMs() < blockedUntil) return
        val fresh = codes.distinct().filter { it !in pending && !avail.fresh(it) }
        if (fresh.isEmpty()) return
        queue.addAll(0, fresh)
        pending = pending + fresh
        if (!running) {
            running = true
            worker = scope.launch { runQueue() }
        }
    }

    private suspend fun runQueue() {
        var errors = 0 // in a row
        var gaveUp = false
        try {
            while (queue.isNotEmpty()) {
                val code = queue.removeFirst()
                var pause = gapMs
                try {
                    // the network and the XML parsing stay off the main thread
                    val found = withContext(Dispatchers.Default) { Sukebei.search(http, code).filter { namesCode(it.title, code) } }
                    avail.put(code, AvailCache.Entry(found.isNotEmpty(), found.size, found.maxOfOrNull { it.seeders } ?: 0, avail.nowMs(), avail.get(code)?.rd == true))
                    failed -= code
                    errors = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) { // unknown, NOT "not yet": nothing is stored, it is asked again on the next load
                    failed += code
                    errors++
                    pause = gapMs + errorPauseMs
                    if (e.message.orEmpty().contains("HTTP 429")) { // rate limited: stop for 10 minutes
                        blockedUntil = avail.nowMs() + 10 * 60_000L
                        gaveUp = true
                    } else if (errors >= 3) gaveUp = true // Sukebei is down or unhappy: stop asking
                }
                pending = pending - code
                if (gaveUp) {
                    queue.clear()
                    pending = emptySet()
                }
                availVersion++
                if (gaveUp) break
                kotlinx.coroutines.delay(pause)
            }
        } finally {
            running = false
            avail.flush() // once per run, not per code
        }
        if (!gaveUp) maybeFill()
    }

    /** My list opened: the titles to watch are asked about again (the 6 h rule decides which). */
    fun checkToWatch() = enqueue(store.toWatch().map { it.title.code })

    fun toggleHideComing() {
        hideComing = !hideComing
        persistHide(hideComing)
        extraPages = 0
        if (hideComing) maybeFill()
    }

    /** Shelves of what is loaded (tag filter applied). */
    val playableShown get() = shown.filter { availOf(it.code) is Avail.Playable }
    val comingShown get() = shown.filter { availOf(it.code) !is Avail.Playable }

    /** With HIDE COMING on and few playable titles: read the next page once the checks of this one are done (at most 5 extra pages). */
    private fun maybeFill() {
        if (!hideComing || loading || !hasMore || error != null) return
        if (extraPages >= MAX_EXTRA_PAGES || playableShown.size >= ENOUGH || items.any { it.code in pending }) return
        extraPages++
        requestLoad(true)
    }

    /** For tests: true while a load or a check is going. */
    val busy get() = loadJob?.isActive == true || worker?.isActive == true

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

    /** The UI's way to load: a new load cancels the one still running (a tab switch must not show the old tab's results). */
    fun requestLoad(more: Boolean = false) {
        loadJob?.cancel()
        loadJob = scope.launch { load(more) }
    }

    suspend fun load(more: Boolean = false) {
        val gen = ++loadGen
        loading = true
        error = null
        if (!more) {
            page = 1
            items = emptyList()
            extraPages = 0
        }
        try {
            val order = if (browseTab == BTab.New) Order.Added else Order.Released
            // the Tags tab reads three pages at once so there are tags to pick from
            val pages = if (browseTab == BTab.Tags && query.isBlank() && !more) 3 else 1
            repeat(pages) {
                val p = tpdb.browse(order, page++, query)
                if (gen != loadGen) return
                items = (items + p.items).distinctBy { it.id }
                hasMore = p.hasMore
                enqueue(p.items.map { it.code })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ShelfError) {
            if (gen == loadGen) error = e.message
        } catch (e: Exception) {
            if (gen == loadGen) error = "Could not read ThePornDB's answer: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            if (gen == loadGen) loading = false
        }
        if (gen == loadGen && !running) maybeFill() // everything was in the cache: no check will end to ask for it
    }

    /** Plain words for whatever went wrong. */
    private fun why(e: Exception) = (e as? ShelfError)?.message ?: "Got an answer nobody can read (${e.message ?: e.javaClass.simpleName})"

    fun startPlay(t: Title) {
        checkJob?.cancel()
        pickJob?.cancel()
        checkJob = scope.launch { openPlay(t) }
    }

    private fun setRow(hash: String, change: (Hit) -> Hit) {
        rows = rows.map { if (it.torrent.hash == hash) change(it) else it }
    }

    suspend fun openPlay(t: Title) {
        discardChecked()
        playOpen = true
        playError = null
        playStatus = "Looking on Sukebei…"
        try {
            rows = Sukebei.search(http, t.code).map { Hit(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            playError = why(e)
        }
        playStatus = null
        if (rows.isEmpty() || playError != null) return
        if (rdToken.isBlank()) {
            playError = "No Real-Debrid token: add it in Settings"
            return
        }
        // the best few by seeders: is one of them already on Real-Debrid?
        for (r in rows.take(CHECKED)) {
            val hash = r.torrent.hash
            try {
                val id = rd.cachedId(hash)
                if (id != null) try { coroutineContext.ensureActive() } catch (e: CancellationException) { rd.delete(id); throw e }
                setRow(hash) { it.copy(cached = id != null, torrentId = id) }
                // the shelves show RD ✓ for it, counting only the results that really name this code
                val named = rows.filter { namesCode(it.torrent.title, t.code) }
                if (id != null && named.any { it.torrent.hash == hash }) { avail.markRd(t.code, named.size, named.maxOf { it.torrent.seeders }); failed -= t.code; availVersion++ }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { // this one failed: say so once, go on with the next
                if (playError == null) playError = why(e)
                setRow(hash) { it.copy(cached = false) }
            }
        }
    }

    /** Deletes from Real-Debrid every torrent a cache check kept, except [keep]. */
    private suspend fun discardChecked(keep: String? = null) {
        val ids = rows.mapNotNull { it.torrentId }.filter { it != keep }
        rows = rows.map { if (it.torrentId != null && it.torrentId != keep) it.copy(torrentId = null) else it }
        ids.forEach { rd.delete(it) }
    }

    /** Closes the sheet: stops the check and removes what it left on Real-Debrid. */
    fun closePlay() {
        playOpen = false
        checkJob?.cancel()
        pickJob?.cancel() // a slow pick must not open the player later
        if (rows.any { it.torrentId != null }) scope.launch { discardChecked() }
    }

    private var pickJob: kotlinx.coroutines.Job? = null

    fun requestPick(hash: String) {
        if (playStatus == null) pickJob = scope.launch { pick(hash) } // a second tap while one is working does nothing
    }

    suspend fun pick(hash: String) {
        val t = title ?: return
        if (playStatus != null) return
        playError = null
        playStatus = "Sending it to Real-Debrid…"
        try {
            checkJob?.cancelAndJoin() // its torrent is deleted in the check's own finally; the row is read after it
            val row = rows.firstOrNull { it.torrent.hash == hash } ?: return
            if (row.cached == true) playStatus = "Real-Debrid has it: starting…"
            discardChecked(keep = row.torrentId)
            setRow(hash) { it.copy(torrentId = null) } // the one he plays is his now: closing the sheet must not delete it
            streamUrl = rd.streamUrl(hash, row.torrentId) { playStatus = it }
            changeStore { it.played(t) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            playError = why(e)
        } finally {
            playStatus = null
        }
    }

    fun closePlayer(finished: Boolean) {
        streamUrl = null
        if (finished) title?.let { t -> changeStore { it.markWatched(t) } }
    }

    /** Back: closes the top layer; false when there is none. */
    fun back(): Boolean = when {
        streamUrl != null -> { streamUrl = null; true }
        playOpen -> { closePlay(); true }
        title != null -> { title = null; true }
        else -> false
    }

    companion object {
        const val CHECKED = 6
        const val ENOUGH = 12
        const val MAX_EXTRA_PAGES = 5
    }
}
