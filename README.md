# TopCut

**EDIT WITHOUT LIMITS.**

TopCut is a free Android video editor project.

## Current implementation

- Kotlin Android application.
- Android WebView hosting local HTML, CSS, and JavaScript UI.
- AndroidX Media3 ExoPlayer for video playback.
- AndroidX Media3 Transformer and Composition for export.
- JSON project files stored with Android AtomicFile.
- Device-local media and effect metadata stored in SharedPreferences.

## Target architecture

TopCut is migrating toward:

- Kotlin + Jetpack Compose for native Android UI.
- A typed and versioned project/timeline model.
- AndroidX Media3 playback and export.
- A tested multi-track composition/preview pipeline.
- A renderer abstraction for transforms, masks, and effects.
- Offline-first project editing.

The native target is a migration plan, not a claim that the current build already uses Compose or a complete custom GPU renderer.

## Package

`com.topcut.editor`

## Platform

Android; minimum SDK 24, target SDK 35.

## Pricing

Free. No Premium tier. No watermark.

## Development

Run JavaScript tests:

```bash
node --test android/app/src/test-js/*.test.js
```

Run Kotlin unit tests:

```bash
./gradlew :android:app:testDebugUnitTest
```

Build a debug APK:

```bash
./gradlew :android:app:assembleDebug
```

See [Architecture Audit](docs/ARCHITECTURE_AUDIT.md), [Native Migration Decisions](docs/NATIVE_MIGRATION_DECISIONS.md), and [Regression Matrix](docs/REGRESSION_MATRIX.md) before changing core project, timeline, playback, or export behavior.
