package dojo.shelf

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // the two keys the user types in Settings live in app-private prefs, never in the build
        val prefs = getSharedPreferences("shelf", MODE_PRIVATE)
        val app = AppState(
            OkHttpLayer, Store(File(filesDir, "shelf.json")), prefs.getString("tpdb", "").orEmpty(), prefs.getString("rd", "").orEmpty(),
            persist = { tpdb, rd -> prefs.edit().putString("tpdb", tpdb).putString("rd", rd).apply() },
        )
        setContent {
            BackHandler(app.title != null || app.playOpen) { app.back() }
            ShelfApp(app)
        }
    }
}
