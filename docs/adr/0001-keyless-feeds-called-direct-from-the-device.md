# Live traffic comes from keyless community feeds, called straight from the phone

flightPointer needs the positions of aircraft near the user, refreshed every few
seconds. We call **adsb.fi** directly from the device, with **adsb.lol** as a
failover, and no backend of our own.

Both are keyless: there is no secret to protect, so the usual reason for putting a
server between a phone and an API disappears. They return registration, ICAO type
and a human-readable description alongside the position, so nothing extra is needed
to name the aircraft. And they accept a radius query from a point, which is exactly
the question this app asks.

## Considered options

- **OpenSky** — free and well documented, but its terms restrict the REST API to
  non-profit research and education and require a written licence for "integration
  into a live product, service, or automated system". Disqualified at any tier.
- **ADSBExchange** ($10/mo) — its terms forbid presenting the data to end users who
  are not themselves subscribers, which is precisely the shape of this app.
- **FlightAware AeroAPI** — the Personal tier is personal/academic only; a consumer
  app needs the Standard tier at a $100/month minimum.
- **Flightradar24** — no free tier, and it bills credits *per aircraft returned*, so
  the $9/month plan buys roughly 166 refreshes of a busy sky per month.
- **AirLabs** ($19 per 10k requests) — the best paid fit if we ever need one: native
  bounding-box query, route included, and a signing scheme that keeps the key off the
  device. Held in reserve.
- **Our own backend proxy** — buys shared caching across users and one place to swap
  providers, at the cost of a server to run, pay for and keep alive. Pointless while
  there is no key to hide and one user.

## Consequences

adsb.fi's terms are **personal, non-commercial use only**, and require crediting them
with a link. That is fine for a personal build, and fine for publishing the source,
since anyone who builds it is then making their own personal use. It is *not* fine for
a Play Store listing — free does not mean non-commercial — so shipping publicly means
either asking adsb.fi for permission (they invite the email, and feeding a receiver is
the currency those projects run on) or moving to AirLabs behind a proxy.

The public endpoints allow one request per second per IP, and failed requests count
against that limit, so the client rate-limits itself and backs off rather than retrying
hard. Everything about the provider sits behind one interface, so replacing it later is
a day's work, not a rewrite.
