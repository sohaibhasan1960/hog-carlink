# 0092. Phone could not join the car Wi-Fi: say it plainly

Status: accepted (2026-12-15)

## Context

Trip log 2026-12-15 22:55 (hog.68, ID.6): the phone joined the car over Bluetooth at once, but every car-network
request ended `car-net-miss kind=not-found` for 10 minutes. The Android Wi-Fi history shows what was behind it: the phone
found the car network (2.4 GHz, signal about -40 dBm) and passed the WPA handshake, but the car never gave it an IP address
(`level2FailureCode=DHCP`, `IP_CONFIGURATION_LOST` after about 18 s, 8 times; 10 more at 23:1x). Earlier the same day
every join to the same network succeeded. The owner confirmed the car's Wi-Fi was on. The owner pressed
"Wait for the car over Wi-Fi" four times, and the wait timed out at 600 s with 0/6 connections. The phone's Wi-Fi was on.

The app stayed silent. The only existing hint (`wl_hint_*`) comes after `CAR_NET_RETRY_MAX` retries, and it
tells the user to connect to the car's Wi-Fi by hand. That is the wrong fix when the car never turned its Wi-Fi on.

## Decision

The car is near (auto mode or Bluetooth seen in this wait), and the car network was not found for a whole request
(90 s; not an instant background refusal, not a request error). In that case:

- the status line reads "the car is near, but the phone could not join its Wi-Fi";
- one notification per wait says so and gives the fix: turn the car off and lock it until the screen goes dark, then
  start it again. Tapping it opens the app. The app cannot see DHCP itself, so the text does not claim the car Wi-Fi is off;
- the old "connect Wi-Fi yourself" hint is not shown in that wait;
- when the car network appears, the flag clears and the notification is removed.

Rule: `CarNetPolicy.carWifiDown(instant, reason, carNear)`. Log event: `TRIGGER car-wifi-down`.

## Consequences

- Retries continue as before. Only the message changes.
- Why the car stopped giving addresses is unknown. Likely candidates: its DHCP service hung, or its small address pool
  filled up after many reconnects that day (Android may use a new private MAC for each app-requested join). Not proven.
- Not checked in the car yet.
