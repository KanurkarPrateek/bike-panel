# Bike Panel

Turn an old Android phone into a dashboard for your motorcycle: speed, Google Maps turn-by-turn, lean angle, music and trip data on a phone mounted to the handlebar.

Riders design their display in the **studio**, pick their bike, and get their own APK (about 60 KB) with only the features they chose.

- Studio: https://kanurkarprateek.github.io/bike-panel/studio.html
- The four ready-made layouts: https://kanurkarprateek.github.io/bike-panel/mockup.html

## How it fits together

```
studio.html ──(settings JSON)──> worker/ (Cloudflare) ──> GitHub Actions: build-apk.yml
     │                                                         │  tools/generate.py  (check settings, write app files)
     │                                                         │  gradle assembleRelease (signed)
     └──── polls /status/<id> <──────────────────────────────── └─> release "build-<id>" with the APK (deleted after 7 days)
```

- `display/`: the display engine. The studio preview and the phone app run the same code, so what you design is what you get.
- `app/`: the Android shell (Kotlin, Android 8+, no libraries). It feeds GPS, sensors, music, Google Maps' turn-by-turn notification and battery into the display.
- `tools/generate.py`: validates a rider's settings and writes the app name, icon, config and a manifest with only the needed permissions.
- `worker/`: the build server: starts builds, rate-limits, reports status.

## Build locally

```
./build.sh                         # default design
./build.sh my-settings.json        # settings downloaded from the studio
./build.sh my-settings.json install
```

Needs JDK 17 (`brew install openjdk@17`) and the Android SDK.

## Coming next

- Engine data (RPM, gear, coolant) through an OBD adapter on the bike's diagnostic port.
- Crash detection: if the bike falls and stops, send the location to a family member.
