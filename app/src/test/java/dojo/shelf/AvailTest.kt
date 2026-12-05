package dojo.shelf

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private fun rss(code: String) = """<rss xmlns:nyaa="https://sukebei.nyaa.si/xmlns/nyaa"><channel><item><title>[x] $code 1080p</title><nyaa:seeders>7</nyaa:seeders><nyaa:infoHash>h$code</nyaa:infoHash><nyaa:size>2 GiB</nyaa:size></item></channel></rss>"""
private const val EMPTY = """<rss xmlns:nyaa="https://sukebei.nyaa.si/xmlns/nyaa"><channel></channel></rss>"""

class AvailTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun scope() = CoroutineScope(Dispatchers.Default)

    private suspend fun idle(app: AppState) = withTimeout(20_000) { while (app.busy) delay(10) }

    private fun sukebeiCalls(net: FakeNet) = net.calls.count { "sukebei" in it }

    @Test fun ttlRules() {
        var t = 1_000_000L
        val c = AvailCache(null) { t }
        c.put("A", AvailCache.Entry(false, 0, 0, t))
        c.put("B", AvailCache.Entry(true, 2, 9, t))
        t += 5 * 3_600_000L
        assertTrue(c.fresh("A")) // "not yet": good for 6 h
        t += 2 * 3_600_000L
        assertFalse(c.fresh("A"))
        assertTrue(c.fresh("B")) // playable: kept 7 days
        t += 7 * 24 * 3_600_000L
        assertFalse(c.fresh("B"))
        assertFalse(c.fresh("never asked"))
    }

    @Test fun cacheSurvivesARestartAndABadFileStartsEmpty() {
        val f = tmp.newFile("avail.json").also { it.delete() }
        AvailCache(f).apply { put("A-1", AvailCache.Entry(true, 3, 40, System.currentTimeMillis(), rd = true)); flush() }
        assertEquals(3, AvailCache(f).get("A-1")!!.n)
        assertTrue(AvailCache(f).get("A-1")!!.rd)
        f.writeText("{\"A-1\":{\"p\":tr")
        assertNull(AvailCache(f).get("A-1"))
        assertTrue(java.io.File(f.path + ".bad").exists())
    }

    @Test fun queueIsSequentialAndUsesTheCache() = runBlocking {
        val titles = FakeNet.fakeTitles(8)
        val have = setOf(titles[0].code, titles[2].code)
        val net = FakeNet(titles, sukebeiBy = { if (it in have) rss(it) else EMPTY })
        val file = tmp.newFile("avail.json").also { it.delete() }
        val app = AppState(net, Store(), "good", scope = scope(), availFile = file, gapMs = 20)
        app.load()
        idle(app)
        assertEquals(1, net.maxInFlight) // one at a time
        assertEquals(8, sukebeiCalls(net))
        assertEquals(Avail.Playable(1, 7, false), app.availOf(titles[0].code))
        assertEquals(Avail.NotYet, app.availOf(titles[1].code))
        assertEquals(listOf(titles[0], titles[2]), app.playableShown)
        assertEquals(6, app.comingShown.size)
        // a new app (restart) with the same file: nothing is asked again
        val again = AppState(net, Store(), "good", scope = scope(), availFile = file, gapMs = 20)
        again.load()
        idle(again)
        assertEquals(8, sukebeiCalls(net))
        assertEquals(Avail.Playable(1, 7, false), again.availOf(titles[0].code))
    }

    @Test fun newestLoadGoesFirst() = runBlocking {
        val titles = FakeNet.fakeTitles(60)
        val net = FakeNet(titles, sukebeiBy = { EMPTY })
        val app = AppState(net, Store(), "good", scope = scope(), gapMs = 30)
        app.load() // page 1 (24 codes) starts being asked
        app.load(more = true) // page 2 arrives while page 1 is still queued: its codes go first
        val order = net.calls.filter { "sukebei" in it }
        idle(app)
        val all = net.calls.filter { "sukebei" in it }
        val second = titles[24].code
        val firstOfPage1Rest = titles[10].code
        assertTrue(all.indexOfFirst { second in it } < all.indexOfFirst { firstOfPage1Rest in it })
        assertTrue(order.size < 24)
    }

    @Test fun anErrorIsUnknownNotNotYet() = runBlocking {
        val titles = FakeNet.fakeTitles(2)
        val net = FakeNet(titles, sukebeiBy = { "<html><body>Rate limited<br>" }) // not RSS: cannot be read
        val app = AppState(net, Store(), "good", scope = scope(), gapMs = 0, errorPauseMs = 0)
        app.load()
        idle(app)
        assertEquals(Avail.Unknown, app.availOf(titles[0].code))
        assertNull(app.avail.get(titles[0].code)) // nothing stored: asked again next time
    }

    @Test fun staleNotYetIsAskedAgainWhenMyListOpens() = runBlocking {
        val titles = FakeNet.fakeTitles(2)
        var t = 10_000_000L
        val net = FakeNet(titles, sukebeiBy = { EMPTY })
        val store = Store().apply { toggleToWatch(titles[0]) }
        val app = AppState(net, store, "good", scope = scope(), now = { t }, gapMs = 0)
        app.checkToWatch(); idle(app)
        assertEquals(1, sukebeiCalls(net))
        t += 3_600_000L
        app.checkToWatch(); idle(app)
        assertEquals(1, sukebeiCalls(net)) // 1 h later: still good
        t += 6 * 3_600_000L
        app.checkToWatch(); idle(app)
        assertEquals(2, sukebeiCalls(net)) // 7 h: asked again
    }

    @Test fun hideComingFillsTheShelfButStopsAfterFiveExtraPages() = runBlocking {
        val titles = FakeNet.fakeTitles(300)
        val net = FakeNet(titles, sukebeiBy = { EMPTY }) // nothing is on Sukebei
        val app = AppState(net, Store(), "good", scope = scope(), gapMs = 0, hideComing = true)
        app.load()
        idle(app)
        assertEquals(24 * 6, app.items.size) // page 1 + 5 extra, then it stops
        assertTrue(app.playableShown.isEmpty())
        // the "Load more" button still works by hand
        app.load(more = true)
        idle(app)
        assertEquals(24 * 7, app.items.size)
    }

    @Test fun hideComingStopsAsSoonAsTwelvePlayable() = runBlocking {
        val titles = FakeNet.fakeTitles(300)
        // every 2nd title is on Sukebei: 12 of the first page's 24 are enough
        val have = titles.filterIndexed { i, _ -> i % 2 == 0 }.map { it.code }.toSet()
        val net = FakeNet(titles, sukebeiBy = { if (it in have) rss(it) else EMPTY })
        val app = AppState(net, Store(), "good", scope = scope(), gapMs = 0, hideComing = true)
        app.load()
        idle(app)
        assertEquals(24, app.items.size)
        assertEquals(12, app.playableShown.size)
    }

    @Test fun playSheetRdFindShowsOnTheShelf() = runBlocking {
        val net = FakeNet(sukebei = rss("ABC-123"), cachedHashes = setOf("habc-123"))
        val app = AppState(net, Store(), "good", "tok", scope = scope(), rdPause = {}, gapMs = 0)
        val t = FakeNet.fakeTitles(1)[0].copy(code = "ABC-123")
        app.title = t
        app.openPlay(t)
        assertEquals(Avail.Playable(1, 7, true), app.availOf("ABC-123"))
    }

    @Test fun codeMatchingUsesBoundaries() {
        val yes = listOf("ABC-00123" to "ABC-123", "abc00123" to "ABC-123", "h_1234abc00123" to "ABC-123", "ABC_123" to "ABC-123", "ABC.123" to "ABC-123",
            "ABC 123" to "ABC-123", "[grp] ABC-123C 1080p" to "ABC-123", "ABC-123ch" to "ABC-123", "SSIS-100" to "SSIS-100", "+++ [LTX] SNOS-509 x" to "SNOS-509", "FC2 1234567" to "1234567", "FC2-PPV-1234567" to "1234567")
        yes.forEach { (title, code) -> assertTrue("$title should name $code", namesCode(title, code)) }
        val no = listOf("SSIS-1001" to "SSIS-100", "ABC-1234" to "ABC-123", "XABC-123" to "ABC-123", "ABC-12" to "ABC-123", "SSIS-099" to "SSIS-100",
            "91234567" to "1234567")
        no.forEach { (title, code) -> assertFalse("$title should not name $code", namesCode(title, code)) }
    }

    @Test fun threeErrorsInARowStopTheQueueAndTheAutoFill() = runBlocking {
        val net = FakeNet(FakeNet.fakeTitles(40), sukebeiBy = { "<html>oops<br>" })
        val app = AppState(net, Store(), "good", scope = scope(), gapMs = 0, errorPauseMs = 0, hideComing = true)
        app.load()
        idle(app)
        assertEquals(3, sukebeiCalls(net)) // three failures, then it gives up
        assertTrue(app.pending.isEmpty())
        assertEquals(24, app.items.size) // and does not read more pages to ask about
        assertEquals(Avail.Unknown, app.availOf(app.items[0].code))
    }

    @Test fun a429StopsForTenMinutes() = runBlocking {
        var t = 50_000_000L
        val titles = FakeNet.fakeTitles(10)
        val net = FakeNet(titles, sukebeiStatus = 429)
        val app = AppState(net, Store(), "good", scope = scope(), now = { t }, gapMs = 0, errorPauseMs = 0)
        app.enqueue(titles.map { it.code }); idle(app)
        assertEquals(1, sukebeiCalls(net))
        assertTrue(app.pending.isEmpty())
        t += 9 * 60_000L
        app.enqueue(titles.map { it.code }); idle(app)
        assertEquals(1, sukebeiCalls(net)) // still blocked
        t += 2 * 60_000L
        app.enqueue(listOf(titles[0].code)); idle(app)
        assertEquals(2, sukebeiCalls(net)) // 11 min: allowed again
    }

    @Test fun aFailedCheckOverAnOldNotYetShowsUnknown() = runBlocking {
        var t = 10_000_000L
        val titles = FakeNet.fakeTitles(1)
        var ok = true
        val net = FakeNet(titles, sukebeiBy = { if (ok) EMPTY else "<html>x<br>" })
        val app = AppState(net, Store(), "good", scope = scope(), now = { t }, gapMs = 0, errorPauseMs = 0)
        app.enqueue(listOf(titles[0].code)); idle(app)
        assertEquals(Avail.NotYet, app.availOf(titles[0].code))
        ok = false
        t += 7 * 3_600_000L
        app.enqueue(listOf(titles[0].code)); idle(app)
        assertEquals(Avail.Unknown, app.availOf(titles[0].code)) // not the old "not yet"
    }

    @Test fun fileIsWrittenOnceAndOldEntriesAreDropped() = runBlocking {
        val file = tmp.newFile("avail.json").also { it.delete() }
        var t = 100_000_000_000L
        val titles = FakeNet.fakeTitles(5)
        val app = AppState(FakeNet(titles, sukebeiBy = { EMPTY }), Store(), "good", scope = scope(), availFile = file, now = { t }, gapMs = 0)
        app.enqueue(titles.map { it.code }); idle(app)
        assertTrue(file.exists())
        assertEquals(5, AvailCache(file) { t }.let { c -> titles.count { c.get(it.code) != null } })
        assertEquals(0, AvailCache(file) { t + 31 * 24 * 3_600_000L }.let { c -> titles.count { c.get(it.code) != null } }) // older than 30 days: gone
    }

    @Test fun rdMarkCountsOnlyResultsThatNameTheCode() = runBlocking {
        val xml = """<rss xmlns:nyaa="https://sukebei.nyaa.si/xmlns/nyaa"><channel>""" +
            "<item><title>ABC-1234 other</title><nyaa:seeders>99</nyaa:seeders><nyaa:infoHash>hx</nyaa:infoHash><nyaa:size>1 GiB</nyaa:size></item>" +
            "<item><title>ABC-123 real</title><nyaa:seeders>7</nyaa:seeders><nyaa:infoHash>hy</nyaa:infoHash><nyaa:size>1 GiB</nyaa:size></item></channel></rss>"
        val net = FakeNet(sukebei = xml, cachedHashes = setOf("hx", "hy"))
        val app = AppState(net, Store(), "good", "tok", scope = scope(), rdPause = {}, gapMs = 0)
        val t = FakeNet.fakeTitles(1)[0].copy(code = "ABC-123")
        app.title = t
        app.openPlay(t)
        assertEquals(Avail.Playable(1, 7, true), app.availOf("ABC-123")) // the 99-seeder ABC-1234 is not counted
    }
}
