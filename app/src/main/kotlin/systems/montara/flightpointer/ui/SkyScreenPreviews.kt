package systems.montara.flightpointer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import systems.montara.flightpointer.engine.Attribution
import systems.montara.flightpointer.engine.ProjectedCandidate
import systems.montara.flightpointer.engine.SkyState
import systems.montara.flightpointer.engine.SkyStatus
import systems.montara.flightpointer.model.Aircraft
import systems.montara.flightpointer.model.Callsign
import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.Fix
import systems.montara.flightpointer.model.IcaoHex
import systems.montara.flightpointer.model.OrientationAccuracy
import systems.montara.flightpointer.model.Route
import systems.montara.flightpointer.model.SkyPosition
import systems.montara.flightpointer.model.Traffic
import systems.montara.flightpointer.model.Units

/**
 * Every state of the screen, as a picture.
 *
 * Nobody can see this app without standing outside holding a phone at the sky,
 * so these are how the work gets looked at. There is one for each [SkyStatus],
 * one for each thing that can be missing from an aircraft's data, and one for
 * each compass-accuracy warning — all fed by hand-built [SkyState]s.
 *
 * The camera stand-in behind them is a bright-sky-over-dark-ground gradient
 * rather than a flat grey, because legibility against both is the whole design
 * problem here and a preview that hides it is worth nothing.
 */
private const val PIXEL_9 = "spec:width=411dp,height=923dp,dpi=420"

// ---------------------------------------------------------------- happy path

/** One aircraft, dead centre, everything known. The picture the app exists for. */
@Preview(name = "Tracking · one aircraft", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewSingleAircraft() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.Tracking,
            inCone = listOf(projected(airFrance(), x = 0.5, y = 0.38)),
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
        ),
    )
}

/**
 * Four aircraft in the cone at once, one of them off the edge of the image.
 *
 * The point of this preview: the screen must not pretend to know which one the
 * user means. The nearest to the centre is emphasised and named in full, the
 * others are named too, and the count at the bottom says how many there are.
 */
@Preview(name = "Tracking · busy cone (4)", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewBusyCone() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.Tracking,
            inCone = listOf(
                projected(airFrance(), x = 0.47, y = 0.44, separation = 1.1),
                projected(ryanair(), x = 0.72, y = 0.26, separation = 3.4),
                projected(businessJet(), x = 0.24, y = 0.62, separation = 5.0),
                // Inside the round cone, past the rectangular edge of the image.
                projected(cargo(), x = 1.06, y = 0.34, separation = 6.2, inFrame = false),
            ),
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
        ),
    )
}

/** A pinned aircraft: the numbers stop moving, the ring keeps following it. */
@Preview(name = "Tracking · pinned", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewPinned() {
    val pinned = airFrance()
    PreviewScreen(
        SkyState(
            status = SkyStatus.Tracking,
            inCone = listOf(
                projected(pinned, x = 0.58, y = 0.3),
                projected(ryanair(), x = 0.33, y = 0.5, separation = 4.0),
            ),
            pinned = pinned.traffic.aircraft.hex,
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            routeAttribution = ADSBDB,
            positionsAgeMillis = 2_400L,
        ),
    )
}

/**
 * Pinned, with no route to show — the field test's private jet.
 *
 * The card leads with the type, which the app does know, and mentions the missing
 * route quietly on the line below. "Route unknown" in the largest type on the card,
 * above the type, the registration and the distance, is what this preview exists to
 * stop coming back.
 */
@Preview(name = "Pinned · route unknown", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewPinnedRouteUnknown() {
    val pinned = citation()
    PreviewScreen(
        SkyState(
            status = SkyStatus.Tracking,
            inCone = listOf(projected(pinned, x = 0.46, y = 0.34)),
            pinned = pinned.traffic.aircraft.hex,
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
            pointingAzimuthDegrees = 311.0,
        ),
    )
}

/**
 * Everything that can be absent, absent at once: no callsign so no route, no
 * type, no registration, and no track — which must read as "not transmitted"
 * rather than as an arrow pointing north.
 */
@Preview(name = "Tracking · nothing transmitted", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewSparseData() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.Tracking,
            inCone = listOf(projected(unknownAircraft(), x = 0.5, y = 0.42)),
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
        ),
    )
}

/** An aircraft the phone is pointed at that has no pixel to sit on. */
@Preview(name = "Tracking · off the edge", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewOffEdge() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.Tracking,
            inCone = listOf(
                projected(cargo(), x = -0.08, y = 0.3, inFrame = false),
                projected(ryanair(), x = 0.52, y = 1.07, separation = 6.0, inFrame = false),
            ),
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
        ),
    )
}

// --------------------------------------------------------- the aircraft list

/**
 * Two aircraft, both on screen: the list at its simplest.
 *
 * Nothing is hidden, so there is no control to reveal anything — an expander that
 * reveals nothing would be a button that does nothing. This is also the picture that
 * says the list exists at all while the app is tracking, which is the whole change:
 * before this, anything in the cone replaced the list with a count.
 */
@Preview(name = "List · two aircraft", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewListOfTwo() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.Tracking,
            inCone = listOf(
                projected(airFrance(), x = 0.44, y = 0.36, separation = 1.2),
                projected(citation(), x = 0.66, y = 0.55, separation = 4.1),
            ),
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
            pointingAzimuthDegrees = 76.0,
        ),
    )
}

/**
 * A full sky: ten aircraft, four of them in the cone, six a turn away.
 *
 * Collapsed, which is the default whenever there are more than three, so the camera
 * keeps the screen. Three rows and "+7 more" — and the three are the three the user
 * is most likely to want, because in-cone comes first and the engine has already
 * sorted each group by how little work it is to look at.
 */
@Preview(name = "List · busy sky (10), collapsed", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewBusySkyCollapsed() {
    PreviewScreen(busySky())
}

/**
 * The same ten, expanded and scrolled into the middle.
 *
 * The list alone rather than the whole screen, because "expanded" and "scrolled to
 * row five" live inside the panel's own state and a preview cannot reach in and set
 * them — so the panel takes them as parameters, and this is what that is for. Above
 * it on a real phone is the camera, unchanged.
 *
 * Two things to check here. The list stops at 45% of the window however many rows
 * there are, so more than half the sky is still visible; and the control at the
 * bottom has turned into the way back, in the same place the user tapped to get here.
 */
@Preview(name = "List · busy sky (10), expanded", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewBusySkyExpanded() {
    val state = busySky()
    Box(Modifier.fillMaxSize().background(Instrument.Ink)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Spacer(Modifier.weight(1f))
            AircraftListPanel(
                rows = aircraftRows(state.inCone, state.nearby),
                selected = state.pinned,
                pointingAzimuthDegrees = state.pointingAzimuthDegrees,
                expanded = true,
                onToggleExpanded = {},
                listState = rememberLazyListState(initialFirstVisibleItemIndex = 4),
                onTapAircraft = {},
            )
        }
    }
}

/**
 * One aircraft chosen, and it is in the cone: the picture the whole feature rests on.
 *
 * The user tapped a row and looked up. What has to happen is that exactly one thing
 * in the sky changed and it is impossible to miss — a heavier amber ring with a halo
 * and four ticks, named in amber beside it, while the three cyan rings around it step
 * back to dim. If two marks compete for attention in this preview, the feature has
 * failed and nothing else about it matters.
 */
@Preview(name = "List · selected, in the cone", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewSelectedInCone() {
    val chosen = ryanair()
    PreviewScreen(
        SkyState(
            status = SkyStatus.Tracking,
            inCone = listOf(
                projected(airFrance(), x = 0.5, y = 0.31, separation = 0.9),
                projected(chosen, x = 0.33, y = 0.52, separation = 2.6),
                projected(businessJet(), x = 0.71, y = 0.44, separation = 4.4),
                projected(easyJet(), x = 0.58, y = 0.66, separation = 5.6),
            ),
            nearby = listOf(
                candidateAt(lightAircraft(), azimuth = 214.0, rangeKm = 9.1, separation = 62.0),
                candidateAt(militaryTransport(), azimuth = 298.0, rangeKm = 36.4, separation = 141.0),
            ),
            pinned = chosen.traffic.aircraft.hex,
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
            pointingAzimuthDegrees = 61.0,
        ),
    )
}

/**
 * One aircraft chosen from further down the list, where it is still a turn away.
 *
 * Tracking, so other aircraft are on screen and keep their rings — but the amber row
 * and its amber needle belong to something that is not in the picture yet, and the
 * needle swings as the user turns. Worth looking at because there is no pinned card
 * here: the card reads from what is in the cone, and this aircraft is not, so the row
 * is the only thing carrying the selection until the user turns far enough.
 */
@Preview(name = "List · selected, further round", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewSelectedNearby() {
    val chosen = medevacHelicopter()
    PreviewScreen(
        SkyState(
            status = SkyStatus.Tracking,
            inCone = listOf(
                projected(airFrance(), x = 0.52, y = 0.4, separation = 1.6),
                projected(cargo(), x = 0.28, y = 0.61, separation = 4.8),
            ),
            nearby = listOf(
                candidateAt(chosen, azimuth = 141.0, rangeKm = 4.7, separation = 58.0),
                candidateAt(citation(), azimuth = 196.0, rangeKm = 22.8, separation = 104.0),
                candidateAt(lightAircraft(), azimuth = 243.0, rangeKm = 11.9, separation = 152.0),
                candidateAt(unknownAircraft(), azimuth = 288.0, rangeKm = 18.3, separation = 168.0),
            ),
            pinned = chosen.traffic.aircraft.hex,
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
            pointingAzimuthDegrees = 88.0,
        ),
    )
}

/**
 * Empty sky, and the same list underneath the heading that was always there.
 *
 * The count, the words and the big arrow are unchanged — and the arrow is amber
 * because it is following the aircraft the user chose, four rows down, behind the
 * control. The list below it is the same component the tracking states use, not a
 * second one built for this screen.
 */
@Preview(name = "List · under the empty-sky heading", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewNothingInViewWithList() {
    val chosen = lightAircraft()
    PreviewScreen(
        SkyState(
            status = SkyStatus.NothingInView(nearbyCount = 7, nearestBearingDegrees = 47.0),
            nearby = listOf(
                candidateAt(ryanair(), azimuth = 47.0, rangeKm = 6.8, separation = 21.0),
                candidateAt(easyJet(), azimuth = 88.0, rangeKm = 15.3, separation = 54.0),
                candidateAt(citation(), azimuth = 311.0, rangeKm = 22.8, separation = 71.0),
                candidateAt(chosen, azimuth = 129.0, rangeKm = 9.1, separation = 96.0),
                candidateAt(cargo(), azimuth = 204.0, rangeKm = 41.2, separation = 128.0),
                candidateAt(militaryTransport(), azimuth = 251.0, rangeKm = 36.4, separation = 149.0),
                candidateAt(unknownAircraft(), azimuth = 287.0, rangeKm = 18.3, separation = 174.0),
            ),
            pinned = chosen.traffic.aircraft.hex,
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
            pointingAzimuthDegrees = 26.0,
        ),
    )
}

/**
 * Ten aircraft as the real feed hands them over: airline callsigns, two airframes
 * with no callsign at all so the registration is their only name, one with a callsign
 * and no registration, and one that transmits nothing but its hex.
 *
 * One of the four in the cone is past the edge of the picture, which is what the cone
 * being round and the screen being rectangular does — its row gets a chevron rather
 * than a ring, pointing the same way the one in the sky does.
 */
private fun busySky(): SkyState = SkyState(
    status = SkyStatus.Tracking,
    inCone = listOf(
        projected(airFrance(), x = 0.48, y = 0.38, separation = 1.1),
        projected(ryanair(), x = 0.67, y = 0.29, separation = 3.0),
        projected(unknownAircraft(), x = 0.31, y = 0.57, separation = 4.6),
        projected(cargo(), x = 1.07, y = 0.41, separation = 6.3, inFrame = false),
    ),
    nearby = listOf(
        candidateAt(easyJet(), azimuth = 103.0, rangeKm = 15.3, separation = 27.0),
        candidateAt(citation(), azimuth = 138.0, rangeKm = 22.8, separation = 63.0),
        candidateAt(medevacHelicopter(), azimuth = 172.0, rangeKm = 4.7, separation = 88.0),
        candidateAt(businessJet(), azimuth = 221.0, rangeKm = 24.6, separation = 119.0),
        candidateAt(lightAircraft(), azimuth = 264.0, rangeKm = 9.1, separation = 147.0),
        candidateAt(militaryTransport(), azimuth = 309.0, rangeKm = 36.4, separation = 166.0),
    ),
    orientationAccuracy = OrientationAccuracy.HIGH,
    attribution = ADSB_FI,
    positionsAgeMillis = 2_400L,
    pointingAzimuthDegrees = 82.0,
)

// ------------------------------------------------------------ compass warning

@Preview(name = "Compass · low", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewCompassLow() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.Tracking,
            inCone = listOf(projected(airFrance(), x = 0.44, y = 0.4)),
            orientationAccuracy = OrientationAccuracy.LOW,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
        ),
    )
}

@Preview(name = "Compass · unreliable", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewCompassUnreliable() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.Tracking,
            inCone = listOf(projected(airFrance(), x = 0.55, y = 0.52)),
            orientationAccuracy = OrientationAccuracy.UNRELIABLE,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
        ),
    )
}

// ------------------------------------------------------------- nothing in view

/**
 * The state that makes the app usable: working perfectly, pointed at empty sky.
 *
 * The one the field test complained about, and the one to look at first. Three
 * aircraft, three rows, three arrows — each turned by how far *this* user must
 * pivot, not by a compass bearing — and three different kinds of name, because
 * that is what the feed hands over: a callsign, a registration with no callsign at
 * all, and an airframe that transmits nothing but its hex.
 *
 * Facing 015°, so the rows read right (+32°), left (-64°) and behind (+190° →
 * -170°). The order is the engine's: how far round each one is, nearest turn first.
 */
@Preview(name = "Nothing in view · 3 nearby", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewNothingInView() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.NothingInView(nearbyCount = 3, nearestBearingDegrees = 47.0),
            nearby = listOf(
                candidateAt(ryanair(), azimuth = 47.0, rangeKm = 14.2, separation = 34.0),
                candidateAt(citation(), azimuth = 311.0, rangeKm = 22.8, separation = 66.0),
                candidateAt(unknownAircraft(), azimuth = 205.0, rangeKm = 38.1, separation = 172.0),
            ),
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
            pointingAzimuthDegrees = 15.0,
        ),
    )
}

/** One nearby aircraft: a heading of one, a single row, no overflow line. */
@Preview(name = "Nothing in view · 1 nearby", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewOneNearby() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.NothingInView(nearbyCount = 1, nearestBearingDegrees = 8.0),
            nearby = listOf(candidateAt(ryanair(), azimuth = 8.0, rangeKm = 9.6, separation = 12.0)),
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
            pointingAzimuthDegrees = 352.0,
        ),
    )
}

/**
 * Six nearby: three rows and a control that reveals the other three.
 *
 * The cut is at the bottom of the list on purpose — the list is ordered by how far
 * the user must turn, so what sits behind the control is what they are least likely
 * to turn towards. They can still get at it; it just is not in the way.
 */
@Preview(name = "Nothing in view · overflow (6)", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewNearbyOverflow() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.NothingInView(nearbyCount = 6, nearestBearingDegrees = 30.0),
            nearby = listOf(
                candidateAt(ryanair(), azimuth = 30.0, rangeKm = 7.4, separation = 18.0),
                candidateAt(citation(), azimuth = 66.0, rangeKm = 19.0, separation = 51.0),
                candidateAt(airFrance(), azimuth = 128.0, rangeKm = 31.5, separation = 109.0),
                candidateAt(businessJet(), azimuth = 214.0, rangeKm = 24.6, separation = 148.0),
                candidateAt(cargo(), azimuth = 259.0, rangeKm = 41.2, separation = 163.0),
                candidateAt(unknownAircraft(), azimuth = 298.0, rangeKm = 18.3, separation = 171.0),
            ),
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
            pointingAzimuthDegrees = 12.0,
        ),
    )
}

/**
 * The phone aimed at the zenith, where its own azimuth is meaningless.
 *
 * No turn can be computed, so none is claimed: the dial goes back to north-up, the
 * rows give compass bearings, and a line above them says in words why — rather than
 * an arrow that looks like an instruction and is not one.
 */
@Preview(name = "Nothing in view · straight up", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewNearbyZenith() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.NothingInView(nearbyCount = 3, nearestBearingDegrees = 47.0),
            nearby = listOf(
                candidateAt(ryanair(), azimuth = 47.0, rangeKm = 14.2, separation = 34.0),
                candidateAt(citation(), azimuth = 311.0, rangeKm = 22.8, separation = 66.0),
                candidateAt(unknownAircraft(), azimuth = 205.0, rangeKm = 38.1, separation = 172.0),
            ),
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
            pointingAzimuthDegrees = null,
        ),
    )
}

/** Nothing in view and nothing nearby either: still working, still says so. */
@Preview(name = "Nothing in view · empty range", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewNothingNearby() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.NothingInView(nearbyCount = 0, nearestBearingDegrees = null),
            orientationAccuracy = OrientationAccuracy.MEDIUM,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
        ),
    )
}

/** Aircraft around, but no bearing for the nearest one. */
@Preview(name = "Nothing in view · no bearing", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewNothingNoBearing() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.NothingInView(nearbyCount = 2, nearestBearingDegrees = null),
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 2_400L,
        ),
    )
}

// ------------------------------------------------------------- blocked states

@Preview(name = "Needs camera permission", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewNeedsCamera() {
    PreviewScreen(SkyState(status = SkyStatus.NeedsCameraPermission, attribution = ADSB_FI))
}

@Preview(name = "Needs location permission", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewNeedsLocation() {
    PreviewScreen(SkyState(status = SkyStatus.NeedsLocationPermission, attribution = ADSB_FI))
}

/** The one permission nothing can ask for, so the words have to be the route there. */
@Preview(name = "Sensors blocked", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewSensorsBlocked() {
    PreviewScreen(SkyState(status = SkyStatus.SensorsBlocked, attribution = ADSB_FI))
}

@Preview(name = "Location disabled", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewLocationDisabled() {
    PreviewScreen(SkyState(status = SkyStatus.LocationDisabled, attribution = ADSB_FI))
}

/** Transient and self-resolving, so the image stays live underneath. */
@Preview(name = "Waiting for fix", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewWaitingForFix() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.WaitingForFix,
            orientationAccuracy = OrientationAccuracy.MEDIUM,
            attribution = ADSB_FI,
        ),
    )
}

@Preview(name = "Offline", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewOffline() {
    PreviewScreen(SkyState(status = SkyStatus.Offline, attribution = ADSB_FI))
}

/** Deliberately slowed down, not broken — amber, low profile, camera still live. */
@Preview(name = "Rate limited", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewRateLimited() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.RateLimited,
            orientationAccuracy = OrientationAccuracy.HIGH,
            attribution = ADSB_FI,
            positionsAgeMillis = 21_000L,
        ),
    )
}

@Preview(name = "Provider error · with detail", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewProviderError() {
    PreviewScreen(
        SkyState(status = SkyStatus.ProviderError("HTTP 502"), attribution = ADSB_FI),
    )
}

@Preview(name = "Provider error · no detail", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewProviderErrorBare() {
    PreviewScreen(SkyState(status = SkyStatus.ProviderError(null), attribution = ADSB_FI))
}

/** Tracking with an empty list should be impossible. If it happens, it shows. */
@Preview(name = "Impossible · tracking nothing", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewInconsistentState() {
    PreviewScreen(SkyState(status = SkyStatus.Tracking, attribution = ADSB_FI))
}

/** No attribution yet: the footer shows the age alone rather than an empty plate. */
@Preview(name = "No attribution yet", device = PIXEL_9, showBackground = true)
@Composable
private fun PreviewWithoutAttribution() {
    PreviewScreen(
        SkyState(
            status = SkyStatus.Tracking,
            inCone = listOf(projected(ryanair(), x = 0.5, y = 0.45)),
            orientationAccuracy = OrientationAccuracy.HIGH,
            positionsAgeMillis = 800L,
        ),
    )
}

// ------------------------------------------------------------------- plumbing

@Composable
private fun PreviewScreen(state: SkyState) {
    SkyScreen(state = state, onTapAircraft = {}, onRequestPermissions = {})
}

private val ADSB_FI = Attribution(name = "adsb.fi", url = "https://adsb.fi")

private val ADSBDB = Attribution(name = "adsbdb.com", url = "https://www.adsbdb.com")

/** Routes as the core's route lookup supplies them. */
private val PREVIEW_ROUTES: Map<String, Route> = mapOf(
    "FR8412" to Route(
        airline = "Ryanair",
        originIata = "BVA",
        originName = "Paris Beauvais",
        destinationIata = "DUB",
        destinationName = "Dublin",
    ),
    "GTI4109" to Route(
        airline = "Atlas Air",
        originIata = "JFK",
        originName = "New York",
        destinationIata = "FRA",
        destinationName = "Frankfurt",
    ),
    "AFR1234" to Route(
        airline = "Air France",
        originIata = "CDG",
        originName = "Paris Charles de Gaulle",
        destinationIata = "JFK",
        destinationName = "New York",
    ),
)

private fun projected(
    candidate: Candidate,
    x: Double,
    y: Double,
    separation: Double = candidate.separationDegrees,
    inFrame: Boolean = true,
): ProjectedCandidate = ProjectedCandidate(
    candidate = candidate.copy(separationDegrees = separation),
    x = x,
    y = y,
    inFrame = inFrame,
    // As a resolved route would arrive: attached to the candidate the engine
    // projected. The business jet is deliberately missing from the map, so the
    // busy cone always contains one aircraft whose route is not known.
    route = PREVIEW_ROUTES[candidate.traffic.callsign?.value],
)

/**
 * A nearby aircraft as the engine would hand it over.
 *
 * [separation] is not decoration: the engine sorts `nearby` by it, so it is what
 * decides the order of the rows and which of them the overflow line stands for. It
 * is a little larger than the bare difference in azimuth would suggest, because the
 * real thing is an angle in three dimensions and the phone is tilted up.
 */
private fun candidateAt(
    candidate: Candidate,
    azimuth: Double,
    rangeKm: Double,
    separation: Double = candidate.separationDegrees,
): Candidate =
    candidate.copy(
        sky = candidate.sky.copy(azimuthDegrees = azimuth, slantRangeMeters = rangeKm * 1000.0),
        separationDegrees = separation,
    )

private fun airFrance(): Candidate = candidate(
    hex = "3944ed",
    callsign = "AFR1234",
    registration = "F-GKXA",
    typeCode = "A320",
    typeDescription = "Airbus A320-214",
    rangeKm = 11.4,
    altitudeM = 10_350.0,
    speedKmh = 875.0,
    trackDegrees = 284.0,
    elevation = 47.0,
    azimuth = 190.0,
    separation = 1.4,
    ageSeconds = 2.0,
)

private fun ryanair(): Candidate = candidate(
    hex = "4ca7b4",
    callsign = "FR8412",
    registration = "EI-DYK",
    typeCode = "B738",
    typeDescription = "Boeing 737-800",
    rangeKm = 6.8,
    altitudeM = 3_650.0,
    speedKmh = 520.0,
    trackDegrees = 42.0,
    elevation = 32.0,
    azimuth = 47.0,
    separation = 3.2,
    ageSeconds = 4.0,
)

private fun businessJet(): Candidate = candidate(
    hex = "4b1815",
    callsign = "LX7201",
    registration = "HB-JEK",
    typeCode = "GLF6",
    typeDescription = "Gulfstream G650",
    rangeKm = 24.6,
    altitudeM = 12_500.0,
    speedKmh = 905.0,
    trackDegrees = 118.0,
    elevation = 28.0,
    azimuth = 122.0,
    separation = 5.0,
    ageSeconds = 6.0,
)

/**
 * The aircraft the first field test actually found: a private jet, no published
 * route, and — as light aviation often does — no callsign transmitted either, so
 * the registration is the only name it has.
 */
private fun citation(): Candidate = candidate(
    hex = "3985ab",
    callsign = null,
    registration = "F-HCJT",
    typeCode = "C25A",
    typeDescription = "Cessna Citation CJ2+",
    rangeKm = 22.8,
    altitudeM = 8_500.0,
    speedKmh = 690.0,
    trackDegrees = 203.0,
    elevation = 24.0,
    azimuth = 311.0,
    separation = 4.2,
    ageSeconds = 3.0,
)

private fun cargo(): Candidate = candidate(
    hex = "a1b2c3",
    callsign = "GTI4109",
    registration = "N409MC",
    typeCode = "B744",
    typeDescription = "Boeing 747-400F",
    rangeKm = 41.2,
    altitudeM = 11_000.0,
    speedKmh = 940.0,
    trackDegrees = 76.0,
    elevation = 14.0,
    azimuth = 311.0,
    separation = 6.1,
    ageSeconds = 9.0,
)

private fun easyJet(): Candidate = candidate(
    hex = "4ca9f2",
    callsign = "EZY54BK",
    registration = "G-EZTK",
    typeCode = "A320",
    typeDescription = "Airbus A320-214",
    rangeKm = 15.3,
    altitudeM = 9_750.0,
    speedKmh = 840.0,
    trackDegrees = 251.0,
    elevation = 38.0,
    azimuth = 103.0,
    separation = 2.7,
    ageSeconds = 3.0,
)

/**
 * A rescue helicopter: low, slow, close, and — like most light aviation — transmitting
 * no callsign, so its registration is the only name the list can give it.
 */
private fun medevacHelicopter(): Candidate = candidate(
    hex = "3a1c04",
    callsign = null,
    registration = "F-HGSA",
    typeCode = "EC45",
    typeDescription = "Airbus H145",
    rangeKm = 4.7,
    altitudeM = 620.0,
    speedKmh = 215.0,
    trackDegrees = 17.0,
    elevation = 11.0,
    azimuth = 141.0,
    separation = 8.0,
    ageSeconds = 5.0,
)

/** A club aeroplane, registration only, barely above the trees. */
private fun lightAircraft(): Candidate = candidate(
    hex = "39a7c1",
    callsign = null,
    registration = "F-GKJD",
    typeCode = "DR40",
    typeDescription = "Robin DR400",
    rangeKm = 9.1,
    altitudeM = 1_150.0,
    speedKmh = 195.0,
    trackDegrees = 328.0,
    elevation = 8.0,
    azimuth = 214.0,
    separation = 12.0,
    ageSeconds = 11.0,
)

/** The other way round from the helicopter: a callsign, and no registration at all. */
private fun militaryTransport(): Candidate = candidate(
    hex = "3b7a16",
    callsign = "CTM2041",
    registration = null,
    typeCode = "A400",
    typeDescription = "Airbus A400M Atlas",
    rangeKm = 36.4,
    altitudeM = 7_300.0,
    speedKmh = 610.0,
    trackDegrees = 94.0,
    elevation = 19.0,
    azimuth = 298.0,
    separation = 15.0,
    ageSeconds = 8.0,
)

/**
 * The worst case the feed can hand over: an airframe with a hex and a position
 * and nothing else. No callsign, so no route can ever be looked up; no type; no
 * registration; and a track of zero, which is how "no track transmitted" reaches
 * the UI.
 */
private fun unknownAircraft(): Candidate = candidate(
    hex = "3c4b26",
    callsign = null,
    registration = null,
    typeCode = null,
    typeDescription = null,
    rangeKm = 18.3,
    altitudeM = 2_100.0,
    speedKmh = 410.0,
    trackDegrees = 0.0,
    elevation = 21.0,
    azimuth = 88.0,
    separation = 2.0,
    ageSeconds = 17.0,
)

private fun candidate(
    hex: String,
    callsign: String?,
    registration: String?,
    typeCode: String?,
    typeDescription: String?,
    rangeKm: Double,
    altitudeM: Double,
    speedKmh: Double,
    trackDegrees: Double,
    elevation: Double,
    azimuth: Double,
    separation: Double,
    ageSeconds: Double,
): Candidate = Candidate(
    traffic = Traffic(
        aircraft = Aircraft(
            hex = IcaoHex(hex),
            registration = registration,
            typeCode = typeCode,
            typeDescription = typeDescription,
        ),
        callsign = callsign?.let(::Callsign),
        fix = Fix(
            latitude = 48.86,
            longitude = 2.35,
            altitudeMeters = altitudeM,
            groundSpeedMps = speedKmh / 3.6,
            trackDegrees = trackDegrees,
            verticalRateMps = Units.feetPerMinuteToMps(-640.0),
            ageSeconds = ageSeconds,
        ),
    ),
    sky = SkyPosition(
        azimuthDegrees = azimuth,
        elevationDegrees = elevation,
        slantRangeMeters = rangeKm * 1000.0,
    ),
    separationDegrees = separation,
)
