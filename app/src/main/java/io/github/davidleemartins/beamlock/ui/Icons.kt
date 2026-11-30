package io.github.davidleemartins.beamlock.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.dp

// ---------- Icon and glyphs ----------

/** App icon option A: a small CRT TV showing color bars, with one bright beam line. */
@Composable
fun TvIcon(modifier: Modifier) {
    Canvas(modifier) {
        val u = size.minDimension / 100f
        fun r(x: Float, y: Float, w: Float, h: Float, rad: Float, c: Color) =
            drawRoundRect(c, Offset(x * u, y * u), androidx.compose.ui.geometry.Size(w * u, h * u), androidx.compose.ui.geometry.CornerRadius(rad * u))
        r(0f, 0f, 100f, 100f, 30f, Color(0xFF17202A))
        r(21f, 78f, 11f, 5f, 2f, Color(0xFFBDB5A4)); r(68f, 78f, 11f, 5f, 2f, Color(0xFFBDB5A4))
        r(10f, 20f, 80f, 60f, 13f, Color(0xFFECE6D8))
        r(14.5f, 24.5f, 57f, 51f, 9f, Color(0xFF1A1B1E))
        val screen = Path().apply {
            moveTo(21f * u, 28.5f * u); quadraticTo(43f * u, 26.5f * u, 65f * u, 28.5f * u)
            quadraticTo(68.5f * u, 29f * u, 68.5f * u, 32f * u); quadraticTo(70f * u, 50f * u, 68.5f * u, 68f * u)
            quadraticTo(68.5f * u, 71f * u, 65f * u, 71.5f * u); quadraticTo(43f * u, 73.5f * u, 21f * u, 71.5f * u)
            quadraticTo(17.5f * u, 71f * u, 17.5f * u, 68f * u); quadraticTo(16f * u, 50f * u, 17.5f * u, 32f * u)
            quadraticTo(17.5f * u, 29f * u, 21f * u, 28.5f * u); close()
        }
        clipPath(screen) {
            val w = 54f / 7
            Bars.bars.forEachIndexed { i, c -> drawRect(c, Offset((16f + i * w) * u, 26f * u), androidx.compose.ui.geometry.Size((w + 0.2f) * u, 48f * u)) }
            drawRect(Color.White.copy(alpha = 0.5f), Offset(16f * u, 47.6f * u), androidx.compose.ui.geometry.Size(54f * u, 5f * u))
            drawRect(Color.White, Offset(16f * u, 48.8f * u), androidx.compose.ui.geometry.Size(54f * u, 2.4f * u))
        }
        drawCircle(Color(0xFF2A2B2F), 4.4f * u, Offset(80.5f * u, 35f * u))
        drawCircle(Color(0xFF2A2B2F), 3.2f * u, Offset(80.5f * u, 47.5f * u))
        for (y in listOf(58f, 62f, 66f, 70f)) drawLine(Color(0xFFBDB5A4), Offset(76f * u, y * u), Offset(85f * u, y * u), 1.6f * u)
    }
}

internal fun glyph(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    .addPath(PathParser().parsePathString(d).toNodes(), fill = androidx.compose.ui.graphics.SolidColor(Color.Black)).build()

internal val Mic = glyph("mic", "M12 14a3 3 0 0 0 3-3V5a3 3 0 0 0-6 0v6a3 3 0 0 0 3 3zM17 11a5 5 0 0 1-10 0H5a7 7 0 0 0 6 6.92V21h2v-3.08A7 7 0 0 0 19 11z")
internal val MicOff = glyph("micOff", "M19 11h-2a5 5 0 0 1-.6 2.4l1.5 1.5A7 7 0 0 0 19 11zM15 11V5a3 3 0 0 0-5.9-.8L15 10.1zM4.3 3 3 4.3l6 6V11a3 3 0 0 0 4.4 2.6l1.6 1.6A5 5 0 0 1 7 11H5a7 7 0 0 0 6 6.9V21h2v-3.1a7 7 0 0 0 3.5-1.4l3.2 3.2 1.3-1.3z")
