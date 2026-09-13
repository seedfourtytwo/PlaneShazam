# Native Kotlin, even though working JavaScript for this already exists

A sibling project (`montara-systems/energy-ui`) already polls the same flight feeds and
carries a tested module of bearing, distance, elevation and dead-reckoning maths in
plain JavaScript. React Native could have imported it unchanged. We are writing
flightPointer in Kotlin with Jetpack Compose and CameraX anyway, and reimplementing the
maths from scratch.

This app is almost entirely sensors, a camera surface and per-frame projection — the
areas where cross-platform layers are thinnest — and the planned computer-vision step
needs CameraX's frame analyser feeding an on-device model. Paying a permanent bridging
tax to save a one-off port of a few hundred lines of pure functions is the wrong trade,
especially as those functions come with an existing test suite that reads as a
specification.

The existing screen projection is not reusable regardless: it maps bearings onto a flat
360° panorama strip, which is not a camera projection and would be visibly wrong over a
live preview. That part had to be designed fresh no matter which language won.
