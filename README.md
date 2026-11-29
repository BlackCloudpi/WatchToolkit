# WearOS-Multikit
A battery-friendly Wear OS toolkit: sensor tools, a physics lab, a noise guard with hearing alerts, and a graphing calculator, all offline and built for the Galaxy Watch.

# Watch Toolkit

A battery-first toolkit for Wear OS, built for the Samsung Galaxy Watch 8.
Everything runs offline on the watch. The app has no INTERNET permission,
no ads and no analytics.

Inspired by Toolkit Tiles and phyphox. All code is original. This project
is not affiliated with either one.

## Features (built)

**Quick tools**
- Compass, bubble level, lux meter
- Dice, coin flip, counter
- SOS screen flash, lock screen and screenshot shortcuts

**Sound and hearing**
- Sound meter (dBA, Fast/Slow, Min/Avg/Max, Leq, 60-second graph)
- Noise Guard: low-power background monitoring with loud-sound alerts,
  a daily noise dose estimate and a hearing report
- Notification controls, watch face chip, tile, Self-Test and Diagnostics

**Physics Lab (27 experiments)**
- Raw sensors: acceleration, gyroscope, light, GPS, magnetometer, pressure
- Acoustics: amplitude, scope, spectrum, autocorrelation, tone generator
- Mechanics, timers, spectrum tools, inclination, elevator and more
- CSV export to the watch

**Graphing calculator**
- Offline engine with its own parser (no scripting engine)
- y = f(x), implicit, inequalities, parametric, polar, points and regression
- Roots, intersections, extrema, derivative and integral
- Crown zoom and crown sliders

## Roadmap
- Morse code tool, watch face complications, pressure alert
- Engineering toolkit: electrical, electronics, RF, math helpers
- Data and crypto tools: hex, CRC, hashes, AES-256-GCM, key generator
- Lab logbook, parts list, favourites tile, DTMF tools
- Day and night themes, smart home screen, UI overhaul

## Design goals
- Battery first: sensors run only while their screen is open; Noise Guard
  uses short bursts with long sleeps and releases the microphone between them
- Easy to use: tools are reachable in two taps, one main action per screen
- Accuracy: estimates are labelled approximate, and unit tests check the
  maths against known values
- Privacy: no audio is saved, and all data stays on the watch

## Requirements
- Wear OS 4 or newer (tested on a Galaxy Watch 8)
- Android Studio and JDK 17 to build

## Build
    ./gradlew check
    ./gradlew assembleDebug
    ./gradlew assembleRelease

Install with Wi-Fi debugging: `adb connect <watch-ip:port>` then
`adb install -r app-release.apk`.

## Notes and limits
- Watch microphones are not calibrated. Set the calibration offset against
  a reference meter.
- This is an awareness tool, not a medical device.
- Calculators are for learning and quick checks. Safety-critical electrical
  work must follow local standards.

## License
TODO: choose a license (for example MIT or Apache-2.0).
