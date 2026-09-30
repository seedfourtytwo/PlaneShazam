package systems.montara.flightpointer.ui

import android.content.res.Resources
import systems.montara.flightpointer.R
import systems.montara.flightpointer.geo.ViewRange
import systems.montara.flightpointer.model.Aircraft
import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.Fix
import systems.montara.flightpointer.model.Route
import systems.montara.flightpointer.model.Units
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Turning SI doubles into something readable at arm's length, in metric, with an
 * honest absent state for everything that can be missing.
 *
 * Two jobs, and the second one matters as much as the first:
 *
 *  1. Units. The core carries metres and metres per second; a person holding a
 *     phone wants kilometres, metres and km/h.
 *  2. Quantisation. State arrives about thirty times a second and every value in
 *     it wobbles — the position is estimated between fixes and the observer's own
 *     position has metres of noise. Printing the full precision of a wobbling
 *     number produces a readout that flickers and cannot be read at all. So each
 *     value is rounded to a step slightly coarser than its noise: distance to
 *     100 m, altitude to 50 m, speed to 5 km/h, track to 1°. The reading stops
 *     twitching without losing anything a human cares about.
 *
 * All of it is pure and takes [Resources] rather than reaching for a composition
 * local, so the rounding rules are checkable without a screen.
 */
internal object Readouts {

    /** Distance to the aircraft, from the slant range: what a tape measure to it would read. */
    fun distance(res: Resources, meters: Double): String {
        val km = meters / 1000.0
        val text = if (km < 10.0) {
            String.format(Locale.getDefault(), "%.1f", km)
        } else {
            integer(km.roundToLong())
        }
        return res.getString(R.string.value_km, text)
    }

    /** How far out [range] looks, as a distance: "40 km". */
    fun rangeLimit(res: Resources, range: ViewRange): String = distance(res, range.maxSlantRangeMeters)

    /**
     * The user's own position, to four decimal places: about 10 m, which is as
     * good as a phone's fix is anyway. Any more digits would only flicker.
     */
    fun latitude(res: Resources, degrees: Double): String = res.getString(
        if (degrees >= 0.0) R.string.hud_lat_north else R.string.hud_lat_south,
        String.format(Locale.getDefault(), "%.4f", abs(degrees)),
    )

    fun longitude(res: Resources, degrees: Double): String = res.getString(
        if (degrees >= 0.0) R.string.hud_lon_east else R.string.hud_lon_west,
        String.format(Locale.getDefault(), "%.4f", abs(degrees)),
    )

    /**
     * The user's height above sea level, to the nearest 10 m. Finer than an
     * aircraft's 50 m, because on the ground 50 m is the difference between a
     * valley and a hilltop — but GPS height is noisier than GPS position, so no
     * finer than this.
     */
    fun groundAltitude(res: Resources, meters: Double): String =
        res.getString(R.string.value_m, integer(roundToStep(meters, step = 10.0)))

    /** How far off the fix may be, to the metre. */
    fun accuracy(res: Resources, meters: Double): String =
        res.getString(R.string.hud_accuracy, integer(meters.roundToLong().coerceAtLeast(1L)))

    /** Altitude above sea level, to the nearest 50 m. */
    fun altitude(res: Resources, meters: Double): String =
        res.getString(R.string.value_m, integer(roundToStep(meters, step = 50.0)))

    /** Ground speed, to the nearest 5 km/h. */
    fun speed(res: Resources, metersPerSecond: Double): String =
        res.getString(
            R.string.value_kmh,
            integer(roundToStep(Units.mpsToKmh(metersPerSecond), step = 5.0)),
        )

    /**
     * The track — direction of travel over the ground — as degrees plus the
     * compass point, because "042°" alone means nothing to most people.
     * Null renders as "not transmitted", never as north.
     */
    fun track(res: Resources, degrees: Double?): String {
        if (degrees == null) return res.getString(R.string.track_unknown)
        return res.getString(
            R.string.value_track,
            degreesText(res, degrees),
            cardinalShort(res, degrees),
        )
    }

    /** Three-digit bearing, aviation style: 007°, 042°, 351°. */
    fun degreesText(res: Resources, degrees: Double): String =
        res.getString(
            R.string.value_degrees,
            String.format(Locale.getDefault(), "%03d", normalise(degrees).roundToInt() % 360),
        )

    /** Spelled-out compass point: the part that tells someone which way to turn. */
    fun cardinal(res: Resources, degrees: Double): String = res.getString(
        when (octant(degrees)) {
            0 -> R.string.cardinal_n
            1 -> R.string.cardinal_ne
            2 -> R.string.cardinal_e
            3 -> R.string.cardinal_se
            4 -> R.string.cardinal_s
            5 -> R.string.cardinal_sw
            6 -> R.string.cardinal_w
            else -> R.string.cardinal_nw
        },
    )

    fun cardinalShort(res: Resources, degrees: Double): String {
        val n = res.getString(R.string.cardinal_n_short)
        val e = res.getString(R.string.cardinal_e_short)
        val s = res.getString(R.string.cardinal_s_short)
        val w = res.getString(R.string.cardinal_w_short)
        return when (octant(degrees)) {
            0 -> n
            1 -> n + e
            2 -> e
            3 -> s + e
            4 -> s
            5 -> s + w
            6 -> w
            else -> n + w
        }
    }

    /**
     * Where it came from and where it is going. A Route is resolved separately
     * from the Callsign and may not have arrived — or may not exist, when the
     * crew transmits no Callsign at all. Those two absences are different and
     * are worded differently.
     */
    fun route(res: Resources, route: Route?, hasCallsign: Boolean): String {
        val leg = routeLeg(route)
        return when {
            leg != null -> res.getString(R.string.value_route, leg.first, leg.second)
            hasCallsign -> res.getString(R.string.route_unknown)
            else -> res.getString(R.string.route_no_callsign)
        }
    }

    /** The two ends of the journey, or null when either of them is missing. */
    private fun routeLeg(route: Route?): Pair<String, String>? {
        val origin = route?.originIata?.takeIf { it.isNotBlank() } ?: return null
        val destination = route.destinationIata?.takeIf { it.isNotBlank() } ?: return null
        return origin to destination
    }

    /** The loud line of a readout and the quiet one under it. */
    data class Identification(val headline: String, val detail: String)

    /**
     * What a readout leads with, and what it says more quietly underneath.
     *
     * The route leads when there is one: "CDG → JFK" is what a person means when
     * they point at an airliner. But the first field test was aimed at a private
     * Citation, whose route no feed publishes, so "Route unknown" took the largest
     * type on the card while the type, the registration and the distance — all
     * known, all the actual answer — sat under it in grey. An absent route is
     * therefore no longer the headline: the aircraft type takes the top line and
     * the absence drops to the quiet line, where a person can read it if they
     * wonder about it.
     *
     * Only when the type is missing too does the card say the absence loudly,
     * because then there genuinely is nothing better to lead with — and saying
     * nothing at all would be the app going quiet, which this one may not do.
     *
     * The identity is left off the quiet line when it is already the title of the
     * readout, which is what happens whenever no callsign was transmitted. Printing
     * a registration twice on a card four lines tall reads as a bug.
     */
    fun identification(res: Resources, candidate: Candidate, flightRoute: Route?): Identification {
        val aircraft = candidate.traffic.aircraft
        val hasCallsign = candidate.traffic.callsign != null
        val routeText = route(res, flightRoute, hasCallsign)
        val identity = if (hasCallsign) identity(aircraft) else null
        if (routeLeg(flightRoute) != null) {
            return Identification(routeText, join(res, type(res, aircraft), identity))
        }
        val typeName = aircraft.typeDescription?.takeIf { it.isNotBlank() }
            ?: aircraft.typeCode?.takeIf { it.isNotBlank() }
            // Nothing known but a hex and a position. Both absences get said, and
            // neither is the hex the title already shows.
            ?: return Identification(routeText, join(res, identity, type(res, aircraft)))
        return Identification(typeName, join(res, identity, routeText))
    }

    /**
     * The signed turn from where the phone is pointed to where the aircraft is:
     * negative to the left, positive to the right, in (-180, 180].
     *
     * This is the whole fix for an arrow that would not move. A true bearing is a
     * fact about the world and stays put however the user turns; subtracting where
     * the camera is aimed makes it a fact about the user, which is what "turn
     * left" needs and what an arrow means.
     */
    fun relativeTurn(aircraftBearingDegrees: Double, pointingAzimuthDegrees: Double): Double {
        val delta = normalise(aircraftBearingDegrees - pointingAzimuthDegrees)
        return if (delta > 180.0) delta - 360.0 else delta
    }

    /**
     * Words for a turn, as a string resource id.
     *
     * An arrow alone is ambiguous when the phone is held up at the sky — the hand
     * holding it is already rotated, so "up" on the dial and "up" in the world are
     * not the same thing — so every arrow is said in words as well.
     *
     * The bands are wide on purpose. The compass wobbles by a few degrees even at
     * HIGH accuracy, and a phrase that flips between "turn left" and "just to your
     * left" while the phone sits still is worse than a coarser one that holds.
     *
     * Nothing closer than [AHEAD_DEGREES] claims to be exactly ahead: an aircraft
     * eight degrees off-axis is outside the pointing cone and has no bubble, so
     * "straight ahead" would contradict the rest of the screen.
     */
    fun turnPhrase(relativeDegrees: Double): Int {
        val magnitude = abs(relativeDegrees)
        val right = relativeDegrees > 0.0
        return when {
            magnitude <= AHEAD_DEGREES -> R.string.turn_ahead
            magnitude <= SLIGHT_DEGREES -> if (right) R.string.turn_slight_right else R.string.turn_slight_left
            magnitude <= BESIDE_DEGREES -> if (right) R.string.turn_right else R.string.turn_left
            magnitude <= BEHIND_DEGREES -> if (right) R.string.turn_behind_right else R.string.turn_behind_left
            else -> R.string.turn_behind
        }
    }

    fun turnWords(res: Resources, relativeDegrees: Double): String =
        res.getString(turnPhrase(relativeDegrees))

    /** Type name if the feed gave one, else the type code, else an honest shrug. */
    fun type(res: Resources, aircraft: Aircraft): String =
        aircraft.typeDescription?.takeIf { it.isNotBlank() }
            ?: aircraft.typeCode?.takeIf { it.isNotBlank() }
            ?: res.getString(R.string.type_unknown)

    /** The identity line: registration if known, otherwise the ICAO hex, which always exists. */
    fun identity(aircraft: Aircraft): String =
        aircraft.registration?.takeIf { it.isNotBlank() } ?: aircraft.hex.value.uppercase()

    /** Callsign, or the hex as a fallback, for the title of a bubble. */
    fun title(candidate: Candidate): String =
        candidate.traffic.callsign?.value ?: identity(candidate.traffic.aircraft)

    fun fixAge(res: Resources, seconds: Double): String =
        res.getString(R.string.fix_age, integer(seconds.roundToLong()))

    /**
     * How old everything on screen is. Never shown as zero seconds: positions
     * are always extrapolated from a report that has already happened, and
     * "0 s old" would claim otherwise.
     */
    fun positionsAge(res: Resources, millis: Long): String =
        res.getString(
            R.string.positions_age,
            integer((millis.toDouble() / 1000.0).roundToLong().coerceAtLeast(1L)),
        )

    /**
     * The track the UI is allowed to draw, or null when the feed transmitted none.
     *
     * [Fix.trackDegrees] is not nullable, and the parser substitutes 0.0 when
     * neither `track` nor `mag_heading` was present — so "no track" and "flying
     * due north" reach this layer as the same number, and there is no second
     * field that separates them. One of the two has to be got wrong, so:
     *
     *  - treating 0.0 as absent costs an aircraft flying *exactly* 000.0° its
     *    arrow, and the panel says "not transmitted" about something that was;
     *  - treating 0.0 as north draws a confident north arrow on every aircraft
     *    that transmits no track at all, which is common — ground vehicles and
     *    aircraft with a partial transponder fit.
     *
     * The first is the app admitting it does not know. The second is the app
     * making something up. So 0.0 reads as absent, and the real fix is a nullable
     * track in the core's Fix.
     */
    fun trackOrNull(fix: Fix): Double? = if (fix.trackDegrees == 0.0) null else fix.trackDegrees

    /** Two facts side by side, or whichever one of them exists. */
    private fun join(res: Resources, first: String?, second: String?): String = when {
        first != null && second != null -> res.getString(R.string.joined_two, first, second)
        else -> first ?: second.orEmpty()
    }

    private fun octant(degrees: Double): Int =
        ((normalise(degrees) + 22.5) / 45.0).toInt() % 8

    private fun normalise(degrees: Double): Double = ((degrees % 360.0) + 360.0) % 360.0

    private fun roundToStep(value: Double, step: Double): Long =
        ((value / step).roundToLong()) * step.toLong()

    private fun integer(value: Long): String =
        NumberFormat.getIntegerInstance(Locale.getDefault()).format(value)

    /** Within this much of the camera axis, no left or right is worth stating. */
    private const val AHEAD_DEGREES: Double = 10.0
    private const val SLIGHT_DEGREES: Double = 40.0
    private const val BESIDE_DEGREES: Double = 100.0

    /** Past this, which side barely matters — the user has to turn right round. */
    private const val BEHIND_DEGREES: Double = 160.0
}
