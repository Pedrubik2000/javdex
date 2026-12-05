package dojo.shelf

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-land-hdpi", sdk = [34])
class ClickTest {
    @get:Rule val compose = createComposeRule()

    @Test fun titleScreenRedrawsAfterToWatch() {
        val app = AppState(FakeNet(), Store(), "good")
        app.title = FakeNet.fakeTitles(1)[0]
        compose.setContent { ShelfApp(app) }
        compose.onNodeWithText("+  TO WATCH").performClick()
        compose.onNodeWithText("✓  TO WATCH").assertExists()
        compose.onNodeWithText("★  RATE").performClick()
        compose.onAllNodesWithText("★").assertCountEquals(5)
    }
}
