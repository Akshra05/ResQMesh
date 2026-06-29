# Task Management

- [x] Researching blank map and unresolved references
    - [x] Inspect `MainActivity.kt` and `build.gradle.kts`
    - [x] Run Gradle Sync (completed successfully, but references might still be unresolved in IDE or actual compilation)
    - [x] Investigate MapLibre offline capabilities
- [x] Fix unresolved references in `MainActivity.kt`
    - [x] Update imports and types in `MainActivity.kt`
    - [x] Ensure all required libraries are in `build.gradle.kts`
- [x] Implement Offline Map support
    - [x] Add logic to load local style/tiles in `DisasterMap`
    - [x] Implement fallback background style
- [x] Verify fix
    - [x] Run build (`gradlew :app:assembleDebug`)
    - [x] Create walkthrough
