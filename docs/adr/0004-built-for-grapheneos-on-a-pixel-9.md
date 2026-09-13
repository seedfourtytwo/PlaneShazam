# The target device is a Pixel 9 running GrapheneOS

Development and testing happen on one device: a Pixel 9 on GrapheneOS (Android 17,
API 37). That is not a neutral choice of test phone — it removes things a normal
Android app assumes exist, and it does so in ways that are silent rather than loud.

**No Google Play services, ever.** GrapheneOS ships without them and sandboxed Play is
opt-in and per-profile. So `play-services-location` and `FusedLocationProviderClient`
are unavailable: we use the platform `LocationManager` with `GPS_PROVIDER` named
explicitly. `NETWORK_PROVIDER` yields nothing, since GrapheneOS's network location is
opt-in and off by default, and `FUSED_PROVIDER` degrades to plain GNSS without it. For
an app used outdoors under open sky this costs nothing — assisted GNSS still works, so
the time to first fix is close to stock. The same rule bars every other `play-services-*`
artifact from this project.

**One permission gates every sensor we need.** GrapheneOS adds `OTHER_SENSORS`, shown
to the user as "Sensors", covering the accelerometer, gyroscope, magnetometer and the
fused rotation vector alike. It is granted by default, and an app cannot declare or
request it — the OS injects it, and the user controls it from settings. The dangerous
part is how denial presents: `getDefaultSensor` still returns a non-null sensor, so the
usual availability check passes and the app simply never receives an event. Detection
must be the return value of `registerListener` plus a timeout on the first reading, and
the app must then tell the user exactly which toggle to flip.

**Internet is a revocable permission that lies when revoked.** GrapheneOS shows a
network toggle at install time, and when it is off the OS reports the network as down
rather than reporting a denial — so "no signal" and "you revoked my access" are
indistinguishable through normal APIs. We set the `android.permission.INTERNET.mode`
meta-data to `runtime` so genuine denials surface as denials, and the offline handling
has to be good regardless, since it is now doing double duty.

**Hardened memory will matter when computer vision arrives.** hardened_malloc applies to
this app by default and memory tagging can be forced on. Native libraries such as TFLite
or OpenCV that carry latent memory bugs abort here while surviving on stock Android.
That is the library's bug being caught, not a GrapheneOS fault; diagnose with the
per-app exploit-protection compatibility mode and fix upstream rather than shipping with
protection disabled. NNAPI is not the escape route — Google deprecated it in Android 15.

## Consequences

None of this is visible from the code, and most of it fails silently, so a future reader
debugging "the app gets no sensor readings" or "location never arrives" should start
here before suspecting the maths.
