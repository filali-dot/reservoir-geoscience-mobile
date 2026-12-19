# Reservoir Geoscience Mobile

Android companion to the **Reservoir Geoscience** Windows software: an offline
scientific tool to read, view and check well data in the field or at the core
store. It does not replace the Windows software; both exchange files.

## Status

Version 0.1 skeleton:

- Import of the Windows **"Export all wells"** JSON (streamed well by well; a
  64 MB project with 41 wells reads in under a second on a PC) and of **LAS 2.0**
  files, including the discrete curves and code tables written by "Export LAS".
- Local database (Room): wells, curves, tops, cores.
- **Well Log Viewer**: tracks from the Windows layout (or GR, density/neutron,
  sonic and resistivity by default), pinch to zoom, drag to scroll, tops.
- Petrophysics engine ported from the Windows software (Vsh, PHIT/PHIE, Sw,
  permeability, net/pay, EF1 to EF4), not yet on screen.

## Modules

| Module | Android? | Content |
| --- | --- | --- |
| `core:model` | no | Wells, curves, tops, tracks |
| `core:io` | no | LAS 2.0, "Export all wells" JSON, Windows CSV / Excel text readers |
| `core:compute` | no | Petrophysics (same equations and defaults as Windows), decimation |
| `core:data` | yes | Room database and import repository |
| `feature:welllog` | yes | Well Log Viewer (Compose Canvas) |
| `app` | yes | Navigation, well list, imports |

The `core:*` pure Kotlin modules have unit tests that run on any PC.

## Build

Open the folder in Android Studio and run the `app` configuration, or:

```
./gradlew test assembleDebug
```

The debug APK is in `app/build/outputs/apk/debug/`. GitHub Actions builds it on
every push (artifact `reservoir-geoscience-mobile-debug-apk`).

Target phone: Infinix HOT 50 (Android 14). Minimum Android version: 8.0 (API 26).

## Exchange with the Windows software

1. In Reservoir Geoscience (Windows), click **Export all wells** and save the `.json`.
2. Copy it to the phone (USB, OneDrive, Google Drive…).
3. In the app, tap **Import all wells (JSON)** and pick the file.
