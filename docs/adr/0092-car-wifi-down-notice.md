# 0092. Car Wi-Fi did not come up: say it plainly

Status: accepted (2026-12-15)

## Context

Trip log 2026-12-15 22:55 (hog.68, ID.6): the phone joined the car over Bluetooth at once, but the car's Wi-Fi
network was never found. Every request ended `car-net-miss kind=not-found` for 10 minutes. The owner pressed
"Wait for the car over Wi-Fi" four times, and the wait timed out at 600 s with 0/6 connections. The phone's Wi-Fi was on.

The app stayed silent. The only existing hint (`wl_hint_*`) comes after `CAR_NET_RETRY_MAX` retries, and it
tells the user to connect to the car's Wi-Fi by hand. That is the wrong fix when the car never turned its Wi-Fi on.

## Decision

The car is near (auto mode or Bluetooth seen in this wait), and the car network was not found for a whole request
(90 s; not an instant background refusal, not a request error). In that case:

- the status line reads "the car is near, but its screen has not turned on Wi-Fi";
- one notification per wait says so and gives the fix: turn the car off, lock it for a minute, then start it again,
  or open CarLife on the car screen. Tapping it opens the app;
- the old "connect Wi-Fi yourself" hint is not shown in that wait;
- when the car network appears, the flag clears and the notification is removed.

Rule: `CarNetPolicy.carWifiDown(instant, reason, carNear)`. Log event: `TRIGGER car-wifi-down`.

## Consequences

- Retries continue as before. Only the message changes.
- Why the head unit did not start its hotspot is still unknown (likely on the car side).
- Not checked in the car yet.
