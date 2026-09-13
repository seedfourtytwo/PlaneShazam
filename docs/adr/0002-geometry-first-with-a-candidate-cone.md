# Aircraft are identified by geometry, and we show every candidate in the cone

The app computes where each nearby aircraft *should* appear in the sky — from the
user's GPS position, the phone's orientation, and the aircraft's last reported
position — and draws a bubble there over the camera preview. The camera is not used
to identify anything in v1.

We show **every** aircraft whose computed position falls inside the pointing cone,
nearest-to-centre first, rather than picking one and claiming it is the answer.

## Why not lock on to one

A phone's compass is accurate to roughly ±10–15° in the field, and an airliner at
cruise subtends well under a degree. The hardware cannot honestly distinguish two
aircraft in the same patch of sky, so an app that always names one would be confidently
wrong over any approach path. Showing the candidates degrades honestly and still feels
like a single answer in the common case, because usually there is only one plane up
there.

## Why not computer vision

Recognising an aircraft type from its shape at 10 km is a research project, not a
feature — the plane is a few pixels across. What vision *can* do cheaply is find the
bright dot against the sky and tell us the compass is off by eight degrees, correcting
every bubble at once. That is the planned second step, and the overlay reads its
azimuth through a single correction offset from the start so that step only has to
compute one number.

## Consequences

Candidate selection is a filter, not a winner-takes-all: a cone half-angle of 12°, a
40 km slant-range limit (beyond which an airliner is close to the naked-eye resolution
limit), a 10° minimum elevation, and a hard cap on how many are tracked at once. Those
numbers are named constants because they will be tuned against real sightings, not
derived from first principles.
