package systems.montara.flightpointer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import systems.montara.flightpointer.R
import systems.montara.flightpointer.engine.ProjectedCandidate
import systems.montara.flightpointer.engine.SkyState
import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.IcaoHex
import kotlin.math.atan2

/**
 * One list of everything the app can currently see, along the bottom of the screen.
 *
 * It replaces a count. The previous screen showed the aircraft as rows only while
 * the sky was empty; the moment anything came into the pointing cone the rows were
 * swapped for "1 other in the cone", which told the user that a choice existed and
 * gave them no way to make it. So the list is now present in both states and holds
 * both kinds of aircraft:
 *
 *  - [SkyState.inCone] first, because they are what the user is already looking at;
 *  - then [SkyState.nearby] in the engine's order, which is by how far the user must
 *    turn — so the top of the list is always the least work.
 *
 * Each row says which of the two it is, in a glyph and in words, because "it is on
 * your screen" and "turn ninety degrees" are different instructions and a row that
 * blurs them is worse than no row.
 *
 * Tapping a row hands its hex to `onTapAircraft`, which is the same call the bubbles
 * in the sky make — so selection is one idea with two ways in, and the second tap
 * clearing the selection is the engine's behaviour, not this list's.
 */
@Composable
internal fun AircraftListPanel(
    inCone: List<ProjectedCandidate>,
    nearby: List<Candidate>,
    selected: IcaoHex?,
    pointingAzimuthDegrees: Double?,
    onTapAircraft: (IcaoHex) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Deliberately not rememberSaveable. Coming back to the app means holding the
    // phone up at the sky again, and the sky has moved on; a list that reopens
    // half-expanded over a fresh camera view is clutter, not continuity.
    var expanded by remember { mutableStateOf(false) }
    AircraftListPanel(
        rows = remember(inCone, nearby) { aircraftRows(inCone, nearby) },
        selected = selected,
        pointingAzimuthDegrees = pointingAzimuthDegrees,
        expanded = expanded,
        onToggleExpanded = { expanded = !expanded },
        listState = rememberLazyListState(),
        onTapAircraft = onTapAircraft,
        modifier = modifier,
    )
}

/**
 * The same list with its two pieces of state handed in.
 *
 * Split out so that "expanded, and scrolled to the middle" is a thing a `@Preview`
 * can simply state. A list whose only expanded form lives inside its own `remember`
 * cannot be reviewed by anyone without a phone in their hand, which for this app
 * means it cannot be reviewed at all.
 *
 * Must be given a bounded height. The expanded rows are weighted so that the control
 * below them always has room, and a weight inside an unbounded column measures to
 * nothing — so this may not be dropped into a vertically scrolling parent as is.
 */
@Composable
internal fun AircraftListPanel(
    rows: List<AircraftRow>,
    selected: IcaoHex?,
    pointingAzimuthDegrees: Double?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    listState: LazyListState,
    onTapAircraft: (IcaoHex) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) return
    val hidden = hiddenRowCount(rows.size)
    val maxExpandedHeight = expandedHeightCeiling()

    // Whether any row in this list draws a glyph at all, which decides whether the
    // ones that cannot need to leave room for it. See AircraftRowView.
    val reserveGlyph = pointingAzimuthDegrees != null ||
        rows.any { it.placement != Placement.NeedsTurning }

    InstrumentPanel(
        modifier = modifier.fillMaxWidth(),
        accent = Instrument.HairlineFaint,
        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
    ) {
        Column {
            // Said once, above the rows, rather than on each of them: it is a fact
            // about the phone's attitude, not about any aircraft. Only the rows that
            // need turning towards carry a bearing, so only they make it relevant.
            if (pointingAzimuthDegrees == null && rows.any { it.placement == Placement.NeedsTurning }) {
                Text(
                    text = stringResource(R.string.nearby_compass_only),
                    style = Instrument.Body.copy(fontSize = 12.sp, lineHeight = 16.sp),
                    modifier = Modifier.padding(top = 2.dp, bottom = 5.dp),
                )
            }

            if (expanded && hidden > 0) {
                // Scrolling is for legibility, not for volume: the engine caps what
                // it tracks at Visibility.MAX_TRACKED, so this is a bounded list in
                // a bounded box. The ceiling is what keeps it an overlay — burying
                // the sky under a full-height list defeats the app.
                LazyColumn(
                    state = listState,
                    // Weighted, so the rows take what is left after the control
                    // rather than pushing it off the bottom. Without this, a short
                    // phone showing a card and a compass warning at the same time
                    // can clip the only way back out of the expanded list.
                    modifier = Modifier.weight(1f, fill = false).heightIn(max = maxExpandedHeight),
                ) {
                    itemsIndexed(rows, key = { _, row -> row.candidate.hex.value }) { index, row ->
                        if (index > 0) Hairline()
                        AircraftRowView(
                            row = row,
                            selected = row.candidate.hex == selected,
                            pointingAzimuthDegrees = pointingAzimuthDegrees,
                            reserveGlyph = reserveGlyph,
                            onTap = { onTapAircraft(row.candidate.hex) },
                        )
                    }
                }
            } else {
                rows.take(rows.size - hidden).forEachIndexed { index, row ->
                    // A hairline between rows, so four of them read as four things to
                    // choose from rather than as a paragraph.
                    if (index > 0) Hairline()
                    AircraftRowView(
                        row = row,
                        selected = row.candidate.hex == selected,
                        pointingAzimuthDegrees = pointingAzimuthDegrees,
                        reserveGlyph = reserveGlyph,
                        onTap = { onTapAircraft(row.candidate.hex) },
                    )
                }
            }

            if (hidden > 0) {
                Hairline()
                ListExpander(hidden = hidden, expanded = expanded, onToggle = onToggleExpanded)
            }
        }
    }
}

/**
 * How tall the expanded list is allowed to get.
 *
 * A fraction of the window rather than a fixed dp, because the thing being protected
 * is the *proportion* of sky still visible, and that is what a fraction states. The
 * fallback matters for the frame before the window has reported a size, where zero
 * would render a list with no rows in it.
 */
@Composable
private fun expandedHeightCeiling(): Dp {
    val heightPx = LocalWindowInfo.current.containerSize.height
    if (heightPx <= 0) return FALLBACK_EXPANDED_HEIGHT
    return with(LocalDensity.current) { (heightPx * EXPANDED_SCREEN_FRACTION).toDp() }
}

/**
 * One aircraft, told apart from the others and choosable.
 *
 * Two lines because one could not carry it: the top line is what to call this
 * aircraft and how far away it is, the bottom line is what it is and where it is —
 * on the screen, past the edge of it, or a turn away. Tapping selects it, which is
 * what makes the list a list rather than a readout: pick the one you want, then look
 * up and find the amber ring.
 */
@Composable
private fun AircraftRowView(
    row: AircraftRow,
    selected: Boolean,
    pointingAzimuthDegrees: Double?,
    reserveGlyph: Boolean,
    onTap: () -> Unit,
) {
    val resources = LocalResources.current
    val interactions = remember { MutableInteractionSource() }
    val candidate = row.candidate
    val tint = if (selected) Instrument.Caution else Instrument.Phosphor
    val label = Readouts.title(candidate)
    val distance = Readouts.distance(resources, candidate.sky.slantRangeMeters)
    val turn = direction(candidate.sky.azimuthDegrees, pointingAzimuthDegrees)
    val whereItIs = when (row.placement) {
        Placement.OnScreen -> stringResource(R.string.list_on_screen)
        is Placement.PastTheEdge -> stringResource(R.string.list_past_the_edge)
        Placement.NeedsTurning -> when (turn) {
            is Direction.Turn -> Readouts.turnWords(resources, turn.degrees)
            is Direction.Compass -> resources.getString(
                R.string.nearby_bearing,
                Readouts.cardinal(resources, turn.degrees),
                Readouts.degreesText(resources, turn.degrees),
            )
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickableNoRipple(interactions, Role.Button, onTap)
            .padding(vertical = 5.dp)
            .semanticsLabel(
                resources.getString(R.string.cd_nearby_row, label, distance, whereItIs) + ", " +
                    resources.getString(if (selected) R.string.tap_to_unpin else R.string.tap_to_pin),
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        when (row.placement) {
            // A ring, the same mark the sky puts on this aircraft — so the row and
            // the bubble read as the same object.
            Placement.OnScreen ->
                OnScreenGlyph(chevronDegrees = null, tint = tint, size = ROW_GLYPH_SIZE)

            is Placement.PastTheEdge ->
                OnScreenGlyph(chevronDegrees = row.placement.degrees, tint = tint, size = ROW_GLYPH_SIZE)

            // A needle that swings as the user turns. No dial at all in the compass
            // case: a column of north-up roses would be a column of decorations, and
            // the words above them already say why there is no arrow to draw.
            Placement.NeedsTurning -> when {
                turn is Direction.Turn ->
                    RelativeArrow(turnDegrees = turn.degrees, size = ROW_GLYPH_SIZE, tint = tint)

                // Aimed at the zenith, so this row has no arrow — but a row above it
                // may still have a ring, and two rows whose text starts in different
                // places read as a broken list rather than as two kinds of thing.
                reserveGlyph -> Spacer(Modifier.size(ROW_GLYPH_SIZE))
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = label,
                style = Instrument.ReadoutSmall.copy(
                    color = tint,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.joined_two, shortType(resources, candidate), whereItIs),
                style = Instrument.ReadoutSmall.copy(
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    color = if (selected) Instrument.Caution.copy(alpha = 0.8f) else Instrument.TextSecondary,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = distance,
            style = Instrument.ReadoutSmall.copy(
                color = if (selected) Instrument.Caution.copy(alpha = 0.8f) else Instrument.TextSecondary,
            ),
            maxLines = 1,
        )
    }
}

/**
 * The control that opens and closes the list.
 *
 * One control for both directions, because the user's question is the same one both
 * times — "is there more?" — and two controls in the same place would be a puzzle.
 * The count is in the label, not just in the spoken description, since knowing
 * whether it is worth expanding is the whole reason to look.
 */
@Composable
private fun ListExpander(hidden: Int, expanded: Boolean, onToggle: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val description = if (expanded) {
        pluralStringResource(R.plurals.cd_list_collapse, hidden, hidden)
    } else {
        pluralStringResource(R.plurals.cd_list_expand, hidden, hidden)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickableNoRipple(interactions, Role.Button, onToggle)
            // A finger, not a cursor: the label is legend-sized, so the target is
            // padded out to something you can hit while looking up at the sky.
            .heightIn(min = 44.dp)
            .semanticsLabel(description),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Chevron(pointingUp = expanded, tint = Instrument.Phosphor, size = 13.dp)
        Text(
            text = if (expanded) {
                stringResource(R.string.list_show_fewer).uppercase()
            } else {
                pluralStringResource(R.plurals.list_more, hidden, hidden).uppercase()
            },
            style = Instrument.Legend.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Instrument.Phosphor,
            ),
            maxLines = 1,
        )
    }
}

/**
 * The mark for an aircraft that is already in the picture: a ring, like the one the
 * sky puts on it.
 *
 * @param chevronDegrees null when the aircraft has a pixel of its own, in which case
 *   the ring gets crosshair ticks and reads as "in your view". Otherwise the angle
 *   from the centre of the image out to it — the same angle the edge chevron in the
 *   sky is rotated by, so the row and the sky agree about which way to swing.
 */
@Composable
private fun OnScreenGlyph(
    chevronDegrees: Float?,
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(size)) {
        val outer = this.size.minDimension / 2f - 1.dp.toPx()
        val centre = this.size.center
        val ring = outer * 0.56f
        // Dark liner first. A thin coloured circle vanishes against white cloud, and
        // this panel is transparent enough at the edges to catch some of it.
        drawCircle(
            color = Instrument.Ink.copy(alpha = 0.55f),
            radius = ring,
            center = centre,
            style = Stroke(width = 3.2.dp.toPx()),
        )
        drawCircle(color = tint, radius = ring, center = centre, style = Stroke(width = 1.6.dp.toPx()))
        if (chevronDegrees == null) {
            for (axis in listOf(Offset(-1f, 0f), Offset(1f, 0f), Offset(0f, -1f), Offset(0f, 1f))) {
                drawLine(
                    color = tint,
                    start = centre + axis * (ring + 1.6.dp.toPx()),
                    end = centre + axis * outer,
                    strokeWidth = 1.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            return@Canvas
        }
        // A chevron pointing along +x before rotation, so the rotation aims it at
        // wherever the aircraft actually is.
        rotate(degrees = chevronDegrees, pivot = centre) {
            val base = centre.x + ring + 1.4.dp.toPx()
            val reach = (outer - ring - 1.4.dp.toPx()).coerceAtLeast(1f)
            val stroke = 1.6.dp.toPx()
            drawLine(
                color = tint,
                start = Offset(base, centre.y - reach),
                end = Offset(base + reach, centre.y),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = tint,
                start = Offset(base + reach, centre.y),
                end = Offset(base, centre.y + reach),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

/** The expander's arrowhead. Drawn rather than typed, so it matches the other glyphs. */
@Composable
private fun Chevron(pointingUp: Boolean, tint: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.7.dp.toPx()
        val top = if (pointingUp) h * 0.66f else h * 0.34f
        val point = if (pointingUp) h * 0.34f else h * 0.66f
        drawLine(tint, Offset(w * 0.15f, top), Offset(w * 0.5f, point), stroke, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.5f, point), Offset(w * 0.85f, top), stroke, StrokeCap.Round)
    }
}

/** One aircraft as the list sees it: the data, and which kind of row it gets. */
internal data class AircraftRow(
    val candidate: Candidate,
    val placement: Placement,
)

/**
 * Where an aircraft is, in the only three senses this list needs to tell apart.
 *
 * They are different instructions to the person holding the phone, so they are
 * different rows: one says "look", one says "swing a little", one says "turn".
 */
internal sealed interface Placement {
    /** In the pointing cone, with a pixel on the preview: already in the picture. */
    data object OnScreen : Placement

    /**
     * In the cone but past the rectangular edge of the image, which happens because
     * the cone is round and the screen is not.
     *
     * @param degrees the angle from the centre of the image out to the aircraft,
     *   measured the way a screen is: 0 to the right, 90 downwards.
     */
    data class PastTheEdge(val degrees: Float) : Placement

    /** Outside the cone altogether. The user has to turn. */
    data object NeedsTurning : Placement
}

/**
 * The one list, built from the engine's two.
 *
 * In-cone first, then nearby, each group in the order the engine gave — which for
 * `nearby` is by how far the user must turn, and for `inCone` is by distance from the
 * centre of the screen.
 *
 * A hex belongs to exactly one of the two lists, so the de-duplication is insurance
 * rather than logic: the rows are keyed by hex, and two rows with one key is a crash
 * in a lazy list. If it ever happens, the on-screen row is the truer one and wins.
 */
internal fun aircraftRows(
    inCone: List<ProjectedCandidate>,
    nearby: List<Candidate>,
): List<AircraftRow> {
    val onScreen = inCone.map { projected ->
        AircraftRow(
            candidate = projected.candidate,
            placement = if (projected.inFrame) {
                Placement.OnScreen
            } else {
                Placement.PastTheEdge(edgeDegrees(projected.x, projected.y))
            },
        )
    }
    val turnTo = nearby.map { AircraftRow(candidate = it, placement = Placement.NeedsTurning) }
    return (onScreen + turnTo).distinctBy { it.candidate.hex.value }
}

/**
 * How many rows the collapsed list holds back.
 *
 * Zero whenever everything fits, which is what removes the control entirely — an
 * expander that reveals nothing is a button that does nothing.
 */
internal fun hiddenRowCount(total: Int): Int = (total - COLLAPSED_ROWS).coerceAtLeast(0)

/** The angle from the centre of the preview out to a normalised projected point. */
private fun edgeDegrees(x: Double, y: Double): Float =
    Math.toDegrees(atan2(y - 0.5, x - 0.5)).toFloat()

/**
 * How many rows the list shows before it asks.
 *
 * Three is about a fifth of the shortest supported screen, which leaves the sky —
 * the thing the app is for — the overwhelming majority of it.
 */
internal const val COLLAPSED_ROWS: Int = 3

/**
 * The share of the window an expanded list may cover.
 *
 * This is an overlay on a live camera image. Past roughly this much, choosing an
 * aircraft from the list stops being useful because there is no longer enough sky
 * on screen to look up and check that the right one lit up.
 */
private const val EXPANDED_SCREEN_FRACTION: Float = 0.45f

/** Used only for the frame before the window has measured itself. */
private val FALLBACK_EXPANDED_HEIGHT: Dp = 300.dp

private val ROW_GLYPH_SIZE: Dp = 26.dp
