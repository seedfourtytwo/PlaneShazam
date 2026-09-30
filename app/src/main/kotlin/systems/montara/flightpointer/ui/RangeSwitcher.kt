package systems.montara.flightpointer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import systems.montara.flightpointer.R
import systems.montara.flightpointer.geo.ViewRange

/**
 * How far out to look, as a row of distances to tap.
 *
 * Deliberately small and always in the same place: it is a setting, not a
 * reading, so it must not compete with the aircraft. But it is on the main
 * screen rather than behind a menu, because the moment someone wants it is the
 * moment the sky comes up empty — and that is exactly when they should not have
 * to go looking for it.
 *
 * Labelled with distances rather than names like "near" and "far", because a
 * distance is what the empty-sky message quotes back and the two must match.
 */
@Composable
internal fun RangeSwitcher(
    selected: ViewRange,
    onSelect: (ViewRange) -> Unit,
    modifier: Modifier = Modifier,
) {
    val resources = LocalResources.current
    val shape = RoundedCornerShape(Instrument.CornerSmall)
    Row(
        modifier = modifier
            .background(Instrument.Panel, shape)
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = stringResource(R.string.range_label).uppercase(),
            style = Instrument.Legend,
            modifier = Modifier.padding(start = 6.dp, end = 4.dp),
        )
        for (range in ViewRange.entries) {
            val chosen = range == selected
            val label = Readouts.rangeLimit(resources, range)
            val interactions = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .background(if (chosen) Instrument.Phosphor else Instrument.Panel, shape)
                    .selectable(
                        selected = chosen,
                        interactionSource = interactions,
                        indication = null,
                        role = Role.RadioButton,
                        onClick = { onSelect(range) },
                    )
                    .semanticsLabel(stringResource(R.string.cd_range_option, label))
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = Instrument.ReadoutSmall.copy(
                        fontSize = 11.sp,
                        fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                        color = if (chosen) Instrument.Ink else Instrument.TextSecondary,
                    ),
                )
            }
        }
    }
}
