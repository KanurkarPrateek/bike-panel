# Bike Panel

Turn an old Android phone into a dashboard for your motorcycle: speed, Google Maps turn-by-turn, lean angle, music and trip data on a phone mounted to the handlebar.

- **Studio:** design your own display: https://kanurkarprateek.github.io/bike-panel/studio.html
- **Layouts:** the four ready-made designs: https://kanurkarprateek.github.io/bike-panel/mockup.html

## Status

- Design: the studio and the four layouts (Navigate, Cruise, Twisties, Night) are done.
- Android app (`app/`): Kotlin, Android 8+. An early version builds. It still uses the first design and needs updating to match the studio.
- Phase 2: engine data (RPM, gear, coolant) through an OBD adapter on the bike's diagnostic port.

## Build the app

```
./build.sh          # makes BikePanel.apk
./build.sh install  # also installs it on a phone connected over USB
```

Needs JDK 17 (`brew install openjdk@17`) and the Android SDK. The script downloads Gradle 8.7 on first run.
