package dev.localmind.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * The app's own icon set.
 *
 * The bottom bar used to borrow from Material's core set, which has no icons for
 * this product: Chat was a paper plane, Project was a hamburger list, Model was
 * an information "i". That mismatch is most of why the app read as generic.
 * Material's extended set was removed earlier because it is thousands of classes
 * and the largest single contributor to dex size, so the icons are drawn here
 * instead — twelve small vectors, built with explicit path commands so a typo
 * cannot become a runtime crash the way a parsed path string can.
 *
 * All of them are on a 24x24 grid, filled or stroked with a black source colour,
 * and tinted by `Icon(tint = ...)`.
 */
object LMIcons {

    private fun icon(name: String, block: androidx.compose.ui.graphics.vector.ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build()

    private fun androidx.compose.ui.graphics.vector.ImageVector.Builder.fill(
        pathBuilder: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit,
    ) = path(
        fill = SolidColor(Color.Black),
        pathBuilder = pathBuilder,
    )

    private fun androidx.compose.ui.graphics.vector.ImageVector.Builder.stroke(
        width: Float = 2f,
        pathBuilder: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit,
    ) = path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = pathBuilder,
    )

    /** Speech bubble with a tail. Chat. */
    val Chat: ImageVector = icon("lm.chat") {
        fill {
            moveTo(3f, 4f)
            lineTo(21f, 4f)
            lineTo(21f, 16f)
            lineTo(9.5f, 16f)
            lineTo(3f, 21f)
            lineTo(3f, 4f)
            close()
        }
    }

    /** Folder with a tab. Project. */
    val Folder: ImageVector = icon("lm.folder") {
        fill {
            moveTo(2.5f, 5f)
            lineTo(9f, 5f)
            lineTo(11f, 7.5f)
            lineTo(21.5f, 7.5f)
            lineTo(21.5f, 19f)
            lineTo(2.5f, 19f)
            close()
        }
    }

    /** Plus and minus in two columns. Changes. */
    val Diff: ImageVector = icon("lm.diff") {
        fill {
            moveTo(3f, 4f)
            lineTo(8f, 4f)
            lineTo(8f, 20f)
            lineTo(3f, 20f)
            close()
        }
        fill {
            // plus
            moveTo(11f, 7f)
            lineTo(20f, 7f)
            lineTo(20f, 9.2f)
            lineTo(11f, 9.2f)
            close()
        }
        fill {
            moveTo(14.4f, 3.6f)
            lineTo(16.6f, 3.6f)
            lineTo(16.6f, 12.6f)
            lineTo(14.4f, 12.6f)
            close()
        }
        fill {
            // minus
            moveTo(11f, 15f)
            lineTo(20f, 15f)
            lineTo(20f, 17.2f)
            lineTo(11f, 17.2f)
            close()
        }
    }

    /** Ring with an equator. Browser. */
    val Globe: ImageVector = icon("lm.globe") {
        stroke(width = 1.8f) {
            // outer circle
            moveTo(12f, 2.6f)
            arcTo(9.4f, 9.4f, 0f, true, true, 12f, 21.4f)
            arcTo(9.4f, 9.4f, 0f, true, true, 12f, 2.6f)
            close()
            // equator
            moveTo(2.8f, 12f)
            lineTo(21.2f, 12f)
            // meridian
            moveTo(12f, 2.6f)
            curveTo(7.6f, 6f, 7.6f, 18f, 12f, 21.4f)
            curveTo(16.4f, 18f, 16.4f, 6f, 12f, 2.6f)
            close()
        }
    }

    /** Prompt window: frame, chevron, cursor. Jobs. */
    val Terminal: ImageVector = icon("lm.terminal") {
        stroke(width = 1.8f) {
            moveTo(3f, 4.5f)
            lineTo(21f, 4.5f)
            lineTo(21f, 19.5f)
            lineTo(3f, 19.5f)
            close()
            moveTo(7f, 9.5f)
            lineTo(10f, 12f)
            lineTo(7f, 14.5f)
            moveTo(13f, 15f)
            lineTo(17f, 15f)
        }
    }

    /** Chip: die, core, pins. Models. */
    val Chip: ImageVector = icon("lm.chip") {
        stroke(width = 1.8f) {
            moveTo(6f, 6f)
            lineTo(18f, 6f)
            lineTo(18f, 18f)
            lineTo(6f, 18f)
            close()
            moveTo(9.5f, 9.5f)
            lineTo(14.5f, 9.5f)
            lineTo(14.5f, 14.5f)
            lineTo(9.5f, 14.5f)
            close()
            // pins
            moveTo(9.5f, 6f); lineTo(9.5f, 2.5f)
            moveTo(14.5f, 6f); lineTo(14.5f, 2.5f)
            moveTo(9.5f, 18f); lineTo(9.5f, 21.5f)
            moveTo(14.5f, 18f); lineTo(14.5f, 21.5f)
            moveTo(6f, 9.5f); lineTo(2.5f, 9.5f)
            moveTo(6f, 14.5f); lineTo(2.5f, 14.5f)
            moveTo(18f, 9.5f); lineTo(21.5f, 9.5f)
            moveTo(18f, 14.5f); lineTo(21.5f, 14.5f)
        }
    }

    /** Tick. Used for verified and completed. */
    val Check: ImageVector = icon("lm.check") {
        stroke(width = 2.2f) {
            moveTo(4.5f, 12.5f)
            lineTo(9.5f, 17.5f)
            lineTo(19.5f, 6.5f)
        }
    }

    /** Triangle with a stem. Used for failures and warnings. */
    val Warning: ImageVector = icon("lm.warning") {
        stroke(width = 1.8f) {
            moveTo(12f, 3.5f)
            lineTo(22f, 20f)
            lineTo(2f, 20f)
            close()
            moveTo(12f, 9f)
            lineTo(12f, 14f)
        }
        fill {
            moveTo(11.1f, 15.6f)
            lineTo(12.9f, 15.6f)
            lineTo(12.9f, 17.4f)
            lineTo(11.1f, 17.4f)
            close()
        }
    }

    /** Arrow into a tray. Download. */
    val Download: ImageVector = icon("lm.download") {
        stroke(width = 1.9f) {
            moveTo(12f, 3.5f)
            lineTo(12f, 14.5f)
            moveTo(7.5f, 10.5f)
            lineTo(12f, 15f)
            lineTo(16.5f, 10.5f)
            moveTo(4f, 18.5f)
            lineTo(4f, 20.5f)
            lineTo(20f, 20.5f)
            lineTo(20f, 18.5f)
        }
    }

    /** Chevron pointing right. Rows that open something. */
    val Chevron: ImageVector = icon("lm.chevron") {
        stroke(width = 2f) {
            moveTo(9f, 5f)
            lineTo(16f, 12f)
            lineTo(9f, 19f)
        }
    }

    /** Arrow pointing up. Send. */
    val ArrowUp: ImageVector = icon("lm.arrowUp") {
        stroke(width = 2.1f) {
            moveTo(12f, 19f)
            lineTo(12f, 5f)
            moveTo(6f, 11f)
            lineTo(12f, 5f)
            lineTo(18f, 11f)
        }
    }

    /** Gear. Settings. */
    val Cog: ImageVector = icon("lm.cog") {
        stroke(width = 1.8f) {
            // A dial, not a cog: two rings and eight ticks, all inside 24x24 so
            // nothing is clipped at the edge of the box.
            moveTo(12f, 3.4f)
            arcTo(8.6f, 8.6f, 0f, true, true, 12f, 20.6f)
            arcTo(8.6f, 8.6f, 0f, true, true, 12f, 3.4f)
            moveTo(12f, 8.4f)
            arcTo(3.6f, 3.6f, 0f, true, true, 12f, 15.6f)
            arcTo(3.6f, 3.6f, 0f, true, true, 12f, 8.4f)
            moveTo(12f, 1.6f); lineTo(12f, 3.6f)
            moveTo(12f, 20.4f); lineTo(12f, 22.4f)
            moveTo(1.6f, 12f); lineTo(3.6f, 12f)
            moveTo(20.4f, 12f); lineTo(22.4f, 12f)
            moveTo(4.7f, 4.7f); lineTo(6.1f, 6.1f)
            moveTo(17.9f, 17.9f); lineTo(19.3f, 19.3f)
            moveTo(19.3f, 4.7f); lineTo(17.9f, 6.1f)
            moveTo(6.1f, 17.9f); lineTo(4.7f, 19.3f)
        }
    }

    /** An "i" in a circle. About. */
    val Info: ImageVector = icon("lm.info") {
        stroke(width = 1.8f) {
            moveTo(12f, 3.2f)
            arcTo(8.8f, 8.8f, 0f, true, true, 12f, 20.8f)
            arcTo(8.8f, 8.8f, 0f, true, true, 12f, 3.2f)
            moveTo(12f, 10.5f)
            lineTo(12f, 16.5f)
            moveTo(12f, 7.4f)
            lineTo(12f, 7.5f)
        }
    }

    /** A bin. Delete. */
    val Trash: ImageVector = icon("lm.trash") {
        stroke(width = 1.8f) {
            moveTo(4f, 6.5f)
            lineTo(20f, 6.5f)
            moveTo(9.5f, 6.5f)
            lineTo(9.5f, 3.8f)
            lineTo(14.5f, 3.8f)
            lineTo(14.5f, 6.5f)
            moveTo(6.2f, 6.5f)
            lineTo(7.4f, 20.2f)
            lineTo(16.6f, 20.2f)
            lineTo(17.8f, 6.5f)
            moveTo(10.4f, 10f)
            lineTo(10.4f, 16.8f)
            moveTo(13.6f, 10f)
            lineTo(13.6f, 16.8f)
        }
    }

    /** Two overlapping sheets. Copy. */
    val Copy: ImageVector = icon("lm.copy") {
        stroke(width = 1.8f) {
            moveTo(8.5f, 8.5f)
            lineTo(20f, 8.5f)
            lineTo(20f, 20f)
            lineTo(8.5f, 20f)
            close()
            moveTo(15.5f, 8.5f)
            lineTo(15.5f, 4f)
            lineTo(4f, 4f)
            lineTo(4f, 15.5f)
            lineTo(8.5f, 15.5f)
        }
    }

    /** Three lines. Opens the drawer. */
    val Menu: ImageVector = icon("lm.menu") {
        stroke(width = 2f) {
            moveTo(4f, 7f)
            lineTo(20f, 7f)
            moveTo(4f, 12f)
            lineTo(20f, 12f)
            moveTo(4f, 17f)
            lineTo(20f, 17f)
        }
    }

    /** Plus. Attach. */
    val Plus: ImageVector = icon("lm.plus") {
        stroke(width = 2f) {
            moveTo(12f, 5.5f)
            lineTo(12f, 18.5f)
            moveTo(5.5f, 12f)
            lineTo(18.5f, 12f)
        }
    }

    /** Chevron pointing down. Opens a menu. */
    val ChevronDown: ImageVector = icon("lm.chevronDown") {
        stroke(width = 2f) {
            moveTo(5f, 9f)
            lineTo(12f, 16f)
            lineTo(19f, 9f)
        }
    }

    /** Square. Stop. */
    val Stop: ImageVector = icon("lm.stop") {
        fill {
            moveTo(6f, 6f)
            lineTo(18f, 6f)
            lineTo(18f, 18f)
            lineTo(6f, 18f)
            close()
        }
    }

    /** Play triangle. Load. */
    val Play: ImageVector = icon("lm.play") {
        fill {
            moveTo(7f, 4.5f)
            lineTo(19.5f, 12f)
            lineTo(7f, 19.5f)
            close()
        }
    }
}
