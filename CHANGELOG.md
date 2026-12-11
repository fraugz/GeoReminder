# Changelog

## 2026-05-20 - Pass-through notifications and counter reset

### Notification counter behavior (G1)
- Pass-through notifications (`line_crossing` source — "Se ha pasado por…") no longer consume a repeat slot.
- Added `checkNotificationAllowanceWithoutConsuming()` in `ReminderRepository`: checks cooldown and limit, updates `lastNotifiedAt` to prevent spam, but does not increment `sentCount`.
- `NotificationHelper.notifyArrival()` detects `source == "line_crossing"` and routes to the new check.
- On pass-through, the area is never auto-disabled even if the limit has been reached.
- Physical entries (`point_inside_initial`, `point_inside_enter`) still consume a slot as before.

### Counter reset UI (G2)
- Added "Reiniciar disparos (N usados)" neutral button to the repeat-count chip dialog in `NoteEditorBottomSheet`, visible only when `sentCount > 0`.
- Added `rowReset` row to `bottom_sheet_note_actions.xml` (hidden by default).
- `NoteActionsSheet` now accepts `sentCount` and `onReset` parameters; shows the reset row when `sentCount > 0`.
- `MainActivity.showNoteActions()` reads `getNotificationDispatchCount()` and wires the reset callback.

### Refactor
- Extracted `refreshHistorySection(noteId)` as a reusable function in `NoteEditorBottomSheet` (was inlined in `loadNote()`).

### Files touched
- `app/src/main/java/com/example/georeminder/data/ReminderRepository.kt`
- `app/src/main/java/com/example/georeminder/NotificationHelper.kt`
- `app/src/main/java/com/example/georeminder/NoteEditorBottomSheet.kt`
- `app/src/main/java/com/example/georeminder/NoteActionsSheet.kt`
- `app/src/main/java/com/example/georeminder/MainActivity.kt`
- `app/src/main/res/layout/bottom_sheet_note_actions.xml`

---

## 2026-04-30 - Notification history and last-fired indicator (H1, H2)

### Note card — last fired indicator (H1)
- Added `tvLastFired` to `item_note.xml`: shows "🔔 N/M disparos · último hace X" when `sentCount > 0`, hidden otherwise.
- `NotesAdapter` reads `fireInfo: Map<Long, Pair<Int, Long>>` passed from `MainActivity` and binds the label.
- `relativeTime()` helper converts elapsed milliseconds to human-readable string.

### Note editor — full history section (H2)
- Added `sectionHistory` LinearLayout inside `sectionAdvanced` in `bottom_sheet_note_editor.xml`.
- `NoteEditorBottomSheet.loadNote()` populates `tvHistoryList` with a reversed list of timestamps (relative time labels) when history is non-empty.
- `ReminderRepository.recordNotificationFired()` appends timestamps to a JSON array in SharedPreferences (max 50 entries, key `notif_history_{id}`).
- `ReminderRepository.getNotificationHistory()` returns `List<Long>` oldest → newest.
- `ReminderRepository.resetNotificationDispatch()` clears history alongside `sentCount` and `lastNotifiedAt`.

### Files touched
- `app/src/main/res/layout/item_note.xml`
- `app/src/main/res/layout/bottom_sheet_note_editor.xml`
- `app/src/main/java/com/example/georeminder/NotesAdapter.kt`
- `app/src/main/java/com/example/georeminder/NoteEditorBottomSheet.kt`
- `app/src/main/java/com/example/georeminder/data/ReminderRepository.kt`
- `app/src/main/java/com/example/georeminder/MainActivity.kt`

---

## 2026-04 - Photon geocoding with multi-result picker

### Search improvements
- Replaced single-result geocoding with Photon API multi-result picker (up to 5 results).
- Fixed `lang=es` → `lang=default` (Photon only supports `default`, `de`, `en`, `fr`).
- Result labels now include: distance from current location, emoji type icon, district and state fields to disambiguate duplicates.
- Fixed silent errors: `errorStream` read on HTTP 4xx responses; errors logged to `DebugLogStore`.
- Fixed `requireContext()` crash on background thread: context captured on main thread before executor launch.

### Files touched
- `app/src/main/java/com/example/georeminder/NoteEditorBottomSheet.kt`

---

## 2026-03-25 - Monitoring, permissions, and reliability updates

### Logging and observability
- Added explicit monitor state logging on `MainActivity` start/resume with policy and permission snapshot.
- Added explicit pre-send notification log entries with source route and monitor state context.
- Improved monitor debug snapshot format with:
  - running status
  - mobility/debug state
  - update freshness
  - update source
- Added logs for monitor start/stop reasons and unmet preconditions.

### Foreground monitor policy and startup behavior
- Enabled foreground monitor policy in `MainActivity` (was disabled by constant).
- Reduced noisy repeated `STARTING` state overrides from UI path.
- Kept monitor state updates tied to real service transitions.

### Notification and geofence traceability
- Enriched notification logs for all outcomes:
  - sent
  - skipped by permission
  - skipped by cooldown
  - disabled by repeat limit
- Added route labels to distinguish system geofence triggers vs monitor triggers.

### Permission guidance UX after saving notes
- Implemented sequential post-save guidance dialogs (instead of single-step):
  - notifications
  - location permission
  - location services
  - background location
  - battery optimization
  - activity recognition (added later)
- Each guidance step can open corresponding settings and continue remaining steps after returning.

### Activity Recognition integration
- Added `ACTIVITY_RECOGNITION` permission in manifest.
- Added Activity Recognition transition registration in monitor service.
- Added transition handling to wake monitoring logic when movement is detected.

### Deep sleep and adaptive monitor behavior (V1)
- Added deep-sleep mode for prolonged still/far scenarios with polling set to 0.
- Added wake path from:
  - Activity Recognition transitions
  - external wake signal from geofence receiver
- Added hysteresis-based mobility inference to reduce state flapping.
- Added ETA-adaptive intervals for walking and vehicle transit profiles.
- Added post-notification profile recalculation to retarget tracking after each dispatch.

### Geofence receiver integration
- Added explicit monitor wake call on geofence-enter handling to force quick post-event recalculation.

### Files touched (high level)
- `app/src/main/java/com/example/georeminder/MainActivity.kt`
- `app/src/main/java/com/example/georeminder/LocationMonitorService.kt`
- `app/src/main/java/com/example/georeminder/NotificationHelper.kt`
- `app/src/main/java/com/example/georeminder/GeofenceReceiver.kt`
- `app/src/main/java/com/example/georeminder/CreateNoteActivity.kt`
- `app/src/main/res/values/strings.xml`
- `app/src/main/AndroidManifest.xml`

### Notes
- This changelog records code changes only. Runtime validation and field behavior should be confirmed with device tests and fresh logs.
