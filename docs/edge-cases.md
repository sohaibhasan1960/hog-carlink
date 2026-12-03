# HOG CarLink: edge cases to write down before building

Review 2026-12-03, item 99. Several faults were found in the car rather than in tests (one-finger zoom near the screen
edge, the adhan cutting off the Quran, auto-off missing the car leaving). Before writing code for a feature, list the
cases below that apply, and turn each one into a JVM unit test on a pure decision function (see `PrayerResume`,
`AaLiveness`, `CarNetPolicy`, `OneFingerZoom` for the pattern).

## Screen and touch
- Touch at the very edge of the frame (x = 0, x = width - 1) and in each corner.
- Head units that send only one finger, and ones that send a real second finger.
- The session ends in the middle of a gesture (finger still down).
- Right-to-left layout (Arabic) and a large system font.

## Time and state
- The process is killed in the middle and restarted (anything kept only in memory is gone).
- Screen off / phone dozing: timers posted with `postDelayed` may run late without a wake lock.
- Two events in the same second (Stop then Start, adhan then iqama, car on then off).
- The phone reboots; the app is updated while a session runs.

## Network and car
- No network, slow network, network lost in the middle (tunnel).
- The car is off, out of range, or a different saved car is nearby.
- The app is in the background (Android refuses some requests instantly).
- Home Wi-Fi and car Wi-Fi both present.

## Audio
- Another app is playing (music, navigation prompt, voice message, call).
- Audio focus lost and regained; playback asked to pause while still loading.

## Data and privacy
- Logs and reports: no network names, places, addresses or codes in plain text.
- Values from storage may be missing or corrupt; reading them must not crash.

## Before release
- `./gradlew testDebugUnitTest lintRelease assembleRelease` passes.
- New code is present in the APK (search the dex for a log marker).
- After install, check the touched screens on the phone; car-only behaviour waits for the next trip's log.
