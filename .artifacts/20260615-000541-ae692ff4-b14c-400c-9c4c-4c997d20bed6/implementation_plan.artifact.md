# Resolve Blank Map and Unresolved References

This plan addresses the blank map issue by implementing offline support and resolves the numerous "Unresolved reference" errors in `MainActivity.kt` by ensuring all dependencies are correctly declared and synced.

## User Review Required

- **Offline Map Data**: Making a map "offline" typically requires pre-downloaded tiles (e.g., MBTiles) or a local style that doesn't rely on external servers. I will attempt to use a basic local style and check if there are any bundled assets for maps.
- **MapLibre Style**: The current code uses `Style.getPredefinedStyle("OpenStreetMap")`. If this is blank, it's likely because it's trying to fetch tiles online and failing or the style name is incorrect for this SDK version.

## Proposed Changes

### Build Configuration

#### [libs.versions.toml](file:///C:/Users/akshr/AndroidStudioProjects/Test/gradle/libs.versions.toml)

- Verify and update versions for:
    - `com.google.android.gms:play-services-nearby`
    - `com.google.android.gms:play-services-location`
    - `com.google.code.gson:gson`
    - `org.maplibre.gl:android-sdk`
    - `androidx.compose.material:material-icons-extended`

#### [app/build.gradle.kts](file:///C:/Users/akshr/AndroidStudioProjects/Test/app/build.gradle.kts)

- Ensure `implementation(libs.play.services.nearby)` and other missing libs are correctly added.

---

### Map Implementation

#### [MainActivity.kt](file:///C:/Users/akshr/AndroidStudioProjects/Test/app/src/main/java/com/example/test/MainActivity.kt)

- Resolve imports for `Icons`, `Nearby`, `Gson`, `MapLibre`, etc.
- Modify `DisasterMap` to use an offline style if possible.
- Add error handling and logging for MapLibre initialization.

## Verification Plan

### Automated Tests
- `gradlew assembleDebug`: To ensure all unresolved references are fixed and the app compiles.

### Manual Verification
- Deploy the app to a device/emulator.
- Navigate to the "Map" tab.
- Verify that the map is no longer blank.
- Test "Offline" capability by disabling internet (if tiles are bundled or cached).
