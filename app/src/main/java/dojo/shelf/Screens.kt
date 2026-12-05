@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dojo.shelf

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

@Composable
fun ShelfApp(app: AppState) {
    val scope = rememberCoroutineScope()
    app.storeVersion // read: the screens below redraw after a store change
    if (app.streamUrl != null) return Player(app)
    BoxWithConstraints(Modifier.fillMaxSize().background(Look.ground)) {
        val land = maxWidth > maxHeight
        val nav = @Composable { Nav(app, land) }
        val body = @Composable {
            Box(Modifier.fillMaxSize()) {
                val t = app.title
                if (t != null) TitleScreen(app, t, land) else when (app.tab) {
                    Tab.Browse -> Browse(app)
                    Tab.MyList -> MyList(app)
                    Tab.Settings -> Settings(app)
                }
                if (app.playOpen && t != null) PlaySheet(app, t, land)
            }
        }
        if (land) Row(Modifier.fillMaxSize()) { nav(); body() } else Column(Modifier.fillMaxSize()) { Box(Modifier.weight(1f)) { body() }; nav() }
    }
}

// ---- navigation ----

@Composable
private fun Nav(app: AppState, land: Boolean) {
    val items = listOf(Triple(Tab.Browse, Icons.Default.Home, "Browse"), Triple(Tab.MyList, Icons.Default.Menu, "My list"), Triple(Tab.Settings, Icons.Default.Settings, "Settings"))
    val cell: @Composable (Triple<Tab, ImageVector, String>, Modifier) -> Unit = { (tab, icon, label), m ->
        val on = app.tab == tab
        val c = if (on) Look.accent else Look.muted
        val bar = Modifier.drawBehind {
            if (on) drawRect(Look.accent, size = if (land) Size(3.dp.toPx(), size.height) else Size(size.width, 3.dp.toPx()))
        }
        Column(m.then(bar).clickable { app.tab = tab; app.title = null; app.closePlay() }.padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, label, Modifier.size(24.dp), c)
            Caps(label, 11, c, FontWeight.Medium, 0.9.sp)
        }
    }
    if (land) Column(Modifier.width(92.dp).fillMaxHeight().padding(top = 28.dp), Arrangement.spacedBy(10.dp)) { items.forEach { cell(it, Modifier.fillMaxWidth()) } }
    else Row(Modifier.fillMaxWidth()) { items.forEach { cell(it, Modifier.weight(1f)) } }
}

// ---- pieces ----

private val tints = listOf(0xFF2A1D14, 0xFF1B1B1B, 0xFF121A24, 0xFF22160F, 0xFF172117, 0xFF1F1521).map { Color(it) }

/** A real picture when TPDB gave a url, else a dark block with the code (also what the screenshots show). */
@Composable
fun Poster(t: Title, modifier: Modifier = Modifier, big: Boolean = true, codeSize: Int = if (big) 18 else 9) {
    Box(modifier.background(Brush.verticalGradient(listOf(tints[t.code.hashCode().absoluteValue % tints.size], Color.Black))).clipToBounds()) {
        t.poster?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black)))
        Txt(t.code, codeSize, weight = FontWeight.Bold, mono = true, maxLines = 1, modifier = Modifier.align(Alignment.BottomStart).padding(if (big) 10.dp else 4.dp))
    }
}

@Composable
private fun Stars(n: Int, size: Int = 18, onPick: ((Int) -> Unit)? = null) = Row {
    (1..5).forEach { i ->
        Txt("★", size, if (i <= n) Look.accent else Look.block(16), modifier = (if (onPick != null) Modifier.clickable { onPick(i) }.padding(end = 6.dp, top = 6.dp, bottom = 6.dp) else Modifier.padding(end = 2.dp)))
    }
}

@Composable
private fun Header(title: String, tabs: @Composable () -> Unit = {}, end: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(title, 30, weight = FontWeight.Bold)
        Spacer(Modifier.width(28.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { tabs() }
        Spacer(Modifier.weight(1f))
        end()
    }

@Composable
private fun TabLabel(text: String, on: Boolean, onClick: () -> Unit) =
    Column(Modifier.width(IntrinsicSize.Max).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Caps(text, 14, if (on) Look.text else Look.muted, FontWeight.Medium, 1.1.sp)
        Box(Modifier.padding(top = 5.dp).height(2.dp).fillMaxWidth().background(if (on) Look.accent else Color.Transparent))
    }

@Composable
private fun Notice(text: String, action: String? = null, onAction: () -> Unit = {}) =
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Txt(text, 16, Look.muted)
        if (action != null) Btn(action, true, onClick = onAction, modifier = Modifier.width(220.dp))
    }

// ---- Browse ----

@Composable
private fun Browse(app: AppState) {
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(app.query.isNotBlank()) }
    LaunchedEffect(app.browseTab) { if (app.items.isEmpty() && app.error == null) app.requestLoad() }
    Column(Modifier.fillMaxSize()) {
        Header("Browse", tabs = {
            BTab.entries.forEach { t -> TabLabel(t.name, app.browseTab == t) { app.browseTab = t; app.tag = null; app.requestLoad() } }
        }, end = {
            Btn(if (searching) "Close" else "Search") { searching = !searching; if (!searching && app.query.isNotBlank()) { app.query = ""; app.requestLoad() } }
        })
        if (searching) Row(Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).background(Look.block(14)).padding(14.dp)) {
                if (app.query.isEmpty()) Txt("Code, title or actress", 15, Look.muted)
                BasicTextField(app.query, { app.query = it }, textStyle = TextStyle(Look.text, 15.sp, fontFamily = Look.ui), cursorBrush = SolidColor(Look.accent), singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            Btn("Go", true) { app.requestLoad() }
        }
        if (app.tagChips.isNotEmpty()) LazyRow(Modifier.padding(bottom = 14.dp), contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            item { Chip("All", app.tag == null) { app.tag = null } }
            items(app.tagChips) { t -> Chip(t, app.tag == t) { app.tag = t } }
        }
        val list = app.shown
        when {
            app.error != null && list.isEmpty() -> Notice(app.error!!, if (app.tpdbKey.isBlank()) "Open Settings" else "Try again") { if (app.tpdbKey.isBlank()) app.tab = Tab.Settings else app.requestLoad() }
            app.loading && list.isEmpty() -> Notice("Loading…")
            list.isEmpty() -> Notice(if (app.tag != null) "Nothing tagged \"${app.tag}\" in what is loaded. Load more, or pick another tag." else "ThePornDB has nothing for this.", if (app.hasMore) "Load more" else null) { app.requestLoad(true) }
            else -> Shelves(app, list)
        }
    }
}

/** D "Two shelves": what Sukebei has now (big covers), then what it does not have yet (small, dimmed). */
@Composable
private fun Shelves(app: AppState, list: List<Title>) {
    val playable = app.playableShown
    val coming = app.comingShown
    val checking = list.count { it.code in app.pending }
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 1000
    val big = if (wide) 4 else 6 // spans of a 24-span grid: 6 or 4 big covers per row
    val small = if (wide) 3 else 4
    val full = GridItemSpan(24)
    LazyVerticalGrid(GridCells.Fixed(24), Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item(span = { full }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Caps("Playable now", 18, Look.accent, FontWeight.Medium)
                Spacer(Modifier.width(14.dp))
                Txt(if (app.hideComing && checking > 0) "${playable.size} · checking $checking more…" else "${playable.size} of ${list.size}", 14, Look.muted, mono = true)
                Spacer(Modifier.weight(1f))
                if (app.hideComing) HideSwitch(app)
            }
        }
        items(playable, key = { "p" + it.id }, span = { GridItemSpan(big) }) { t ->
            val a = app.availOf(t.code) as? Avail.Playable ?: return@items // it may have expired since the list was made
            Column(Modifier.clickable { app.title = t }, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Poster(t, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                Txt(t.name, 13, weight = FontWeight.Medium, maxLines = 2, modifier = Modifier.padding(end = 4.dp))
                Txt("${a.best} seeders" + if (a.rd) " · RD ✓" else "", 11, Look.green, mono = true)
            }
        }
        if (app.hideComing && checking > 0) item(span = { GridItemSpan(big) }) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Look.block(6)), Alignment.Center) { Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) { ProgressLine(Modifier.width(90.dp)); Txt("checking $checking more…", 11, Look.muted, mono = true) } }
        }
        if (!app.hideComing) {
            item(span = { full }) {
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Caps("Coming to Sukebei", 18, Look.accent, FontWeight.Medium)
                    Spacer(Modifier.width(14.dp))
                    val notYet = coming.count { app.availOf(it.code) == Avail.NotYet }
                    val unknown = coming.count { app.availOf(it.code) == Avail.Unknown }
                    Txt("$notYet not yet · $checking checking" + (if (unknown > 0) " · $unknown unknown" else "") + " · checked again every 6 h", 14, Look.muted, mono = true)
                    Spacer(Modifier.weight(1f))
                    HideSwitch(app)
                }
            }
            items(coming, key = { "c" + it.id }, span = { GridItemSpan(small) }) { t ->
                val state = app.availOf(t.code)
                Column(Modifier.clickable { app.title = t }, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box {
                        Poster(t, Modifier.fillMaxWidth().aspectRatio(1.5f).alpha(if (state == Avail.Checking) 0.9f else 0.45f), codeSize = 14)
                        if (state == Avail.Checking) ProgressLine(Modifier.align(Alignment.BottomStart).fillMaxWidth())
                    }
                    Txt(if (state == Avail.Checking) "checking…" else if (state == Avail.Unknown) "couldn't check" else t.date, 11, if (state == Avail.Checking) Look.accent else Look.muted, mono = true)
                }
            }
        }
        item(span = { full }) {
            if (app.error != null) Notice(app.error!!)
            else if (app.hasMore) Box(Modifier.padding(vertical = 8.dp)) { Btn(if (app.loading) "Loading…" else "Load more", enabled = !app.loading, modifier = Modifier.width(220.dp)) { app.requestLoad(true) } }
        }
    }
}

/** The thin accent line of a title being checked, on a 12 % track. */
@Composable
private fun ProgressLine(modifier: Modifier = Modifier) = Box(modifier.height(3.dp).background(Look.block(12))) { Box(Modifier.fillMaxWidth(0.4f).height(3.dp).background(Look.accent)) }

@Composable
private fun HideSwitch(app: AppState) = Row(Modifier.clickable { app.toggleHideComing() }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Caps("Hide coming", 13, Look.text, FontWeight.Medium, 1.sp)
    Box(Modifier.width(54.dp).height(28.dp).background(if (app.hideComing) Look.text else Look.block(16)).padding(4.dp)) {
        Box(Modifier.size(20.dp).align(if (app.hideComing) Alignment.CenterEnd else Alignment.CenterStart).background(if (app.hideComing) Look.ground else Look.muted))
    }
}

// ---- Title ----

@Composable
private fun TitleScreen(app: AppState, t: Title, land: Boolean) {
    val saved = app.storeVersion.let { app.store.get(t) } // reads storeVersion here so this screen redraws after a change
    var rating by remember(t.id) { mutableStateOf(saved.rating > 0) }
    val info = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Txt(t.code, 22, Look.accent, FontWeight.Bold, mono = true)
            Txt(t.name, 26, weight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            if (t.date.isNotEmpty()) Txt("Released  ${t.date}", 14, Look.muted)
            if (t.minutes > 0) Txt("Runtime  ${t.minutes / 60} h ${t.minutes % 60} min", 14, Look.muted)
            if (t.studio.isNotEmpty()) Txt("Studio  ${t.studio}", 14, Look.muted)
            Spacer(Modifier.height(14.dp))
            Caps("Actresses")
            Txt(if (t.actresses.isEmpty()) "Not listed" else t.actresses.joinToString(" · "), 15)
            Spacer(Modifier.height(14.dp))
            Caps("Tags")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) { t.tags.forEach { Chip(it) } }
        }
    }
    val actions = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Btn("▶  Play", true, modifier = Modifier.fillMaxWidth()) { app.playOpen = true; app.startPlay(t) }
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Btn(if (saved.toWatch) "✓  To watch" else "+  To watch", modifier = Modifier.weight(1f)) { app.changeStore { it.toggleToWatch(t) } }
                Btn("★  Rate", modifier = Modifier.weight(1f)) { rating = !rating }
            }
            if (rating || saved.rating > 0) Stars(saved.rating, 30) { n -> app.changeStore { it.rate(t, if (n == saved.rating) 0 else n) } }
            if (saved.watched) Txt("Watched", 13, Look.green, mono = true)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Box(Modifier.size(44.dp).background(Look.block(10)).clickable { app.title = null; app.closePlay() }, Alignment.Center) { Icon(Icons.Default.ArrowBack, "Back", tint = Look.text) }
        if (land) Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Poster(t, Modifier.width(250.dp).aspectRatio(2f / 3f))
            Box(Modifier.weight(1f)) { info() }
            Box(Modifier.width(320.dp)) { actions() }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Poster(t, Modifier.width(240.dp).aspectRatio(2f / 3f))
                Box(Modifier.weight(1f)) { info() }
            }
            actions()
        }
    }
}

// ---- Play: Sukebei results, RD cached first ----

@Composable
private fun PlaySheet(app: AppState, t: Title, land: Boolean) {
    val ready = app.rows.filter { it.cached == true }
    val rest = app.rows.filter { it.cached != true }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)).clickable(enabled = false) {}) {
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(if (land) 0.62f else 0.75f).background(Look.ground)) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(Look.accent))
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt("Play ${t.code}", 24, weight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.size(44.dp).background(Look.block(10)).clickable { app.closePlay() }, Alignment.Center) { Icon(Icons.Default.Close, "Close", tint = Look.text) }
                }
                (app.playStatus ?: app.playError)?.let { Txt(it, 14, if (app.playError != null) Look.red else Look.accent) }
                if (app.rows.isEmpty() && app.playStatus == null && app.playError == null) Txt("Sukebei has nothing for ${t.code}.", 15, Look.muted)
                val pick: (Hit) -> Unit = { r -> app.requestPick(r.torrent.hash) }
                if (land) Row(Modifier.weight(1f, false), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) { section("Ready on Real-Debrid · plays now", ready, pick) }
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) { section("Needs download first", rest, pick) }
                } else LazyColumn(Modifier.weight(1f, false), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    section("Ready on Real-Debrid · plays now", ready, pick); section("Needs download first", rest, pick)
                }
                if (app.rows.isNotEmpty()) Txt("Sukebei · ${app.rows.size} results · sorted by RD ready, then seeders", 12, Look.muted)
            }
        }
    }
}

private fun LazyListScope.section(label: String, rows: List<Hit>, pick: (Hit) -> Unit) {
    item { Caps(label, 12, modifier = Modifier.padding(bottom = 6.dp, top = 4.dp)) }
    items(rows, key = { it.torrent.hash }) { r ->
        Row(Modifier.fillMaxWidth().background(Look.block(6)).clickable { pick(r) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Txt(r.torrent.title, 13, mono = true, maxLines = 2)
                Txt("${r.torrent.size} · ${r.torrent.seeders} seeders", 12, Look.muted, mono = true)
            }
            Spacer(Modifier.width(10.dp))
            Box(Modifier.background(if (r.cached == true) Look.green else Look.block(10)).padding(horizontal = 10.dp, vertical = 7.dp)) {
                Caps(if (r.cached == true) "RD cached ✓" else if (r.cached == null) "Not checked" else "Needs download", 11, if (r.cached == true) Look.ground else Look.muted, FontWeight.Medium, 0.9.sp)
            }
        }
    }
}

// ---- My list ----

@Composable
private fun MyList(app: AppState) {
    app.storeVersion // read here so the lists redraw after a change
    LaunchedEffect(Unit) { app.checkToWatch() } // asks Sukebei again about the titles to watch (the 6 h rule decides which)
    val toWatch = app.store.toWatch()
    val watched = app.store.watched()
    val rated = app.store.rated()
    val shown = when (app.listTab) { LTab.ToWatch -> toWatch; LTab.Watched -> watched; LTab.Ratings -> rated }
    Column(Modifier.fillMaxSize()) {
        Header("My list", tabs = {
            TabLabel("To watch · ${toWatch.size}", app.listTab == LTab.ToWatch) { app.listTab = LTab.ToWatch }
            TabLabel("Watched · ${watched.size}", app.listTab == LTab.Watched) { app.listTab = LTab.Watched }
            TabLabel("Ratings", app.listTab == LTab.Ratings) { app.listTab = LTab.Ratings }
        })
        val recent = if (app.listTab == LTab.ToWatch) app.store.history().take(6) else emptyList()
        if (shown.isEmpty() && recent.isEmpty()) return@Column Notice(when (app.listTab) {
            LTab.ToWatch -> "Nothing to watch yet. Open a title and tap To watch."
            LTab.Watched -> "Nothing watched yet. A title lands here once you finish it or rate it."
            LTab.Ratings -> "No ratings yet. Open a title and tap Rate."
        })
        LazyVerticalGrid(GridCells.Adaptive(380.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (app.listTab == LTab.ToWatch) {
                val (now, waiting) = shown.partition { app.availOf(it.title.code) is Avail.Playable }
                if (now.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Caps("Now on Sukebei · ${now.size}", 12, modifier = Modifier.padding(bottom = 4.dp)) }
                items(now, key = { "n" + it.title.id }) { s -> SavedRow(app, s, stars = false) }
                if (waiting.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Caps("Waiting for Sukebei · ${waiting.size}", 12, Look.muted, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)) }
                items(waiting, key = { "w" + it.title.id }) { s -> SavedRow(app, s, stars = false) }
            } else items(shown, key = { "l" + it.title.id }) { s -> SavedRow(app, s, stars = true) }
            if (recent.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { Caps("Recently played", 12, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp)) }
                items(recent, key = { "h" + it.title.id }) { s -> SavedRow(app, s, stars = true) }
            }
        }
    }
}

@Composable
private fun SavedRow(app: AppState, s: Saved, stars: Boolean) {
    val a = if (s.toWatch) app.availOf(s.title.code) else null
    val dim = a != null && a !is Avail.Playable
    Row(Modifier.fillMaxWidth().alpha(if (dim) 0.6f else 1f).background(Look.block(6)).clickable { app.tab = Tab.Browse; app.title = s.title }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Poster(s.title, Modifier.width(56.dp).aspectRatio(2f / 3f), big = false)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Txt(s.title.code, 14, Look.accent, FontWeight.Bold, mono = true)
            Txt(s.title.name, 15, weight = FontWeight.Medium, maxLines = 1)
            Txt(listOfNotNull(s.title.actresses.firstOrNull(), s.title.date.ifEmpty { null }).joinToString(" · "), 12, Look.muted, maxLines = 1)
        }
        when {
            a is Avail.Playable -> Txt("${a.best} seeders" + if (a.rd) " · RD ✓" else "", 11, Look.green, mono = true)
            a == Avail.Checking -> Txt("checking…", 11, Look.accent, mono = true)
            a == Avail.NotYet -> Txt("not yet", 11, Look.muted, mono = true)
            a == Avail.Unknown -> Txt("couldn't check", 11, Look.muted, mono = true)
            stars && s.rating > 0 -> Stars(s.rating, 16)
            s.watched -> Txt("WATCHED", 11, Look.green, mono = true)
        }
    }
}

// ---- Settings ----

@Composable
private fun Settings(app: AppState) {
    var tpdb by remember { mutableStateOf(app.tpdbKey) }
    var rd by remember { mutableStateOf(app.rdToken) }
    var saved by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("Settings")
        Column(Modifier.padding(horizontal = 24.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Field("ThePornDB key", tpdb) { tpdb = it; saved = false }
            Spacer(Modifier.height(18.dp))
            Field("Real-Debrid token", rd) { rd = it; saved = false }
            Spacer(Modifier.height(10.dp))
            Txt("Both are stored on this tablet only, in the app's private storage. Nothing else is sent anywhere.", 13, Look.muted)
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Btn("Save", true, modifier = Modifier.width(160.dp)) { app.saveKeys(tpdb, rd); saved = true }
                if (saved) Txt("Saved.", 14, Look.green, mono = true)
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    Caps(label, 12)
    Box(Modifier.fillMaxWidth().background(Look.block(8)).padding(14.dp)) {
        if (value.isEmpty()) Txt("Paste it here", 15, Look.muted)
        BasicTextField(value, onChange, textStyle = TextStyle(Look.text, 15.sp, fontFamily = Look.mono), cursorBrush = SolidColor(Look.accent), singleLine = true, modifier = Modifier.fillMaxWidth())
    }
}

// ---- Player ----

@Composable
private fun Player(app: AppState) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val player = remember {
        androidx.media3.exoplayer.ExoPlayer.Builder(ctx).build().apply {
            // a file the player cannot play (an archive, a broken stream): say so on the Play sheet, not a black screen
            addListener(object : androidx.media3.common.Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    app.playError = "Could not play this file (${error.errorCodeName}): pick another one"
                    app.closePlayer(false)
                }
            })
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        player.setMediaItem(androidx.media3.common.MediaItem.fromUri(app.streamUrl!!))
        player.prepare()
        player.playWhenReady = true
        // the screen goes away (Home, Recents, screen off): stop the video
        val owner = ctx as? androidx.lifecycle.LifecycleOwner
        val observer = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) player.pause() }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer); player.release() }
    }
    androidx.activity.compose.BackHandler { app.closePlayer(player.duration > 0 && player.currentPosition >= player.duration * 8 / 10) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        androidx.compose.ui.viewinterop.AndroidView({ androidx.media3.ui.PlayerView(it).apply { this.player = player } }, Modifier.fillMaxSize())
        Box(Modifier.padding(16.dp).size(44.dp).background(Look.block(14)).clickable { app.closePlayer(player.duration > 0 && player.currentPosition >= player.duration * 8 / 10) }, Alignment.Center) { Icon(Icons.Default.ArrowBack, "Back", tint = Look.text) }
    }
}
