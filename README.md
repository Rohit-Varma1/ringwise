# Ringwise

An alarm platform for complex schedules. Android phone and Wear OS apps ring together and stay in sync. Alarms can be created by voice, managed from home-screen widgets, an iOS app and a web remote, and are backed by Firebase with owner-only security rules.

## Features

- **Schedule engine** (`core`): one-time, daily and every-N-days, weekly and every-N-weeks, monthly by date or ordinal weekday, yearly, specific dates, hourly windows, on/off-day cycles, and instructions that rotate within one alarm. It also handles date bounds, excluded dates and explicit time-zone and daylight-saving behaviour.
- **Phone and watch together:** the watch mirrors the phone's ring with crown and touch snooze controls, keeps an offline backup schedule, and asks the phone before a backup ring so a ring skipped on one device stays quiet on the other.
- **Voice:** alarms are created from speech on the phone or from the watch's assistant button. A parser covers counts, repeats, date lists and spoken numbers, and asks follow-up questions (AM or PM, how many times). While an alarm rings, "snooze for 20 minutes" or "dismiss" act on it hands-free.
- **Home-screen widgets:** Up Next, Glance and Hero Hub, in many designs including GPU-drawn animated ones, with skip, undo and move-later actions on each card.
- **Follow-up checks:** after a dismiss, an alarm can ask "Have you done it?" and ring again until it is confirmed.
- **Other clients:** an iOS app (SwiftUI, AlarmKit) and a web remote with push alerts, both working from the same synced alarms.

## Technical highlights

- **Sync without lost changes:** revisioned records, tombstones and per-ring change records (skip, move, snooze) merge across phones, the watch, iOS and the web. Firestore security rules keep every record owner-only and are tested against the emulator.
- **Ring reliability:** exact alarms with reconciliation after reboots, updates and time changes, plus a reliability history and diagnostics that stay on the device.
- **Cross-platform agreement:** the iOS app's ring dates are checked against the Kotlin engine's own output across thousands of generated alarms.
- **Voice robustness:** speech results must complete before they act, negated or low-confidence phrases are refused, and the microphone hand-off around the spoken alarm name is covered by on-device probes using synthesized speech.

## Tests

| Suite | Command |
|---|---|
| Unit tests (JUnit: core, phone, watch) | `./gradlew test` |
| Web relay and browser alerts (Node) | `node --test remote-web/relay/*.test.mjs` |
| iOS schedule agreement with the Kotlin engine | `ios/Checks/run.sh` (macOS with Xcode) |
| Firestore security rules (needs the Firebase emulator) | `cd firebase-tests && npm test` |

The Firebase configuration in this copy (`mobile/google-services.json`, `ios/App/Cloud.swift`, `remote-web/public/app.js`) holds placeholder values. Connect your own Firebase project to sign in or sync.

## Development process

Built with AI coding agents (Claude Code and OpenAI Codex) working from my specifications. Each change was reviewed by a second model and verified on a physical Pixel phone and Pixel Watch. The running development log is in [DEVELOPMENT_LOG.md](DEVELOPMENT_LOG.md).

**Stack:** Kotlin, Jetpack Compose, Wear OS, Room, WorkManager, Firebase (Auth, Firestore), Swift and SwiftUI, JavaScript, Cloudflare Pages Functions.
