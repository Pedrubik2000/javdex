package dojo.shelf

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Headless screenshots of the five screens with fake titles and placeholder art (no network, no real covers). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-land-hdpi", sdk = [34])
class ShotsTest {
    @get:Rule val compose = createComposeRule()

    private val titles = FakeNet.fakeTitles(12)
    private val rss = """<rss xmlns:nyaa="https://sukebei.nyaa.si/xmlns/nyaa"><channel>""" + listOf(
        Triple("SSIS-100 1080p.mkv", "4.2 GiB", 312), Triple("SSIS-100 4K HEVC", "11.8 GiB", 144), Triple("[group] SSIS-100 720p", "1.9 GiB", 88),
        Triple("SSIS-100 HD (alt group)", "3.7 GiB", 41), Triple("SSIS-100 FHD mp4", "5.0 GiB", 22), Triple("SSIS-100 remux", "14.6 GiB", 6),
    ).mapIndexed { i, (t, s, n) -> "<item><title>$t</title><nyaa:seeders>$n</nyaa:seeders><nyaa:infoHash>h$i</nyaa:infoHash><nyaa:size>$s</nyaa:size></item>" }.joinToString("") + "</channel></rss>"

    private fun app(): AppState {
        val net = FakeNet(titles, rss, cachedHashes = setOf("h0", "h1", "h2"))
        val store = Store().apply {
            toggleToWatch(titles[2]); toggleToWatch(titles[5]); toggleToWatch(titles[7]); toggleToWatch(titles[10])
            rate(titles[1], 5); played(titles[1], 10); rate(titles[4], 4); played(titles[4], 20); rate(titles[9], 3); played(titles[9], 30)
        }
        return AppState(net, store, "good", "fake-token", rdPause = {})
    }

    private fun shot(name: String, app: AppState) {
        compose.setContent { ShelfApp(app) }
        compose.onRoot().captureRoboImage("C:/dojo/work/shelf/shots/$name.png")
    }

    @Test fun browse() { val a = app(); runBlocking { a.load() }; shot("browse", a) }

    @Test fun title() { val a = app(); a.title = titles[0]; shot("title", a) }

    @Test fun play() { val a = app(); a.title = titles[0].copy(code = "SSIS-100"); runBlocking { a.openPlay(a.title!!) }; shot("play", a) }

    @Test fun myList() { val a = app(); a.tab = Tab.MyList; shot("mylist", a) }

    @Test fun settings() { val a = app(); a.tab = Tab.Settings; shot("settings", a) }

    @Test fun browseError() { val a = AppState(FakeNet(), Store(), ""); runBlocking { a.load() }; shot("browse-nokey", a) }
}
