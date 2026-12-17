### Role and goal

You are a senior Wear OS engineer and UI designer. Build a complete, native Wear OS app in Kotlin called "Watch Toolkit". It is inspired by the Android app Toolkit Tiles (github.com/WSTxda/Toolkit-Tiles), which offers small tools in Quick Settings, and by the ideas of the physics app phyphox. Do not copy code, names, logos or assets from either project. Write original code. (phyphox is GPL-3.0 and its name is a trademark.)

Target device: Samsung Galaxy Watch 8, Wear OS 7 (API 37), round OLED screen. Min SDK 30.

### Quality bar (non-negotiable)

- **Easy to use and control:** every tool opens in one tap, has at most three controls, and can be closed with a swipe. No hidden gestures.
- **Best UI:** Material 3 Expressive for Wear OS, OLED-black background, one accent colour per tool, large readable text, minimum 48 dp touch targets, round-screen safe padding, support for rotary input (crown or bezel) for scrolling, haptic feedback on key actions, content descriptions for accessibility, and correct behaviour with large font sizes.
- **Optimized and battery friendly:** see the Battery section.
- **No errors:** the app must never crash. Handle every missing sensor, denied permission, process death, rotation of state, and low battery case with a clear message and a safe fallback.
- **Highest accuracy:** follow the accuracy rules for each feature below. Never show a number that is not measured; show "No sensor" instead.

### Tools that live as Tiles or quick actions

Each tool has its own TileService so I can add only the ones I want. Tiles cannot update live, so a tile shows an icon and the last value, and a tap opens the live full-screen screen. Dice, Coin and Counter work directly inside the tile.

1. **Compass:** use the rotation vector sensor (fused). Fall back to accelerometer plus magnetometer. Average angles correctly across the 359 to 0 degree wrap (circular mean) so the needle never jumps. Offer a magnetic north / true north switch, using GeomagneticField when location is allowed. When the sensor accuracy is low or unreliable, show a calibration hint (figure-8 motion). Show degrees and the cardinal direction, and update the display only when the change is 0.5 degrees or more.
2. **Bubble Level:** use the gravity sensor (fall back to a low-pass filtered accelerometer). Show pitch and roll to 0.1 degree. Add a "Calibrate on a flat surface" button that stores the zero offset.
3. **Lux Meter:** use the light sensor with light smoothing, show min, max and a hold button, and add short reference labels (for example dim room, office, daylight).
4. **Dice Roll:** a fair d6 using a secure random number generator, a short animation and a haptic tick.
5. **Coin Flip:** same pattern, heads or tails.
6. **Counter:** plus, minus and reset, saved with DataStore.
7. **SOS:** a full-screen white/black flash in the SOS Morse pattern at maximum brightness with the screen kept on. The watch has no camera flash, so use the screen. Add a large Stop button.
8. **Lock Screen and Screenshot (optional):** use an AccessibilityService (global action lock screen, takeScreenshot). If the device does not support them, hide them and explain why.

### Sound Meter (accuracy rules)

- Record with AudioRecord, 16-bit PCM, 48 kHz. Prefer the UNPROCESSED audio source so automatic gain control and noise suppression do not distort the level. Fall back to VOICE\_RECOGNITION, then MIC, if it is not supported.
- Compute RMS level in dBFS, then convert to dB using a calibration offset the user can set (a default estimate is fine, but label it "approximate").
- Apply A-weighting (dBA) with a properly designed digital filter.
- Show live dB, with Fast (125 ms) and Slow (1 s) time weighting, plus Min, Avg, Max, peak hold and Leq for the session, and a 60-second history graph.
- Colour zones: under 50 quiet (green), 50 to 70 moderate (yellow), 70 to 85 loud (orange), over 85 harmful (red) with a haptic warning.
- Use a foreground service of type microphone only while measuring. Ask for RECORD\_AUDIO at first use. Stop the microphone as soon as the screen closes.

### Physics Lab (phyphox-style experiments)

Show each experiment only if the sensor exists on the device.

- **Accelerometer:** x, y, z graph, with and without gravity. Use event timestamps (not wall-clock time) and display the real measured sample rate. Default to 50 Hz; allow up to 200 Hz so no special permission is required.
- **Gyroscope:** rotation rate graph in rad/s and deg/s.
- **Magnetometer:** field strength in microtesla with a calibration status.
- **Barometer:** pressure in hPa and relative altitude from a user-set zero reference. Label absolute altitude as an estimate.
- **Light:** lux over time, shared with the Lux Meter.
- **GPS (if the watch has it):** speed, altitude and distance. Ignore fixes with accuracy worse than 20 metres.
- **Audio scope and spectrum:** waveform plus FFT with a Hann window and 4096 samples. Improve peak frequency accuracy with parabolic interpolation. Show the loudest frequency in Hz.
- **Tone generator:** sine wave from 20 Hz to 20 kHz, phase-continuous, with a fade in and fade out to avoid clicks, and a volume safety warning. Note in the UI that the watch speaker is weak at low frequencies.
- **Stopwatch** with laps, based on SystemClock.elapsedRealtimeNanos.
- **Steps and heart rate:** use the Health Services API with the correct permissions.

For every experiment: Start, Pause and Clear buttons, a compact line graph drawn on Compose Canvas using a fixed-size ring buffer, an adjustable sample rate (slow, normal, fast), CSV save on the watch, and "Send to phone" through the Wearable Data Layer API.

### Home screen and settings

A ScalingLazyColumn with two sections: "Quick Tools" and "Physics Lab". A favourites row at the top for the three most used tools. A simple settings screen: units, calibration values, sample rate, keep screen on, and Accessibility Service status.

### Battery and performance

- Register a sensor listener only while its screen is visible. Unregister in onPause and when the screen turns off. Never hold a wake lock except while the foreground service is recording.
- Use the lowest sample rate that still meets the accuracy goal for each tool.
- Handle ambient (always-on) mode: reduce updates to once per second, use a simple black and white style, no animation.
- Keep tile freshness intervals long. Update tiles only when needed.
- No allocations in sensor or audio loops. Use ring buffers and reuse arrays. Cap graph redraws at 30 fps (10 fps in ambient).
- Use derivedStateOf, stable keys and remember to avoid extra recomposition.
- Enable R8 minification and resource shrinking in release builds, include a Baseline Profile, and add no heavy libraries.
- No internet permission, no ads, no analytics. Everything is offline.

### Reliability and testing

- Null-safe code, structured coroutines, lifecycle-aware collectors, state saved across process death.
- Unit tests for dB and A-weighting math, FFT peak detection, angle averaging, and the counter.
- Run Android Lint, fix all warnings, and enable StrictMode in debug builds.
- After each stage: build, install on the Wear OS emulator, run the tests, and report results.

### Deliverables

- A complete Android Studio project (Gradle Kotlin DSL, single module) with a correct AndroidManifest: tile services, accessibility service, the foreground service, the watch hardware feature (android.hardware.type.watch), and only the permissions that are really needed.
- A debug APK that builds with no errors.
- A README with build steps, Wi-Fi ADB install steps, how to add each tile, a table of which features need which hardware, and known limits of sensor accuracy.

### Working method

1. Write a plan first and wait for my approval.
2. Work in these stages and stop after each one for my test: Stage 1 (project, theme, home screen, Compass, Bubble Level, Lux Meter, Dice, Coin, Counter); Stage 2 (Sound Meter, SOS, Lock Screen, Screenshot); Stage 3 (Physics Lab, CSV export, send to phone); Stage 4 (polish, battery and performance tuning, tests, README).
3. Do not ask unnecessary questions. If something is unclear, choose the best option, state your assumption in one line, and continue.
4. At the end of each stage, give a short checklist: what works, what was tested, and what is still risky.

STAGE 3 ADDITIONS: PHYSICS LAB (27 experiments)

GENERAL RULES
- Build ONE shared experiment framework (sensor source, ring buffer,
  Canvas graph, recorder, CSV exporter, FFT helper). Every experiment
  reuses it. No copy-pasted code.
- Original code only. Do not copy phyphox code, names or assets.
- Timing: use SensorEvent.timestamp and audio sample counts, never
  wall-clock time. Show the real measured sample rate.
- Battery-First applies: sensors and microphone run only while the
  experiment screen is visible. Auto-stop after 10 minutes without
  interaction. Heavy maths (FFT) runs off the main thread and only
  while the spectrum view is open.
- Each experiment: one-screen "How to use" hint (shown once),
  Start / Pause / Clear, live value, compact graph, CSV save.
- If a sensor is missing, hide the experiment. Never show fake data.
- Show an accuracy note where hardware limits it (e.g. "light sensor
  rate: ~X Hz, timing accuracy ~Y ms").

RAW SENSORS (7)
Acceleration without g, Acceleration with g, Gyroscope, Light,
Location (GPS, ignore fixes worse than 20 m accuracy), Magnetometer,
Pressure (hPa).

ACOUSTICS (6)
- Audio Amplitude: level over time.
- Audio Scope: waveform.
- Audio Spectrum: FFT, Hann window, 4096 samples, parabolic peak
  interpolation, peak frequency in Hz.
- Audio Autocorrelation: frequency of a single tone (use a YIN-style
  method), show Hz, nearest musical note and cents.
- Frequency History: peak frequency versus time graph.
- Tone Generator: phase-continuous sine, 20 Hz to 20 kHz, fade in and
  out, volume safety warning, note that the watch speaker is weak at
  low frequencies.

EVERYDAY LIFE (2)
- Elevator: barometer, low-pass filter, show vertical speed (m/s),
  height change and max speed. Reset-reference button.
- Applause Meter: microphone, count claps, score by length and
  loudness.

MECHANICS (5)
- Pendulum: measure the swing period from zero crossings with
  interpolation, average over many swings, compute g = 4*pi^2*L/T^2
  from the user-entered length L.
- Spring: vertical acceleration, frequency and period of oscillation.
- Centripetal Acceleration: gyroscope omega and acceleration, plot
  a versus omega^2, fit the radius from the slope.
- Roll: velocity v = omega * r from the gyroscope and the user-entered
  radius r.
- (In)elastic Collision: use the microphone to detect bounce sounds
  and compute the coefficient of restitution from the time between
  bounces.

TIMERS (3)
- Acoustic Stopwatch: start and stop on sound-level threshold events,
  timed from audio sample counts.
- Motion Stopwatch: start and stop on acceleration threshold events.
- Optical Stopwatch: start and stop on light-level threshold events.
  Show the sensor's sampling limit.

TOOLS (4)
- Acceleration Spectrum: FFT of acceleration, peak frequency.
- Magnetic Spectrum: FFT of magnetic field, peak frequency.
- Inclination: angle from the gravity vector, 0.1 degree, with a
  calibrate-on-flat button.
- Magnetic Ruler: count magnet peaks at a known spacing (user sets the
  spacing) to give distance and speed.

EXCLUDED (do not build): all camera experiments, depth sensor,
Proximity Stopwatch, Doppler Effect, Sonar, Flashlight Stroboscope,
Spectroscopy.

EXPORT
- Save CSV on the watch (timestamp in ns, values, units, device and
  sensor info, real sample rate in the header).
- "Send to phone": create a small companion phone module that
  receives the CSV through the Wearable Data Layer and saves it to the
  phone's Downloads folder with a share button. If this is too heavy,
  tell me in the plan and add a fallback: file saved on the watch and
  copied with adb pull (give the exact command in the README).

TESTS
- Unit tests: FFT peak detection (known 440 Hz sine returns 440 +/- 0.5
  Hz), autocorrelation note detection, pendulum g from a simulated
  signal, elevator speed from simulated pressure, CSV format.
- Run lint and assembleDebug, then give me the exact on-watch test list.
- Show the plan first and wait for my approval.

STAGE 5: GRAPHING CALCULATOR (original, offline, Desmos-like)

Do not copy Desmos code, name, logo or assets. Write an original
engine. No internet. No scripting engines or eval: write a custom
parser.

1. MATH ENGINE
- Recursive-descent parser compiled to a fast expression tree.
  Correct precedence: -x^2 = -(x^2), 2^3^2 = 2^(3^2). Implicit
  multiplication (2x, 3sin(x), (x+1)(x-1)). Limit length and
  complexity, and time-box every evaluation so it can never freeze.
- Functions: sin cos tan asin acos atan sinh cosh tanh sqrt cbrt abs
  ln log exp floor ceil round sign min max nCr nPr and factorial.
  Constants: pi, e. Degrees/radians switch.
- Variables x, y, t, theta and slider parameters a to z.
- Domain errors (sqrt(-1), 1/0) become gaps in the graph, never
  crashes.

2. GRAPH TYPES
- y = f(x) and x = f(y)
- implicit equations such as x^2 + y^2 = 4 (marching squares)
- inequalities with shading such as y > x^2 (low-resolution grid)
- parametric (x(t), y(t)) and polar r = f(theta)
- points and small tables, with linear and quadratic regression
- Up to 4 expressions at once, colour-coded, each with a visibility
  toggle.
- Break lines at discontinuities (tan, 1/x) using adaptive sampling.

3. ANALYSIS (labelled "approximate")
- Roots, y-intercept, local minimum and maximum, intersections of two
  graphs (bracketing plus Brent's method, golden-section search).
- Derivative at a point and a definite integral (numeric).
- Tap a graph or drag in Trace mode to read (x, y) values.

4. WATCH UX (depth style, Battery-First)
- Home: a list of expressions plus a big graph preview. Edit screen:
  a custom math keypad for the round screen (numbers, x, operators,
  functions, a second page for sliders and templates), backspace and
  a clear cursor. Include a template library (line, parabola, sine,
  circle, ellipse, hyperbola, spiral) and optional voice input.
- Sliders: pick a parameter, then change its value with the ROTARY
  CROWN with haptic ticks. The graph updates live.
- Gestures: drag to pan, pinch to zoom, rotary crown zoom in Zoom
  mode, double-tap to fit and reset. Axes and grid labels adapt to
  the zoom level.
- Render only when the expression, slider or view changes. Keep a
  cached bitmap while panning. Sample count follows screen width. No
  continuous animation. Flat monochrome in ambient mode. Pause on
  screen off.
- Save and load graphs (JSON on the watch), and export a PNG snapshot
  (adb pull). History of recent expressions.

5. TESTS
- Parser: precedence, implicit multiplication, errors.
- Numeric: sin(pi) is about 0, derivative of x^2 at 3 is 6 within
  1e-6, root of x^2 - 2 is 1.41421356, intersection of y = x and
  y = cos(x) is 0.739085, minimum of (x-2)^2 + 1 at x = 2.
- Implicit circle points stay within tolerance. tan(x) is not drawn
  across its asymptotes. Domain errors give gaps, not crashes.
- Run lint and assembleDebug, check gfxinfo for dropped frames, give
  me the on-watch checklist. Show the plan first.
