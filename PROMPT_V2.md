Part 1: Order of work (for you)
1.  Finish and test the stage that is running now (Stage 3) on your watch.
2.  Send ONE stage at a time with this message: 'Read PROMPT.md and PROMPT_V2.md. Do only Stage X. Show the plan first and wait for my approval.'
3.  Before each stage, commit to Git and make a branch. Merge only after the unit tests pass AND the on-watch checklist passes.
4.  Fix problems before the next stage. New features on top of broken ones make errors hard to find.
Stage
What it adds
4A
Noise Guard fix, notification controls, Self-Test, crash guard
4B
Morse tool, watch face complications, pressure alert, hearing extras
4C
Metronome, tuner, sun times, torch, metal finder, vibration meter, interval timer, reaction test
5
Graphing calculator usability redesign
6
Scientific calculator, electrical toolkit, shortcuts, QR, loggers and utilities
7
UI/UX overhaul, Day/Night themes, smart home screen, settings
8
Release hardening and final test
Part 2: Quality Contract (applies to every stage)
A. Do not break anything that works
• Before any change, run the unit tests and note the result. After the change, run them again. The same tests must still pass, plus the new ones.
• Keep logic and UI separate. A UI task touches only the ui/ package and the shared design components. Do not edit logic files (core/) in a UI task unless fixing a bug, and list every file you changed in the report.
• Register every tool in one ToolRegistry. A broken tool can then be disabled with one line.
• Global crash guard: catch uncaught exceptions, save a crash log on the watch, restart at the home screen with a friendly message, and show the last crash in Diagnostics.
• Never change a saved data format without a migration.
B. Easy to use
• Any tool is at most 2 taps from the home screen (favourites, recents, search).
• Each tool shows a short first-run hint once (skippable, replayable from a help button).
• Every screen has one main action, swipe to go back, touch targets of 48 dp or more, readable text at large font sizes, and haptics for key actions.
• Error messages say what to do next. Never show raw exception text.
C. Accuracy and honesty
• Show a number only if it was measured or calculated. Otherwise show 'No sensor' or a gap.
• Label estimates 'Approximate' and explain calibration where the hardware limits accuracy.
D. Battery-First (same rules as PROMPT.md)
• Sensors and microphone run only while their screen is visible, except Noise Guard and the loggers, which use the lowest duty cycle.
• No continuous animation. Ambient mode is flat and monochrome.
• Measure battery and report honestly.
E. Performance targets (report real numbers)
• Release build cold start under 2 seconds (measure twice, use the second run).
• Under 5 percent janky frames over at least 300 frames.
• Report APK size and remove unused code and libraries.
F. End of every stage
Run testDebugUnitTest, lintDebug and assembleDebug. Then give a report: files changed, tests passed, known risks, and the exact on-watch checklist.
Part 3: Stage 4A
3.1 Noise Guard background experience (priority fix)
Problem: I must open the app and find the Sound Meter option before background monitoring starts. I want it to run in the background by itself, measure noise and alert me.
• Make Noise Guard the main feature. The top item on the home screen is a big On/Off switch with the status (On, Paused with reason, Off) and today's dose percent. First launch: short onboarding, ask for microphone and notification permission, then offer to turn it on.
• One-tap start without navigating the app: Noise Guard Tile, watch face complication and a Resume button in the notification. Each starts a transparent trampoline activity with no UI that starts the foreground service and finishes at once (this satisfies Android's rule for starting the microphone). If the OS still blocks it, open the Noise Guard screen with the switch highlighted.
• Keep it alive: foreground service with a persistent notification, survive screen off, restart correctly after being killed, and a guide screen with a button to the app's battery settings (set Unrestricted).
• Alerts must reach me with the screen off: a high-importance channel with a strong vibration pattern. Respect Bedtime mode.
• Keep Adaptive Eco sampling and all Battery-First rules from PROMPT.md.
3.2 Notification panel controls (Noise Guard)
Wear OS does not let third-party apps add toggles to the system Quick Settings panel, as far as I know. Build the closest equivalents:
• An ongoing notification in the notification stream (swipe up from the watch face) with action buttons: Start or Stop, Snooze 1 hour, Threshold minus 5 dBA, Threshold plus 5 dBA, Mode (Eco or Continuous) and Open Report. Its text shows the last level and today's dose percent, updated only after each burst (no extra wake-ups; set only-alert-once).
• An Ongoing Activity chip on the watch face (androidx.wear ongoing activity) that opens Noise Guard when tapped.
• The Noise Guard Tile and complication from 3.1.
• Every action that starts the microphone goes through the trampoline activity.
3.3 Self-Test and background watchdog (the background testing feature)
• A 'Self-Test' screen with one Run button. Checks: sensors present and their sampling rates, microphone burst sanity test, notification channel (fires a test alert), foreground service start and stop, permission status, battery restriction status, storage write and read, tile registration, and the last crash log. Results are Pass, Warn or Fail with a fix button for each.
• A 'Test alert' button in Hearing Health settings that fires the real alert path.
• Background watchdog: every 6 to 12 hours, a quick passive check (no microphone) that compares how many bursts Noise Guard did with how many it should have done. If it stopped silently, post 'Noise Guard stopped. Tap to resume'. Show 'Monitored X percent of the last 24 hours' in the Diagnostics screen.
• Diagnostics screen: state, last burst time and level, permissions, battery restriction, pause reason and the last crash.
• Add one command, ./gradlew check, that runs all unit tests and lint, and document it in the README.
Part 4: Stage 4B
4.1 Morse tool (tile and screen with tabs Send, Decode, Learn)
• Send: type text or use voice input, or pick a preset phrase. Show the Morse. Play it as vibration, screen flash and/or beep (any combination). Speed 5 to 30 WPM with standard PARIS timing (unit in ms is 1200 divided by WPM: dot 1, dash 3, symbol gap 1, letter gap 3, word gap 7), optional Farnsworth spacing, tone 400 to 1000 Hz. Stop button. The screen stays on only during playback.
• Decode (Morse to text): tap input (short tap is a dot, long tap is a dash, adaptive timing); microphone beep detection with the Goertzel algorithm, adaptive speed and a noise gate; light sensor input with a warning that the low sensor rate limits it to about 5 WPM. Show live text and mark unclear characters with '?'.
• Translation both ways: A to Z, 0 to 9, common punctuation, prosigns SOS, AR, SK, BT. Latin alphabet only.
• Learn: listen-and-type practice and flashcards with a score history.
• Connect to the SOS tool. Microphone and light are used only while the Decode screen is open.
• Tests: 'SOS' and 'HELLO WORLD' timing at 20 WPM, and a decoder test with simulated tones with plus or minus 20 percent timing jitter.
4.2 Watch face complications
Noise dose percent, Noise Guard toggle, pressure with trend, compass heading, next sunrise or sunset. They read stored values only and update on long intervals.
4.3 Pressure trend alert
One barometer sample every 15 to 30 minutes (register, read, unregister). Notify on a fast fall (default 3 hPa in 3 hours), labelled 'approximate'.
4.4 Hearing Health extras
• Weekly summary notification: average dose and loudest day.
• Optional sleep noise log: 3 seconds every 5 minutes at 16 kHz while the watch is worn, inside a user-set bedtime window, with a morning summary. No audio is saved.
Part 5: Stage 4C (tools)
• Haptic metronome: 30 to 240 BPM, accents, drift-free timing.
• Tuner: reuse the autocorrelation code, show note and cents, adjustable A4 (415 to 466 Hz), instrument presets.
• Sun times: offline NOAA algorithm, location entered once or from one GPS fix, tile and complication.
• Screen torch: white, red and warm modes, brightness slider, auto-off after 5 minutes.
• Magnetic metal finder: magnetometer baseline, haptic and beep rate rises near metal, calibrate button, accuracy note.
• Vibration meter: accelerometer RMS and peak frequency, labelled 'indicative only'.
• Interval timer: work, rest and rounds with haptics and an ongoing activity on the watch face. Choose the lowest-battery method and explain it in the plan.
• Reaction time test: 5 rounds, best and average, local history.
Part 6: Stage 5 (graphing calculator usability redesign)
Goal: a first-time user can plot and explore a graph within 10 seconds, with one hand and no manual. Keep the approved math engine unchanged. This stage changes the UI and adds automatic points of interest.
1.  Graph-first screen: the graph fills the screen, with a small row of expression chips on top and no permanent toolbars. Remove the Pan, Zoom, Trace and Sliders mode toggle.
2.  Fixed gestures that are always on: drag to pan, rotary crown to zoom, double-tap to fit the view, tap on a curve to trace (snap to the nearest curve and show coordinates), long-press empty space to place a point. Small plus and minus buttons appear for 3 seconds after a touch, for people without a crown.
3.  Sliders like Desmos: when an expression uses a free letter parameter, a slider chip appears automatically with a sensible range. Tap the chip and the crown changes the value. Tap again to go back to zoom.
4.  Add expression: the plus button opens Quick Add with three big choices: Templates, Recent and Type. Only Type opens the keypad.
5.  Smarter keypad: auto-close brackets, always show a row of the 8 most-used keys, context keys (after x show the power key first), long-press for alternates (sin gives asin), a live graph preview behind the keypad (debounced about 300 ms), friendly error hints such as 'Missing )', and undo and redo.
6.  Automatic points of interest: roots, intersections, extrema and the y-intercept appear as small dots. Tap a dot to see its coordinates. Compute them after the view settles, off the main thread, and cache them. Label them 'Approximate'.
7.  Expression list: swipe up from the bottom. Each item has a colour dot, a visibility toggle, edit and delete (swipe to delete with undo). Maximum 4.
8.  Help: 3 first-run coach marks (drag, crown, tap) and a question-mark button that shows a gesture cheat sheet.
9.  Presets: tangent line at a point and derivative graph, plus common graphs.
10.  Resume the last graph on open. Reserve x, y, t, e, pi, theta and r (in polar mode) so sliders use only free letters. Clamp the zoom range. Render at most about 30 times per second while the crown or a slider moves, and reuse one bitmap.
11.  Tests: UI state logic tests, and all engine tests must still pass. Check frame times with gfxinfo over at least 300 frames.
Part 7: Stage 6 (utilities)
• Scientific calculator: reuse the math engine, with history, memory, answer recall and a degrees or radians switch.
• Electrical toolkit (offline): Ohm's law and power (enter any two values, get the rest); resistor colour code for 4, 5 and 6 bands in both directions; SMD resistor and capacitor code decoder (3 digit, 4 digit, EIA-96); LED series resistor; voltage divider; RC and RL time constants; series and parallel R, C and L; three-phase power and power factor; cable voltage drop (copper or aluminium, length, area); common unit converter; binary, hex and decimal converter; logic gate truth tables. Each shows the formula, units and sensible defaults, and has tests with known values.
• System shortcut tiles: Wi-Fi, Bluetooth, display, sound, battery, date and time, developer options and Settings. Hide any that the watch cannot open.
• QR code generator: text, Wi-Fi and contact codes at maximum brightness. Use a small well-known library only if it adds under 1 MB to the APK, otherwise write the encoder.
• Environment logger: log pressure, light and optional noise level every 1, 5 or 15 minutes to CSV, using the lowest-battery method.
• Waypoint and return tool: save named GPS points (up to 20) and show the bearing arrow and distance back. GPS runs only while the screen is open.
• Noise generator: white, pink and brown noise with a sleep timer and a volume safety limit.
• Password generator: SecureRandom, length and character sets, shown on screen only, never stored.
• Decision tools: random number, dice sets (d4 to d20), spinner wheel.
• Text notes: type or use system voice input, saved on the watch, with a list and delete.
• Experiment history: compare two recordings on one graph.
Part 8: Stage 7 (UI/UX overhaul without breaking code)
• One design system: ui/theme and ui/components, with the depth style, one light source, elevation levels, spring motion and haptics. Replace the old screen styling with these components. Do not change logic.
• Safety method: before restyling, run all unit tests and take a reference screenshot of every screen (adb exec-out screencap). After restyling, run the tests again, compare the screenshots, and list every file changed.
• Day, Night and Auto themes. Night is OLED black. Day is a bright high-contrast theme for sunlight (tell the user it uses more battery). Auto follows sunrise and sunset from the offline sun-times engine (or the system clock if no location), checked only at the switch times with an alarm, never by polling the light sensor. A quick Day or Night toggle on the home screen. Ambient mode is always black. Tiles stay dark by default.
• Smart home screen: categories (Sensors, Sound, Math, Electrical, Morse, Utilities), search, favourites, recents, pin, reorder and hide tools.
• Settings: theme, left or right wrist mode (flips layout and crown direction), units, haptic strength, reduce motion, keep screen on defaults, settings backup and restore to a JSON file (adb pull), and all strings in resources so more languages can be added later.
• Onboarding of at most 4 screens with a Skip button.
• Check contrast in both themes, support large font sizes, and measure gfxinfo.
Part 9: Stage 8 (release hardening)
• Release build with R8 minify, resource shrinking and a baseline profile. Sign it with a local keystore, and explain how to back the keystore up safely.
• Report the APK size with a breakdown, cold start time (second run) and janky frame percentage.
• Permission audit: only permissions that are really used, and no INTERNET permission.
• Zero lint warnings. All unit tests pass. Run ./gradlew check.
• Give me a 24-hour battery soak test checklist and a 7-day trial checklist. Update the README (build, install, adb pull, battery table, known limits).
• Tag the release as version 1.0.
EXCLUDED for good: earthquake detector, hearing test, camera and depth experiments, Doppler, Sonar, Proximity Stopwatch, Flashlight Stroboscope, Spectroscopy.
