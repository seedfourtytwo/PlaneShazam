package systems.montara.flightpointer.net

/**
 * One keyless ADSBExchange-v2 feed. Both providers answer with the same body
 * shape but spell the request path differently, so the path is built per
 * provider and the response is parsed by the one parser.
 *
 * @param baseUrl absolute, ending in `/`; overridable so tests can point at a
 *   local server.
 * @param attribution credit line, with a link. Not decoration: adsb.fi's terms
 *   of use require the data to be credited wherever it is shown.
 */
class AdsbProvider(
    val name: String,
    val attribution: String,
    val baseUrl: String,
    private val pathFor: (latitude: String, longitude: String, nauticalMiles: Int) -> String,
) {
    fun urlFor(latitude: String, longitude: String, nauticalMiles: Int): String =
        baseUrl.trimEnd('/') + "/" + pathFor(latitude, longitude, nauticalMiles).trimStart('/')

    companion object {
        const val ADSB_FI = "adsb.fi"
        const val ADSB_LOL = "adsb.lol"

        /** Rate limited to one request per second per IP; 4xx replies count too. */
        fun adsbFi(baseUrl: String = "https://opendata.adsb.fi/api/v3/") = AdsbProvider(
            name = ADSB_FI,
            attribution = "Data by adsb.fi — https://adsb.fi",
            baseUrl = baseUrl,
            pathFor = { lat, lon, nm -> "lat/$lat/lon/$lon/dist/$nm" },
        )

        fun adsbLol(baseUrl: String = "https://api.adsb.lol/") = AdsbProvider(
            name = ADSB_LOL,
            attribution = "Data by adsb.lol — https://adsb.lol",
            baseUrl = baseUrl,
            pathFor = { lat, lon, nm -> "v2/point/$lat/$lon/$nm" },
        )

        /** adsb.fi first; adsb.lol is the spare wheel. */
        fun defaults(): List<AdsbProvider> = listOf(adsbFi(), adsbLol())
    }
}
