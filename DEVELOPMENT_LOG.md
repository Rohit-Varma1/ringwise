# Development log

Written during development in the private repository this copy comes from. Links to its CI runs and releases point there and are not public.

## Ringwise

Ringwise is the working name for a reliable Android and Wear OS alarm clock for
complex schedules, heavy sleepers, and people who use more than one Android
device.

This repository currently contains the foundation build:

- `core`: shared recurrence model and next-occurrence calculator.
- `mobile`: Android phone shell for alarm creation and management.
- `wear`: Wear OS ringing controls with crown/touch navigation and phone command sync.

### Build

Use Android Studio's bundled JDK 17 or newer, then run:

```shell
./gradlew test assembleDebug
```

The current build targets Android API 36. The phone app supports API 26+, and
the watch app supports Wear OS API 30+.

On the watch snooze screen, swipe up/down over the durations or turn the crown to
change the selection. You can also tap the smaller duration above/below it. Tap
the large selected duration or the `Snooze` button once to confirm.

### Voice while ringing

Phone `0.1.71-dev` and Watch `0.1.41-dev` provide an opt-in listener for the active
ringing screen. On the phone, enable **Settings → Voice controls → Voice while
ringing**. On the watch, open Ringwise and scroll to **Voice while ringing**.
Each device has its own switch and requests microphone permission when enabled.

- Say **snooze** for 10 minutes, or **snooze for 45 minutes** for a custom duration.
  Whole-minute durations from 1–180 work without adding a preset.
- Say **dismiss**, **dismiss the alarm**, **stop**, or **stop the alarm** to end the
  current occurrence. This does not delete the alarm or dismiss queued siblings.
- Existing snooze limits, wake confirmation, and phone/watch synchronization apply.

Listening starts when the ringing activity resumes, including over the lock
screen, and stops on pause, completion, or a touch/voice action. It requires the
ringing screen to remain active; a notification alone does not start listening.
Phone recognition uses the configured system speech service, matching the
existing Speak Ringwise shortcut and voice creation screen. Watch recognition
prefers an on-device service when available. Internet and offline availability
depend on the device's speech service.

When the recognizer first becomes ready, the alarm pauses for four seconds as a
"talk now" cue: the phone lowers its own alarm player to 20% and the Watch pauses
vibration, which then resumes by itself. Speech extends a pause while it continues
and never shortens one. An attempt that heard speech but no command gives the next
listening session the same four-second pause. All quiet shares a rolling budget of
12 seconds per minute, so ambient speech cannot keep an alarm muted. The Watch keeps
listening through a screen pause shorter than half a second but refuses commands
until it resumes, and phone state refreshes no longer cut a listening pause short.
Recognition must complete successfully before a command acts. Tentative partial results, negated
phrases, and low-confidence commands do not act. Silence re-arms listening and
service errors back off without stopping the alarm.

On the phone, **Settings → Sound & volume** has independent **Alarm sound** and
**Phone vibration** switches. Sound off skips audio playback without changing
spoken snooze/dismiss controls or the saved tone and volume. Sound defaults to on
for existing settings and older backups. Phone `0.1.76-dev` makes **Phone volume**
and **Custom volume** explicit, previews the selected tone while dragging the
custom slider, and explains **Gradually increase volume** on the same page.
Preview uses the final selected volume and stops on release or leaving Settings;
the previous system volume is restored unless changed with the volume keys.

Rohit physically accepted plain Snooze and a 45-minute Snooze on Pixel Watch 3,
and repeated voice Dismiss on Pixel 11 Pro. Phone diagnostics confirmed both
accepted Dismiss actions came from voice. Other devices and offline recognition
have not been physically validated. The final shared code also includes local
diagnostic logging added after the Watch test; a rebuilt APK is not a claim of
new physical testing.

### Automatic GitHub APKs

Every authorized push to `main` runs the Android APK workflow.
It runs core, phone, and Watch unit tests and lint, builds both development APKs,
and checks their package IDs, version bands, signing certificates, and protected
alarm handlers. It then publishes both APKs, individual checksums, and build
metadata in a GitHub prerelease.
Choose **PHONE** for an Android phone and **WATCH** for Wear OS. These private
repository downloads require sign-in. The workflow also supports **Actions →
Android APK → Run workflow** on `main`.

Both APKs use the existing debug signing identity. CI restores it from the encrypted
`ANDROID_DEBUG_KEYSTORE_BASE64` repository secret into a temporary file, selected
explicitly with `ANDROID_DEBUG_KEYSTORE_PATH`, and removes it after the build.
Local signing remains unchanged. Version names and codes come from each module's
Gradle configuration; CI never substitutes a run number. Compatible updates
preserve app data, subject to Android's normal version-code restrictions.

The release tag contains both versions and the source commit. Completed releases
are preserved on reruns. The build job has read-only repository permissions; only
the publisher can write release assets. Automated checks do not establish physical
acceptance. RohitDownloads publication remains a separate manual step through its
canonical repository; this workflow does not deploy to Cloudflare or write the
in-app update manifest.

### In-app updates and publishing

The phone app checks `https://updates.example.com/ringwise-latest.json` at most
once a day from the main alarm list, and on demand from **Settings → About → Check for
updates**. A newer phone build shows a banner on the home screen (never over a ringing
alarm) that opens the APK download. **Update notifications** (on by default) also check
every 12 hours in the background and post one silent, high-importance notification per
new version, so you hear about it without opening Ringwise. Each accepted phone release must update that
manifest in the canonical RohitDownloads checkout with
`scripts/write_update_manifest.sh`.

### Current milestone

Milestone 0 proves the schedule semantics before connecting them to
`AlarmManager`. It supports:

- one-time alarms;
- daily and every-N-days recurrence;
- weekly and every-N-weeks recurrence;
- monthly recurrence on one or several calendar dates, plus ordinal weekdays;
- yearly recurrence;
- specific-date alarms;
- hourly windows;
- repeating on/off-day cycles;
- rotating instructions within one alarm, such as upstairs then downstairs;
- date bounds and excluded dates;
- explicit time-zone behavior, including daylight-saving transitions.

Phone `0.1.77-dev` adds player attenuation below the first native alarm-volume step,
so low custom settings sound softer in previews and actual alarms. It also restores
the original system volume when Android clamps a requested level to its minimum.

Phone `0.1.78-dev` adds a three-pulse vibration preview and 25–200 ms pulse options.
New manual alarms default to One-time. Phone and Watch now call wake confirmation
**Follow-up check**, with task-oriented notification wording; saved behavior is unchanged.

#### Phone alarm-name announcements and Tasker

Settings → Announce alarm name provides a phone-only, off-by-default announcement
switch, a preview, and a volume slider. Speech uses an installed offline voice for
the phone language. Its slider temporarily sets the phone's media stream to the selected level,
then restores the previous level unless you adjusted it during playback. It does
not change the alarm-tone volume. It can speak even when the alarm sound switch is off.
Each ringing occurrence/revision is attempted once. Failed or slow speech is skipped
after ten seconds while the alarm continues. Phone voice recognition pauses during
speech and resumes after completion. Snooze/dismiss and turning announcements off
cancel speech. The Watch does not announce names; its microphone is not coordinated
with phone announcements in this first phone-only implementation.

Enable **Allow Tasker control** before using Tasker → Send Intent:

- Action: `com.rohitvarma.ringwise.SET_ANNOUNCEMENT`
- Package: `com.rohitvarma.ringwise`
- Class: `com.rohitvarma.ringwise.mobile.announcement.AnnouncementControlReceiver`
- Target: `Broadcast Receiver`
- Extra: `state:off` (office-profile entry) or `state:on` (exit)

Commands are explicit and idempotent; there is no toggle or arbitrary-text speech
endpoint. Off also cancels active speech; on takes effect at the next ringing start.
When automation is allowed, other apps can send the same preference command.
Announcement preferences are device-local and are not included in Ringwise's manual
alarm export or cloud sync.

#### Watch upcoming alarms complication view

Watch `0.1.47-dev` displays the next 3–4 upcoming alarms in a scrollable card view
when tapping the watch face complication, matching the phone's multi-alarm management
experience. Each card provides direct quick actions (`+15 min`, `Skip once`,
`Restore normal` if adjusted, and `Delete permanently`) with rotary crown navigation
and localized action confirmations.

#### Watch hardware assistant button voice listener

Watch `0.1.48-dev` adds full digital assistant integration (`RingwiseVoiceInteractionService`
and companion `RingwiseRecognitionService`). Long-pressing the watch physical assistant button
or rotating crown immediately launches Ringwise voice alarm listening mode hands-free, routing
spoken alarms through Google's on-device speech recognizer.
