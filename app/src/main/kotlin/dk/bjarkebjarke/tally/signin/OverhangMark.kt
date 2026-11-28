package dk.bjarkebjarke.tally.signin

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.Path as ComposePath

/**
 * The in-app mark of the sign-in screen (wireframes 01 and 41): the icon 04-4 "Overhang" shape (decisions 7242783951
 * and 7243432828 item 1) in viewBox 100, as in the launcher foreground, but on the theme surface: the roof and the rows
 * in primary, the card in primaryContainer, the check in tertiary. Every colour is a theme role.
 */
@Composable
fun OverhangMark(modifier: Modifier = Modifier) {
    val roof = MaterialTheme.colorScheme.primary
    val card = MaterialTheme.colorScheme.primaryContainer
    val rows = MaterialTheme.colorScheme.primary
    val check = MaterialTheme.colorScheme.tertiary
    Canvas(modifier) {
        scale(size.minDimension / VIEW_BOX, Offset.Zero) {
            drawPath(path(ROOF), roof, style = Stroke(ROOF_WIDTH, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path(CARD), card)
            drawPath(path(CHECK), check, style = Stroke(CHECK_WIDTH, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path(ROWS), rows)
        }
    }
}

private fun path(data: String): ComposePath = PathParser().parsePathString(data).toPath()

private const val VIEW_BOX = 100f
private const val ROOF_WIDTH = 7f
private const val CHECK_WIDTH = 4.5f
private const val ROOF = "M12,42L50,14L88,42"
private const val CARD = "M32,46h36a6,6 0 0 1 6,6v28a6,6 0 0 1 -6,6h-36a6,6 0 0 1 -6,-6v-28a6,6 0 0 1 6,-6z"
private const val CHECK = "M34,56L39,61L48,50"
private const val ROWS =
    "M36.5,64h27a2.5,2.5 0 0 1 0,5h-27a2.5,2.5 0 0 1 0,-5z " +
        "M36.5,73h17a2.5,2.5 0 0 1 0,5h-17a2.5,2.5 0 0 1 0,-5z"
