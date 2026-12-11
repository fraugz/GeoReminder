# GeoReminder

> Location-based notes for Android: write a note, attach it to a place, and get reminded when you arrive.

[![Android](https://img.shields.io/badge/Android-8.0%2B-green)](#build-from-source)
[![License](https://img.shields.io/github/license/fraugz/GeoReminder)](LICENSE)
[![Language](https://img.shields.io/badge/language-Kotlin-purple)](#build-from-source)

| Language | Document |
|----------|----------|
| English  | [README.md](README.md) |
| Español  | [README.es.md](README.es.md) |

---

## Features

- 📝 Notes linked to one or more geographic areas
- 📍 Geofencing-based notifications when entering an area, also after a device reboot
- 🔍 Place search (Photon geocoding) with multi-result picker and map tiles
- 🔁 Configurable repeat count and cooldown, with a counter reset
- 🚶 Pass-through notifications that don't consume a repeat slot
- 🕑 Notification history and last-fired indicator per note
- 📱 Minimum Android 8.0 (API 26), target API 35

> Background location and notification permissions are required for reminders to fire. All data is stored locally on the device.

See [CHANGELOG.md](CHANGELOG.md) for details.

## Build from source

1. Clone the repository and open it in Android Studio (JDK 17), or use the command line:

```bash
./gradlew :app:assembleDebug
```

On Windows use `.\gradlew.bat`. Output: `app/build/outputs/apk/debug/app-debug.apk`.

## Contributing

- Open an issue with context and reproduction steps
- Small, focused commits; one branch per feature or fix

## License

Distributed under the MIT License. See [LICENSE](LICENSE) for details.
