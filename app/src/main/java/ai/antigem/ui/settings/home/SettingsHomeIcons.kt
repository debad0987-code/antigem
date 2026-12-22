// Original Settings symbols. Uniform strokes follow Eta 0fbbd4b ChatActionIcons.kt (GPL-3.0).
package ai.antigem.ui.settings.home

import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Single-weight outlines on the same 24 dp grid, without a surrounding tile. */
internal object SettingsHomeIcons {
    private fun icon(name: String, draw: PathBuilder.() -> Unit) =
        ImageVector.Builder("Settings$name", 24.dp, 24.dp, 24f, 24f).apply {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) { draw() }
        }.build()

    private fun PathBuilder.box(x: Float, y: Float, w: Float, h: Float, r: Float) {
        val right = x + w
        val bottom = y + h
        moveTo(x + r, y)
        horizontalLineTo(right - r)
        quadTo(right, y, right, y + r)
        verticalLineTo(bottom - r)
        quadTo(right, bottom, right - r, bottom)
        horizontalLineTo(x + r)
        quadTo(x, bottom, x, bottom - r)
        verticalLineTo(y + r)
        quadTo(x, y, x + r, y)
        close()
    }

    private fun PathBuilder.ring(x: Float, y: Float, r: Float) {
        val d = r * .552285f
        moveTo(x + r, y)
        curveTo(x + r, y + d, x + d, y + r, x, y + r)
        curveTo(x - d, y + r, x - r, y + d, x - r, y)
        curveTo(x - r, y - d, x - d, y - r, x, y - r)
        curveTo(x + d, y - r, x + r, y - d, x + r, y)
        close()
    }

    val Sidebar = icon("Sidebar") {
        box(2.5f, 4f, 19f, 16f, 3f)
        moveTo(9f, 4f); verticalLineTo(20f)
        moveTo(5.5f, 8f); horizontalLineTo(6f)
    }
    val Jump = icon("Jump") {
        moveTo(12f, 3f); verticalLineTo(16f)
        moveTo(6f, 10f); lineTo(12f, 16f); lineTo(18f, 10f)
        moveTo(5f, 21f); horizontalLineTo(19f)
    }
    val Order = icon("Order") {
        for (y in listOf(6f, 12f, 18f)) {
            moveTo(4f, y); horizontalLineTo(5f)
            moveTo(9f, y); horizontalLineTo(20f)
        }
    }
    val Link = icon("Link") {
        moveTo(9f, 15f); lineTo(15f, 9f)
        moveTo(14f, 14f); lineTo(9f, 19f); curveTo(4f, 24f, -1f, 16f, 4f, 12f)
        lineTo(7f, 9f)
        moveTo(10f, 10f); lineTo(15f, 5f); curveTo(20f, 0f, 25f, 8f, 20f, 12f)
        lineTo(17f, 15f)
    }
    val Clock = icon("Clock") {
        ring(12f, 12f, 9.25f)
        moveTo(12f, 6f); verticalLineTo(12f); lineTo(16f, 14.5f)
    }
    val Math = icon("Math") {
        moveTo(3f, 4f); verticalLineTo(20f); horizontalLineTo(21f)
        moveTo(5f, 14f); curveTo(8f, 14f, 9f, 6f, 12f, 6f)
        curveTo(15f, 6f, 16f, 14f, 20f, 14f)
    }
    val Slash = icon("Slash") {
        moveTo(7f, 7f); lineTo(2f, 12f); lineTo(7f, 17f)
        moveTo(17f, 7f); lineTo(22f, 12f); lineTo(17f, 17f)
        moveTo(14f, 4f); lineTo(10f, 20f)
    }
    val Pills = icon("Pills") {
        box(3f, 7f, 18f, 10f, 5f)
        for (x in listOf(8f, 12f, 16f)) ring(x, 12f, .55f)
    }
    val Add = icon("Add") {
        moveTo(12f, 4f); verticalLineTo(20f)
        moveTo(4f, 12f); horizontalLineTo(20f)
    }
    val Store = icon("Store") {
        box(4f, 7f, 16f, 14f, 3f)
        moveTo(8f, 10f); verticalLineTo(6f); curveTo(8f, 1f, 16f, 1f, 16f, 6f)
        verticalLineTo(10f)
    }
    val Power = icon("Power") {
        box(2f, 6.5f, 17f, 11f, 2.5f)
        moveTo(22f, 10f); verticalLineTo(14f)
        moveTo(6f, 10f); verticalLineTo(14f)
        moveTo(9.5f, 10f); verticalLineTo(14f)
    }

    val TextSize = icon("TextSize") {
        moveTo(2f,19f); lineTo(8f,4f); lineTo(14f,19f)
        moveTo(4f,14f); horizontalLineTo(12f)
        moveTo(16f,7f); horizontalLineTo(22f)
        moveTo(19f,7f); verticalLineTo(19f)
        moveTo(16f,19f); horizontalLineTo(22f)
    }
    val Font = icon("Font") {
        moveTo(3f,7f); verticalLineTo(4f); horizontalLineTo(21f); verticalLineTo(7f)
        moveTo(12f,4f); verticalLineTo(20f); moveTo(7f,20f); horizontalLineTo(17f)
    }
    val Wallpaper = icon("Wallpaper") {
        box(3f, 3.5f, 18f, 17f, 3f)
        ring(8f, 8.5f, 1.5f)
        moveTo(3f, 17f); lineTo(8.5f, 12.5f); lineTo(12f, 15.5f)
        moveTo(10f, 17.5f); lineTo(17f, 10.5f); lineTo(21f, 14.5f)
    }
    val Glass = icon("Glass") {
        box(6f,3f,15f,15f,3f)
        moveTo(3f,9f); verticalLineTo(18f); quadTo(3f,21f,6f,21f); horizontalLineTo(15f)
        moveTo(9f,11f); lineTo(14f,6f); moveTo(12f,14f); lineTo(17f,9f)
    }
    val Paw = icon("Paw") {
        ring(4f,10f,1.6f); ring(9f,6f,1.8f); ring(15f,6f,1.8f); ring(20f,10f,1.6f)
        moveTo(12f,11f); curveTo(8f,11f,2f,21f,8f,21f)
        quadTo(12f,19f,16f,21f); curveTo(22f,21f,16f,11f,12f,11f)
    }
    val Appearance = icon("Appearance") {
        moveTo(3f, 7f)
        horizontalLineTo(6f)
        ring(9f, 7f, 3f)
        moveTo(12f, 7f)
        horizontalLineTo(21f)
        moveTo(3f, 17f)
        horizontalLineTo(12f)
        ring(15f, 17f, 3f)
        moveTo(18f, 17f)
        horizontalLineTo(21f)
    }

    val Theme = icon("Theme") {
        moveTo(12f, 2.5f)
        curveTo(6.5f, 2.5f, 2.5f, 6.5f, 2.5f, 12f)
        curveTo(2.5f, 17.5f, 7f, 21.5f, 12f, 21.5f)
        curveTo(16.8f, 21.5f, 10.4f, 15f, 16f, 15f)
        horizontalLineTo(17.5f)
        curveTo(24.8f, 15f, 21.5f, 2.5f, 12f, 2.5f)
        close()
        ring(7f, 13f, .5f)
        ring(8.5f, 8.5f, .5f)
        ring(13f, 7f, .5f)
        ring(17f, 10f, .5f)
    }

    val Chat = icon("Chat") {
        moveTo(6f, 3.5f)
        horizontalLineTo(14f)
        quadTo(17f, 3.5f, 17f, 6.5f)
        verticalLineTo(11f)
        quadTo(17f, 14f, 14f, 14f)
        horizontalLineTo(7.5f)
        lineTo(2.5f, 17.5f)
        verticalLineTo(7f)
        quadTo(2.5f, 3.5f, 6f, 3.5f)
        close()
        moveTo(9f, 18f)
        horizontalLineTo(16.5f)
        lineTo(21.5f, 21f)
        verticalLineTo(9f)
        moveTo(7f, 8.7f)
        horizontalLineTo(12.5f)
    }

    val Alerts = icon("Alerts") {
        moveTo(12f, 2f)
        verticalLineTo(4f)
        moveTo(12f, 4f)
        curveTo(4f, 4f, 7.5f, 12f, 4f, 16f)
        quadTo(3.5f, 17.5f, 5.5f, 17.5f)
        horizontalLineTo(18.5f)
        quadTo(20.5f, 17.5f, 20f, 16f)
        curveTo(16.5f, 12f, 20f, 4f, 12f, 4f)
        close()
        moveTo(10f, 20.5f)
        quadTo(12f, 22.5f, 14f, 20.5f)
    }

    val Agents = icon("Agents") {
        box(4f, 6.5f, 16f, 13f, 3.5f)
        moveTo(12f, 6.5f)
        verticalLineTo(2.5f)
        moveTo(2f, 11.5f)
        verticalLineTo(15f)
        moveTo(22f, 11.5f)
        verticalLineTo(15f)
        moveTo(9f, 12f)
        verticalLineTo(14f)
        moveTo(15f, 12f)
        verticalLineTo(14f)
    }

    val Voice = icon("Voice") {
        for ((i, half) in listOf(2f, 6f, 9f, 5f, 2f).withIndex()) {
            moveTo(3f + i * 4.5f, 12f - half)
            verticalLineTo(12f + half)
        }
    }

    val Teams = icon("Teams") {
        ring(9f, 8f, 3.6f)
        moveTo(2f, 19.5f)
        curveTo(2f, 12.5f, 16f, 12.5f, 16f, 19.5f)
        moveTo(16f, 4.8f)
        curveTo(20f, 5.5f, 20f, 10.5f, 16f, 11.2f)
        moveTo(18f, 14.8f)
        quadTo(22f, 16f, 22f, 19.5f)
    }

    val Terminal = icon("Terminal") {
        box(2.5f, 4f, 19f, 16f, 3f)
        moveTo(7f, 9f)
        lineTo(10f, 12f)
        lineTo(7f, 15f)
        moveTo(13f, 15f)
        horizontalLineTo(17f)
    }

    val Connections = icon("Connections") {
        moveTo(11f, 16f)
        horizontalLineTo(5f)
        quadTo(2.5f, 16f, 2.5f, 13.5f)
        verticalLineTo(6.5f)
        quadTo(2.5f, 4f, 5f, 4f)
        horizontalLineTo(16f)
        quadTo(18.5f, 4f, 18.5f, 6.5f)
        moveTo(9f, 16f)
        verticalLineTo(20f)
        moveTo(6f, 20f)
        horizontalLineTo(11f)
        box(14f, 9.5f, 7.5f, 11f, 1.6f)
    }

    val Device = icon("Device") {
        box(5f, 2.5f, 14f, 19f, 3f)
        moveTo(10f, 5.8f)
        horizontalLineTo(14f)
        moveTo(8.5f, 13f)
        lineTo(11f, 15.5f)
        lineTo(15.5f, 10.5f)
    }

    val Extensions = icon("Extensions") {
        moveTo(4f, 6f)
        horizontalLineTo(9f)
        curveTo(8f, .8f, 15f, .8f, 14f, 6f)
        horizontalLineTo(18f)
        verticalLineTo(10f)
        curveTo(23.2f, 9f, 23.2f, 16f, 18f, 15f)
        verticalLineTo(20.5f)
        horizontalLineTo(13f)
        curveTo(14f, 15.3f, 7f, 15.3f, 8f, 20.5f)
        horizontalLineTo(4f)
        close()
    }

    val Language = icon("Language") {
        moveTo(2f, 5.5f)
        horizontalLineTo(14f)
        moveTo(8f, 2.5f)
        verticalLineTo(5.5f)
        moveTo(12f, 5.5f)
        quadTo(11f, 13f, 3f, 17.5f)
        moveTo(5f, 9f)
        quadTo(6.7f, 12.5f, 10f, 14.5f)
        moveTo(12f, 21f)
        lineTo(17f, 9f)
        lineTo(22f, 21f)
        moveTo(13.7f, 17f)
        horizontalLineTo(20.3f)
    }

    val Home = icon("Home") {
        for (x in listOf(3f, 14f)) for (y in listOf(3f, 14f)) box(x, y, 7f, 7f, 1.8f)
    }

    val Recovery = icon("Recovery") {
        moveTo(10f, 19.5f)
        horizontalLineTo(5f)
        quadTo(2.5f, 19.5f, 2.5f, 17f)
        verticalLineTo(6.5f)
        quadTo(2.5f, 4f, 5f, 4f)
        horizontalLineTo(10f)
        lineTo(13f, 7f)
        horizontalLineTo(19f)
        quadTo(21.5f, 7f, 21.5f, 9.5f)
        moveTo(17f, 11f)
        lineTo(21.5f, 13f)
        quadTo(21.5f, 19f, 17f, 21.5f)
        quadTo(12.5f, 19f, 12.5f, 13f)
        close()
    }

    val Info = icon("Info") {
        ring(12f, 12f, 9.5f)
        moveTo(12f, 11.5f)
        verticalLineTo(16.5f)
        moveTo(12f, 7.5f)
        verticalLineTo(7.7f)
    }

    val Developer = icon("Developer") {
        moveTo(7f, 7f)
        lineTo(2f, 12f)
        lineTo(7f, 17f)
        moveTo(17f, 7f)
        lineTo(22f, 12f)
        lineTo(17f, 17f)
        moveTo(14f, 4f)
        lineTo(10f, 20f)
    }

    val Chevron = ImageVector.Builder("SettingsChevron", 10.dp, 16.dp, 10f, 16f, autoMirror = true).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.5f, strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round) {
            moveTo(2f, 2f)
            lineTo(8f, 8f)
            lineTo(2f, 14f)
        }
    }.build()
}

@Composable
internal fun HomeChevron() {
    Icon(SettingsHomeIcons.Chevron, contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = .32f))
}
