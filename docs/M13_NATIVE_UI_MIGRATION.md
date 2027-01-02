# M13 — Native Android UI migration

## Delivered scope
- M13.0: Compose is enabled with the Kotlin 2.0.21 compiler plugin while retaining AGP 8.7.3 and SDK 35.
- M13.1: Native Home with TopCut branding, New Project, Import Media, recent projects, and media-library summary.
- M13.2: Native bottom navigation for Home, Projects, Media, and Settings.
- M13.3: Native Settings with local-workspace status, honest OAuth-not-configured state, and working temporary-cache clearing.
- M13.4: Native project manager with search, sorting, open, rename, duplicate, and confirmed delete.
- M13.5: Native Media Library backed by Android document picker and persisted URI permissions.
- M13.6: Existing atomic project JSON repository and schema remain the source of truth.
- M13.7: Compose owns navigation and hosts the existing WebView/Media3 editor as a migration bridge. Projects wait for the editor page to be ready before opening; editor close events return to native Home.

## Compatibility
Timeline, project JSON, media metadata, effects, preview, and export code are preserved. Google login is not faked. The old editor remains available while native editor components are migrated in later milestones.

## Verification
CI must pass JS tests, Kotlin unit tests, and debug APK assembly before merge. Device testing remains necessary for picker handoff, WebView hosting, preview overlay coordinates, back navigation, and export.
