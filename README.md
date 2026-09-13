# flightPointer

Point your phone at a plane overhead and see what it is. Shazam, for aircraft.

Android first. The app takes your position from GPS, the direction you are pointing
from the phone's orientation sensors, and the positions of nearby aircraft from a live
ADS-B feed, then draws a bubble over the camera preview where each one should appear.

## Status

Proof of concept. The pure logic — geometry and the data layer — lives in `:core` and
runs as ordinary JVM tests, no emulator required. The Android app module is not built
yet.

## Layout

```
CONTEXT.md          domain glossary: Aircraft, Flight, Fix, Observer, Candidate, Sighting
docs/adr/           decisions, and why they went the way they did
core/               pure Kotlin: model, sky geometry, traffic feed. No Android imports.
```

`:core` deliberately has no dependency on Android. If something in it cannot be tested
on the JVM, it is in the wrong module.

## Running the tests

```bash
./gradlew :core:test
```

There is one live test that really calls adsb.fi; it is skipped unless you ask for it,
so the suite works offline.

## What it shows

Origin and destination, aircraft type, distance from you, altitude, ground speed, and
the direction it is travelling. Metric by default.

## Attribution

Live traffic from [adsb.fi](https://adsb.fi/), with [adsb.lol](https://adsb.lol/) as a
fallback. Routes from [adsbdb](https://api.adsbdb.com/). See
[ADR 0001](docs/adr/0001-keyless-feeds-called-direct-from-the-device.md) for the terms
these come with — they matter before this is ever published.
