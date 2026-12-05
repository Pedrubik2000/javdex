package dojo.shelf

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

private fun resource(name: String) = DataTest::class.java.classLoader!!.getResource(name)!!.readText()

class DataTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun parsesTpdbFixture() {
        val page = Tpdb.parsePage(resource("tpdb_jav.json"))
        assertEquals(3, page.items.size)
        assertTrue(page.hasMore)
        val a = page.items[0]
        assertEquals("ABC-123", a.code)
        assertEquals("Sample title one", a.name)
        assertEquals("https://img.example/abc123.jpg", a.poster)
        assertEquals(130, a.minutes)
        assertEquals("Studio Placeholder", a.studio)
        assertEquals(listOf("Actress A", "Actress B"), a.actresses)
        assertEquals(listOf("Drama", "Office"), a.tags)
        assertEquals("Sample title two", page.items[1].name)
        assertEquals("https://img.example/def456-wide.jpg", page.items[1].poster) // falls back to the wide image
        assertEquals("GHI-789", page.items[2].name)
        assertNull(page.items[2].poster)
    }

    @Test fun tpdbErrorsSayWhatIsWrong() {
        fun msg(key: String): String = try { runBlocking { Tpdb(FakeNet(), key).browse(Order.Added, 1) }; "" } catch (e: ShelfError) { e.message!! }
        assertEquals("No ThePornDB key: add it in Settings", msg(""))
        assertEquals("ThePornDB refused the key: check it in Settings", msg("bad"))
    }

    @Test fun releasedSkipsTitlesNotOutYet() = runBlocking {
        val net = FakeNet(FakeNet.fakeTitles(100, future = 37))
        val tpdb = Tpdb(net, "good") { LocalDate.of(2026, 12, 5) }
        val first = tpdb.browse(Order.Released, 1)
        assertTrue(first.items.isNotEmpty() && first.items.all { it.date <= "2026-12-05" })
        assertEquals("2026-11-28", first.items.first().date) // the newest title already out
        assertEquals(24, first.items.size) // a full page: the server filtered, not the app
        assertEquals(1, net.calls.count { "recently_released" in it }) // one call, no search for where today starts
        val added = tpdb.browse(Order.Added, 1) // New keeps TPDB's own order
        assertEquals("id-0", added.items.first().id)
    }

    @Test fun searchPassesTheQuery() = runBlocking {
        val net = FakeNet(FakeNet.fakeTitles(30))
        val r = Tpdb(net, "good").browse(Order.Released, 1, "actress c")
        assertTrue(r.items.isNotEmpty() && r.items.all { "Actress C" in it.actresses })
    }

    @Test fun parsesSukebeiRss() {
        val r = Sukebei.parseRss(resource("sukebei_rss.xml"))
        assertEquals(2, r.size) // the item without a hash is dropped
        assertEquals(Torrent("[Group] ABC-123 Sample title 720p", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa1", "1.9 GiB", 4), r[0])
        assertEquals("ABC-123 1080p & extras", r[1].title)
        assertEquals(88, runBlocking { Sukebei.search(FakeNet(sukebei = resource("sukebei_rss.xml")), "ABC-123") }.first().seeders) // best seeded first
    }

    @Test fun cachedCheckKeepsCachedAndDeletesTheRest() = runBlocking {
        val net = FakeNet(cachedHashes = setOf("hot"))
        val rd = RealDebrid(net, "tok", pause = {})
        assertEquals("hot", rd.cachedId("hot"))
        assertNull(rd.cachedId("cold"))
        assertTrue(net.calls.any { it.startsWith("DELETE") && it.endsWith("/torrents/delete/cold") })
        assertFalse(net.calls.any { it.endsWith("/torrents/delete/hot") })
    }

    @Test fun streamUrlPicksTheBiggestVideo() = runBlocking {
        val net = FakeNet(cachedHashes = setOf("hot"))
        val url = RealDebrid(net, "tok", pause = {}).streamUrl("hot")
        assertEquals("https://dl.example/L2.mkv", url) // /big.mkv: biggest video, not the .nfo
    }

    @Test fun streamUrlWaitsThenGivesUp() = runBlocking {
        val net = FakeNet() // never cached
        val seen = mutableListOf<String>()
        try { RealDebrid(net, "tok", pause = {}, stallPolls = 3).streamUrl("cold") { seen += it }; fail() } catch (e: ShelfError) {
            assertTrue(e.message!!.contains("got nothing more"))
        }
        assertEquals("Real-Debrid is fetching it: downloading 12%", seen.first())
    }

    @Test fun rdErrorsSayWhatIsWrong() = runBlocking {
        try { RealDebrid(FakeNet(), "", pause = {}).cachedId("x"); fail() } catch (e: ShelfError) { assertEquals("No Real-Debrid token: add it in Settings", e.message) }
        try { RealDebrid(FakeNet(), "tok", pause = {}).streamUrl("x", knownId = "x", onStatus = {}) ; fail() } catch (e: ShelfError) { assertTrue(e.message!!.startsWith("Real-Debrid got nothing")) }
    }

    @Test fun storeKeepsListsOnDisk() {
        val file = tmp.newFile("shelf.json").also { it.delete() }
        val t = FakeNet.fakeTitles(3)
        Store(file).apply {
            toggleToWatch(t[0]); toggleToWatch(t[1]); toggleToWatch(t[1]) // t1 on, then off again
            rate(t[2], 4)
            played(t[0], 100); played(t[2], 200)
        }
        val s = Store(file) // a fresh start reads the file
        assertEquals(listOf(t[0]), s.toWatch().map { it.title })
        assertEquals(listOf(t[2]), s.watched().map { it.title }) // rating marks it watched
        assertEquals(4, s.get(t[2]).rating)
        assertEquals(listOf(t[2], t[0]), s.history().map { it.title }) // newest play first
        s.markWatched(t[0])
        assertTrue(s.get(t[0]).watched && !s.get(t[0]).toWatch)
        assertEquals(0, s.get(t[1]).rating) // an unknown title reads as empty
    }

    @Test fun appPlayFlowListsCachedFirstAndStreams() = runBlocking {
        val torrents = Sukebei.parseRss(resource("sukebei_rss.xml"))
        val net = FakeNet(FakeNet.fakeTitles(2), resource("sukebei_rss.xml"), cachedHashes = setOf(torrents[0].hash))
        val app = AppState(net, Store(), "good", "tok", rdPause = {})
        val t = FakeNet.fakeTitles(1).first().copy(code = "ABC-123")
        app.title = t
        app.openPlay(t)
        assertEquals(listOf(false, true), app.rows.map { it.cached }) // 88 seeders but cold, 4 seeders cached
        val hot = app.rows.first { it.cached == true }
        app.pick(hot.torrent.hash)
        assertEquals("https://dl.example/L2.mkv", app.streamUrl)
        assertEquals(1, app.store.get(t).played.size)
        app.closePlayer(finished = true)
        assertTrue(app.store.get(t).watched)
    }

    @Test fun badListFileIsKeptAndTheAppStartsEmpty() {
        val file = tmp.newFile("shelf.json").also { it.writeText("[{\"id\":\"x\",\"code") } // cut mid-write
        val s = Store(file)
        assertTrue(s.toWatch().isEmpty())
        assertTrue(java.io.File(file.path + ".bad").exists() && !file.exists())
        s.toggleToWatch(FakeNet.fakeTitles(1)[0]) // and it works again
        assertEquals(1, Store(file).toWatch().size)
    }

    @Test fun cancelledCheckDeletesItsTorrent() = runBlocking {
        val net = FakeNet(cachedHashes = setOf("hot"))
        try { RealDebrid(net, "tok", pause = { throw kotlinx.coroutines.CancellationException("closed") }).cachedId("hot"); fail() } catch (e: kotlinx.coroutines.CancellationException) {}
        assertTrue(net.calls.any { it.endsWith("/torrents/delete/hot") })
    }

    @Test fun failedSelectDeletesTheTorrentAndTheCheckGoesOn() = runBlocking {
        val net = FakeNet(failSelect = true)
        try { RealDebrid(net, "tok", pause = {}).cachedId("cold"); fail() } catch (e: ShelfError) {}
        assertTrue(net.calls.any { it.endsWith("/torrents/delete/cold") })
        val app = AppState(FakeNet(FakeNet.fakeTitles(1), resource("sukebei_rss.xml"), failSelect = true), Store(), "good", "tok", rdPause = {})
        app.openPlay(FakeNet.fakeTitles(1)[0]) // does not throw: every row is marked "needs download", the error is shown
        assertEquals(listOf(false, false), app.rows.map { it.cached })
        assertTrue(app.playError!!.contains("selectFiles"))
    }

    @Test fun selectWaitsForMagnetConversion() = runBlocking {
        val net = FakeNet(cachedHashes = setOf("hot"), converting = 2)
        RealDebrid(net, "tok", pause = {}).cachedId("hot")
        val select = net.calls.indexOfFirst { "selectFiles" in it }
        assertTrue(net.calls.take(select).count { "/torrents/info/" in it } >= 3)
    }

    @Test fun archiveIsNeverHandedToThePlayer() = runBlocking {
        val net = FakeNet(cachedHashes = setOf("hot"), rdInfo = { """{"status":"downloaded","files":[{"path":"/a.part1","bytes":9,"selected":1},{"path":"/b.part2","bytes":9,"selected":1}],"links":["Lrar"]}""" })
        try { RealDebrid(net, "tok", pause = {}).streamUrl("hot"); fail() } catch (e: ShelfError) { assertTrue(e.message!!.contains("no video file")) }
    }

    @Test fun unreadableSukebeiPageIsAnErrorNotACrash() = runBlocking {
        val app = AppState(FakeNet(sukebei = "<html><body>Please wait<br>"), Store(), "good", "tok", rdPause = {})
        app.openPlay(FakeNet.fakeTitles(1)[0])
        assertTrue(app.playError!!.startsWith("Got an answer nobody can read"))
    }

    @Test fun pickingDeletesTheOtherCheckedTorrentsAndClosingDeletesAll() = runBlocking {
        val torrents = Sukebei.parseRss(resource("sukebei_rss.xml"))
        val net = FakeNet(sukebei = resource("sukebei_rss.xml"), cachedHashes = torrents.map { it.hash }.toSet())
        val app = AppState(net, Store(), "good", "tok", scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined), rdPause = {})
        val t = FakeNet.fakeTitles(1)[0]
        app.title = t
        app.openPlay(t) // both cached, both kept on RD
        assertEquals(2, app.rows.count { it.torrentId != null })
        app.pick(torrents[0].hash) // torrents[0] has 4 seeders: the second row
        assertTrue(net.calls.any { it.endsWith("/torrents/delete/${torrents[1].hash}") })
        assertFalse(net.calls.any { it.endsWith("/torrents/delete/${torrents[0].hash}") })
        app.closePlayer(false)
        app.openPlay(t)
        net.calls.clear()
        app.closePlay()
        assertEquals(2, net.calls.count { it.contains("/torrents/delete/") })
    }

    @Test fun secondTapWhileWorkingIsIgnored() = runBlocking {
        val net = FakeNet(sukebei = resource("sukebei_rss.xml"), cachedHashes = emptySet())
        val app = AppState(net, Store(), "good", "tok", rdPause = {})
        app.title = FakeNet.fakeTitles(1)[0]
        app.openPlay(app.title!!)
        app.playStatus = "busy"
        val before = net.calls.size
        app.pick(app.rows[0].torrent.hash)
        assertEquals(before, net.calls.size) // nothing new was sent
        assertEquals("busy", app.playStatus)
    }

    @Test fun newLoadCancelsTheOldOne() = runBlocking {
        val titles = FakeNet.fakeTitles(30).reversed() // New (TPDB order) starts with id-29, Popular with id-0
        val net = FakeNet(titles, lag = { if ("recently_released" in it) 300 else 0 })
        val app = AppState(net, Store(), "good", scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined))
        app.requestLoad() // Popular: slow
        app.browseTab = BTab.New
        app.requestLoad() // New: fast, must win
        kotlinx.coroutines.delay(800)
        assertEquals("id-29", app.items.first().id)
        assertFalse(app.loading)
    }

    @Test fun appBrowseShowsTagsAndFilters() = runBlocking {
        val app = AppState(FakeNet(FakeNet.fakeTitles(40)), Store(), "good")
        app.browseTab = BTab.Tags
        app.load()
        assertEquals(40, app.items.size.coerceAtMost(40)) // 3 pages of 24, only 40 exist
        assertTrue("Drama" in app.tagChips)
        app.tag = "Drama"
        assertTrue(app.shown.isNotEmpty() && app.shown.all { "Drama" in it.tags })
        val noKey = AppState(FakeNet(), Store(), "")
        noKey.load()
        assertEquals("No ThePornDB key: add it in Settings", noKey.error)
    }
}
