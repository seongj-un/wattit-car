package app.wattit.car.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val Pad = 44.dp

/** Panel widths the screens size their type from. */
data class PanelSize(val wide: Boolean, val leftWidth: Dp, val stacked: Boolean = !wide)

/**
 * The common screen: dark frame, top bar, then two panels side by side on the 14.6-inch landscape display or
 * stacked and scrolling on narrower ones (12.9-inch portrait). [leftWeight] is the left panel's share when wide.
 */
@Composable
fun TwoPanelScreen(
    nav: TopNav,
    chips: List<TopChip>,
    leftWeight: Float = 0.48f,
    /** False when the right content brings its own padding (the tariff chart panel). */
    padRight: Boolean = true,
    left: @Composable ColumnScope.(PanelSize) -> Unit,
    right: @Composable ColumnScope.(PanelSize) -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Palette.Frame).padding(14.dp).background(Palette.Canvas)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= WideLayoutMinWidth && maxWidth > maxHeight
            val size = PanelSize(wide, if (wide) maxWidth * leftWeight else maxWidth)
            Column(Modifier.fillMaxSize()) {
                TopBar(nav, chips, compact = !wide)
                HorizontalLine()
                if (wide) {
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(leftWeight).fillMaxHeight().padding(start = Pad, end = Pad, top = 48.dp, bottom = 40.dp)) {
                            left(size)
                        }
                        VerticalLine()
                        val rightPad = if (padRight) Modifier.padding(start = Pad, end = Pad, top = 44.dp, bottom = 40.dp) else Modifier
                        Column(Modifier.weight(1f - leftWeight).fillMaxHeight().then(rightPad)) {
                            right(size)
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Column(Modifier.fillMaxWidth().padding(start = Pad, end = Pad, top = 40.dp, bottom = 32.dp)) { left(size) }
                        HorizontalLine()
                        val rightPad = if (padRight) Modifier.padding(start = Pad, end = Pad, top = 36.dp, bottom = 32.dp) else Modifier
                        Column(Modifier.fillMaxWidth().then(rightPad)) { right(size) }
                    }
                }
            }
        }
    }
}

/** Space that pushes what follows to the panel's bottom, or a fixed gap when stacked. */
@Composable
fun ColumnScope.Push(size: PanelSize, gap: Dp = 32.dp) {
    if (size.stacked) Spacer(Modifier.height(gap)) else Spacer(Modifier.weight(1f))
}

/** A row of choices; one is selected. Radio semantics, 60 dp touch height. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .height(IntrinsicSize.Min)
            .selectableGroup()
            .border(1.5.dp, Palette.Line, RoundedCornerShape(6.dp))
            .background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(6.dp)),
    ) {
        options.forEachIndexed { i, (value, label) ->
            val on = value == selected
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(Palette.Line))
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 60.dp)
                    .background(if (on) Palette.Navy else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(5.dp))
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(value) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = text(20, FontWeight.SemiBold, if (on) Palette.Canvas else Palette.Muted), modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
    }
}
