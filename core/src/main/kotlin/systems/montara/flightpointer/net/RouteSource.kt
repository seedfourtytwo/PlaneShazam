package systems.montara.flightpointer.net

import systems.montara.flightpointer.model.Callsign
import systems.montara.flightpointer.model.Route

/**
 * Where a Flight started and where it is going, looked up by Callsign.
 *
 * On demand only: the route for one aircraft the user tapped, never for every
 * aircraft in a poll.
 */
interface RouteSource {
    suspend fun routeFor(callsign: Callsign): RouteResult
}

sealed interface RouteResult {

    /** @param attribution credit line that must be shown with the route. */
    data class Found(val route: Route, val attribution: String) : RouteResult

    /** The callsign is not in the database — common for GA and military. */
    data object NotFound : RouteResult

    /** The lookup did not happen. Worth retrying later, unlike [NotFound]. */
    data class Failed(val detail: String) : RouteResult
}
