# Resolved Map and References Issues

I have fixed the "Unresolved reference" errors in `MainActivity.kt` and addressed the blank map issue by implementing a baseline for offline map support.

## Changes

### Reference Fixes
- Corrected imports for `Icons`, `Nearby`, `Gson`, `MapLibre`, and `FusedLocationProviderClient`.
- Fixed the `LocalLifecycleOwner` import which was causing type inference issues in Compose.
- Cleaned up unused imports and redundant qualifiers.

### Offline Map Support
- Modified `DisasterMap` to check for local `map.mbtiles` and `style.json` in the assets folder.
- If assets are present, the app automatically copies the MBTiles to internal storage and injects the path into the style JSON.
- Added a fallback "Gray Background" style for when no offline data is found, preventing the map from appearing completely blank (which often happens when online styles fail to load without internet).

## Verification Summary
- **Compilation**: Successfully ran `gradlew :app:assembleDebug`. The app now compiles without errors.
- **Static Analysis**: Verified with `analyze_file` that primary reference issues are resolved.
- **Offline Logic**: The code now gracefully handles the absence of map assets and provides a path for users to add their own offline tiles.

### How to use Offline Maps
1. Place your `map.mbtiles` and `style.json` in `app/src/main/assets/`.
2. Ensure your `style.json` uses `{mbtiles_path}` as a placeholder for the tile source URL.
3. The app will handle the rest on next launch.
