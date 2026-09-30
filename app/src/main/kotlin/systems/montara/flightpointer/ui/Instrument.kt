package systems.montara.flightpointer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * The look of the thing: a cockpit readout laid over daylight, not a Material card.
 *
 * Everything on this screen sits on top of a live camera image that swings
 * between blinding sky and near-black ground as the phone tilts, so no piece of
 * text is allowed to rely on the image behind it for contrast. Two devices only:
 * a near-opaque dark panel under anything with more than one word, and a hard
 * black shadow under anything that has to float free (tick marks, edge
 * chevrons, the reticle).
 */
internal object Instrument {
    /** Panel base. Very dark, slightly blue, never pure black — pure black looks like a dead pixel region. */
    val Ink: Color = Color(0xFF060B0F)

    /** What a panel actually paints. Opaque enough to read against white cloud. */
    val Panel: Color = Color(0xF20A1218)

    /** For large sheets that cover the camera on purpose (permission and error states). */
    val Sheet: Color = Color(0xFA070C11)

    /** The single accent: instrument phosphor cyan. */
    val Phosphor: Color = Color(0xFF74E6FF)
    val PhosphorDim: Color = Color(0xFF3D8C9E)

    /** Caution — compass drift, deliberate rate limiting. Not failure. */
    val Caution: Color = Color(0xFFFFC24B)

    /** Actual failure. Used sparingly so it keeps its meaning. */
    val Alert: Color = Color(0xFFFF7A6B)

    val TextPrimary: Color = Color(0xFFEEF6FA)
    val TextSecondary: Color = Color(0xFF9CB2BD)
    val Hairline: Color = Color(0x5974E6FF)
    val HairlineFaint: Color = Color(0x2E9CB2BD)

    val CornerSmall: Dp = 3.dp
    val Corner: Dp = 5.dp

    /** Field names. Small, spaced, uppercase — reads as an instrument legend, not a sentence. */
    val Legend: TextStyle = TextStyle(
        fontSize = 9.sp,
        lineHeight = 11.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.16.em,
        color = TextSecondary,
    )

    /** Numbers. Monospaced so digits do not shuffle sideways as values tick. */
    val Readout: TextStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 15.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Medium,
        color = TextPrimary,
    )

    val ReadoutSmall: TextStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        lineHeight = 14.sp,
        color = TextPrimary,
    )

    /** The route line: the answer to "what is that plane", so it gets the most weight. */
    val Headline: TextStyle = TextStyle(
        fontSize = 19.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.01.em,
        color = TextPrimary,
    )

    val Title: TextStyle = TextStyle(
        fontSize = 17.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        color = TextPrimary,
    )

    val Body: TextStyle = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = TextSecondary,
    )

    /**
     * For glyphs that float on the camera with no panel behind them. A tight,
     * hard shadow rather than a soft glow: soft glows vanish over bright cloud.
     */
    val FloatingShadow: Shadow = Shadow(Color(0xE6000000), androidx.compose.ui.geometry.Offset(0f, 1f), blurRadius = 5f)

    /** A hair of vertical gradient keeps a panel from reading as a flat sticker. */
    val PanelBrush: Brush = Brush.verticalGradient(listOf(Color(0xF20C151B), Color(0xF2070D12)))
}

/**
 * One label for a thing drawn with a Canvas. Screen readers get nothing at all
 * from custom drawing, so every glyph that carries meaning — a ring on an
 * aircraft, a dial showing a direction — states it here.
 */
internal fun Modifier.semanticsLabel(label: String): Modifier =
    this.semantics { contentDescription = label }

/**
 * Tap handling without Material's ripple. The pressed state is drawn by the
 * caller instead, which keeps the screen's own visual language and avoids
 * depending on a MaterialTheme this UI does not otherwise use.
 */
internal fun Modifier.clickableNoRipple(
    interactionSource: MutableInteractionSource,
    role: Role,
    onClick: () -> Unit,
): Modifier = this.clickable(
    interactionSource = interactionSource,
    indication = null,
    role = role,
    onClick = onClick,
)

/** A dark plate with a hairline edge. Every piece of prose on this screen sits on one. */
@Composable
internal fun InstrumentPanel(
    modifier: Modifier = Modifier,
    accent: Color = Instrument.Hairline,
    shape: Shape = RoundedCornerShape(Instrument.Corner),
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .background(Instrument.PanelBrush, shape)
            .border(BorderStroke(1.dp, accent), shape)
            .padding(contentPadding),
    ) {
        content()
    }
}

/**
 * The one control on the screen. Built by hand rather than taken from Material
 * so it matches the readouts, and so a missing theme cannot make it lavender.
 */
@Composable
internal fun InstrumentButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val shape = RoundedCornerShape(Instrument.CornerSmall)
    Box(
        modifier = modifier
            .background(
                color = if (pressed) Instrument.Phosphor else Color(0xFF11212A),
                shape = shape,
            )
            .border(1.dp, Instrument.Phosphor, shape)
            .clickableNoRipple(interactions, Role.Button, onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text.uppercase(),
            style = Instrument.Legend.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (pressed) Instrument.Ink else Instrument.Phosphor,
            ),
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The two colours a mark over the live image is drawn in: the line itself, and
 * the liner under it that keeps it separate from whatever is behind.
 */
internal data class MarkColours(val line: Color, val liner: Color)

/**
 * Colours for a mark of [tint] drawn over a patch of image this bright (0 black,
 * 1 white; null when the camera has not said).
 *
 * Over dark sky, night or ground, the bright instrument colour on a dark liner,
 * as everywhere else. Over bright sky and cloud the same hue turned deep, on a
 * light liner: a pale cyan outline on a pale blue sky is exactly the case that
 * vanishes. The hue is kept so amber still means pinned and cyan still means
 * not, whichever way round the contrast has to go.
 */
internal fun markColours(tint: Color, backgroundLuminance: Float?): MarkColours =
    if (backgroundLuminance != null && backgroundLuminance > BRIGHT_BACKGROUND) {
        MarkColours(line = lerp(tint, Instrument.Ink, DEEPEN), liner = Color.White.copy(alpha = 0.7f))
    } else {
        MarkColours(line = tint, liner = Instrument.Ink.copy(alpha = 0.6f))
    }

/**
 * Above this the image counts as bright. Luma, not perceived lightness: a clear
 * blue sky sits around 0.6 to 0.8 on a phone's auto exposure, cloud higher,
 * dusk and anything below the horizon well under it.
 */
internal const val BRIGHT_BACKGROUND: Float = 0.55f

/** How far towards the panel colour a tint is taken for a bright background. */
private const val DEEPEN: Float = 0.68f
