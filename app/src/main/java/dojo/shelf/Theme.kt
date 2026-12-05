package dojo.shelf

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter

// The kumapie look (kumapie-tv/DESIGN.md): true black, light blocks, one accent, square, no outlines.
object Look {
    val ground = Color(0xFF000000)
    val text = Color(0xFFF2F2EF)
    val muted = Color(0xFF8D8D88)
    val accent = Color(0xFFFF7A1A)
    val green = Color(0xFF7CC47F)
    val red = Color(0xFFFF6B6B)
    fun block(percent: Int) = Color(0xFFF2F2EF).copy(alpha = percent / 100f)

    val ui = FontFamily(Font(R.font.inter, FontWeight.Normal), Font(R.font.inter, FontWeight.Medium), Font(R.font.inter, FontWeight.Bold))
    val caps = FontFamily(Font(R.font.oswald, FontWeight.Normal), Font(R.font.oswald, FontWeight.Medium))
    val mono = FontFamily(Font(R.font.plexmono_medium, FontWeight.Normal))
}

@Composable
fun Txt(text: String, size: Int = 14, color: Color = Look.text, weight: FontWeight = FontWeight.Normal, mono: Boolean = false, maxLines: Int = Int.MAX_VALUE, modifier: Modifier = Modifier) =
    BasicText(text, modifier, TextStyle(color, size.sp, weight, fontFamily = if (mono) Look.mono else Look.ui, lineHeight = (size * 1.3f).sp), maxLines = maxLines)

/** Oswald caps: section labels (0.14em) and buttons (0.08em). */
@Composable
fun Caps(text: String, size: Int = 12, color: Color = Look.accent, weight: FontWeight = FontWeight.Normal, spacing: TextUnit = 0.14f.em(size), modifier: Modifier = Modifier) =
    BasicText(text.uppercase(), modifier, TextStyle(color, size.sp, weight, fontFamily = Look.caps, letterSpacing = spacing))

private fun Float.em(size: Int) = (this * size).sp

@Composable
fun Btn(text: String, primary: Boolean = false, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val bg = when { !enabled -> Look.block(5); primary -> Look.accent; else -> Look.block(14) }
    val fg = when { !enabled -> Look.muted; primary -> Look.ground; else -> Look.text }
    Box(modifier.background(bg).clickable(enabled = enabled, onClick = onClick).padding(PaddingValues(horizontal = 18.dp, vertical = 14.dp)), Alignment.Center) {
        Caps(text, 14, fg, FontWeight.Medium, 0.08f.em(14))
    }
}

@Composable
fun Chip(text: String, selected: Boolean = false, onClick: (() -> Unit)? = null) {
    val m = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Box(m.background(if (selected) Look.accent else Look.block(10)).padding(horizontal = 14.dp, vertical = 9.dp)) {
        Caps(text, 12, if (selected) Look.ground else Look.text, FontWeight.Medium, 0.08f.em(12))
    }
}

@Composable
fun Icon(icon: ImageVector, description: String, modifier: Modifier = Modifier, tint: Color = Look.text) =
    Image(rememberVectorPainter(icon), description, modifier, colorFilter = ColorFilter.tint(tint))
