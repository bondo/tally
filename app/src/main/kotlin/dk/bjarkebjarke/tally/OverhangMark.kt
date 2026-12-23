package dk.bjarkebjarke.tally

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.graphics.Path as ComposePath

/**
 * The in-app mark (sign-in screen, wireframe 01, and the update screen, wireframe 41; issue 345): the Overhang shape on
 * the theme surface instead of the teal ground. The roof and the rows are primary, the card primaryContainer and the
 * check tertiary, so every colour is a theme role.
 */
@Composable
fun OverhangMark(modifier: Modifier = Modifier) {
    val roof = MaterialTheme.colorScheme.primary
    val card = MaterialTheme.colorScheme.primaryContainer
    val rows = MaterialTheme.colorScheme.primary
    val check = MaterialTheme.colorScheme.tertiary
    Canvas(modifier) {
        scale(size.minDimension / OverhangShape.VIEW_BOX, Offset.Zero) {
            drawPath(path(OverhangShape.ROOF), roof, style = line(OverhangShape.ROOF_WIDTH))
            drawPath(path(OverhangShape.CARD), card)
            drawPath(path(OverhangShape.CHECK), check, style = line(OverhangShape.LINE_WIDTH))
            drawPath(path(OverhangShape.ROWS), rows, style = line(OverhangShape.LINE_WIDTH))
        }
    }
}

private fun line(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun path(data: String): ComposePath = PathParser().parsePathString(data).toPath()

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun OverhangMarkPreview() {
    TallyTheme {
        Surface {
            OverhangMark(Modifier.size(EmptyStateBubble))
        }
    }
}
