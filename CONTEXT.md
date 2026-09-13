# Context

Glossary for flightPointer. Terms only — no implementation details, no decisions.
Decisions live in `docs/adr/`.

## Aircraft

A physical airframe. Identified by its **ICAO hex** — a 24-bit address burned into
the transponder, unique to that airframe. Carries facts that change rarely:
registration (tail number), type code, type name, operator.

An Aircraft exists whether or not it is flying.

## Flight

One journey by one Aircraft: an origin, a destination, and a time. Identified by its
**Callsign** — what the crew transmits, e.g. `BAW117`. Changes daily; the same
Aircraft flies many Flights, and the same Callsign is flown by many Aircraft.

Origin and destination are properties of the Flight, never of the Aircraft.

## Callsign

The identifier an Aircraft transmits for the Flight it is currently operating. It is
the only key available for looking up origin and destination, so it is needed even
when it is not shown to the user.

A Flight with no Callsign transmitted has no discoverable route.

## Fix

One position report from an Aircraft at a moment in time: latitude, longitude,
altitude, ground speed, track, vertical rate, and the age of the report.

A Fix is always in the past. Between Fixes, an Aircraft's position is estimated,
never known.

## Track

The direction an Aircraft is moving over the ground, in degrees from true north.

**Not** the same as **Heading**, which is the direction the nose points. A crosswind
separates the two by several degrees. What a user sees from the ground is Track.

## Observer

The user's position and orientation at a moment: latitude, longitude, altitude, plus
where the phone is pointed — an azimuth (compass direction) and an elevation angle
(how far above the horizon).

Orientation always carries an accuracy; an Observer whose orientation accuracy is
unknown cannot support a Sighting.

## Candidate

An Aircraft whose estimated position falls inside the Observer's **pointing cone** —
the patch of sky the phone is currently aimed at.

Zero, one, or many Candidates can exist at once. More than one means the app cannot
distinguish them by pointing alone.

## Sighting

An Observer, a moment, and the Aircraft they were looking at: a person seeing a
specific plane from a specific place at a specific time.

A Sighting lasts as long as the phone stays pointed at the Aircraft. It is not a
record of anything — nothing about it outlives the session.
