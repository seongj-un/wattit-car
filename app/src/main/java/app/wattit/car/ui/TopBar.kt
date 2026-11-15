package app.wattit.car.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The app's tabs, in the mock's order. A tab is listed only once its screen exists. */
enum class AppTab(val label: String) {
    PLAN("충전 계획"),
    CHARGERS("충전소"),
    SAVINGS("절약 리포트"),
    SETTINGS("설정"),
}

/** Left side of the top bar: the tabs, or a title for a screen outside the tabs (the ignition briefing). */
sealed interface TopNav {
    data class Tabs(val tabs: List<AppTab>, val selected: AppTab, val onSelect: (AppTab) -> Unit) : TopNav
    data class Title(val text: String) : TopNav
}

/** A small label over a value at the right of the top bar ("배터리 / 32%"). */
data class TopChip(val label: String, val value: String)

private val BarPadding = 44.dp

/** The text button at the right end of the top bar ("말하기", or "끝내기" on the voice screen). */
data class TopAction(val label: String, val onClick: () -> Unit)

/** Provided by the activity so every screen's top bar carries the same action without passing it down. */
val LocalTopAction = staticCompositionLocalOf<TopAction?> { null }

/**
 * Top bar: tabs or title on the left, chips on the right. On narrow (stacked) layouts the chips get a row
 * of their own below the tabs.
 */
@Composable
fun TopBar(nav: TopNav, chips: List<TopChip>, compact: Boolean) {
    if (compact) {
        val action = LocalTopAction.current
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Nav(nav, Modifier.padding(start = 28.dp, end = 16.dp).weight(1f))
                action?.let { ActionButton(it, Modifier.padding(end = 12.dp)) }
            }
            if (chips.isNotEmpty()) {
                HorizontalLine()
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    chips.forEachIndexed { i, chip ->
                        if (i > 0) VerticalLine()
                        Chip(chip, compact = true, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    } else {
        val action = LocalTopAction.current
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Nav(nav, Modifier.padding(start = BarPadding).weight(1f))
            chips.forEach { chip ->
                VerticalLine()
                Chip(chip, compact = false)
            }
            action?.let {
                VerticalLine()
                ActionButton(it, Modifier.padding(horizontal = 14.dp))
            }
        }
    }
}

@Composable
private fun Nav(nav: TopNav, modifier: Modifier) {
    when (nav) {
        is TopNav.Title -> Text(
            nav.text,
            style = text(24, FontWeight.Bold),
            modifier = modifier.padding(vertical = 26.dp).semantics { heading() },
        )
        is TopNav.Tabs -> Row(
            modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            nav.tabs.forEach { tab ->
                val on = tab == nav.selected
                Text(
                    tab.label,
                    style = text(24, if (on) FontWeight.Bold else FontWeight.SemiBold, if (on) Palette.Ink else Palette.TabIdle),
                    modifier = Modifier
                        .heightIn(min = 76.dp)
                        .selectable(selected = on, role = Role.Tab, onClick = { nav.onSelect(tab) })
                        .padding(vertical = 24.dp),
                )
            }
        }
    }
}

@Composable
private fun ActionButton(action: TopAction, modifier: Modifier) {
    Text(
        action.label,
        style = text(21, FontWeight.Bold, Palette.Navy),
        modifier = modifier
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClick = action.onClick)
            .padding(horizontal = 16.dp, vertical = 20.dp),
    )
}

@Composable
private fun Chip(chip: TopChip, compact: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxHeight().padding(horizontal = if (compact) 16.dp else 30.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Text(chip.label, style = text(14, FontWeight.Medium, Palette.Faint))
        Text(
            chip.value,
            style = text(if (compact) 18 else 21, FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
