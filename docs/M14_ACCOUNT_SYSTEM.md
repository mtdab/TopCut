# M14 — Account and Workspace System

Status: local Guest/workspace foundation implemented; Google authentication blocked on project credentials and a verification backend.

## Implemented

- A stable original Guest workspace (`guest_local`) is created on first launch.
- Additional named Guest workspaces can be created and switched from Settings.
- The active workspace ID is persisted across app restarts.
- Project JSON is stored under `filesDir/accounts/<workspace-id>/projects`.
- Media metadata is stored in `topcut_media_<workspace-id>`.
- Effect metadata is stored in `topcut_effects_<workspace-id>`.
- Workspace IDs are restricted to a safe path segment; arbitrary path input is rejected.
- Switching workspaces recreates all scoped repositories, clears the current preview player state and thumbnail cache, closes any pending editor project, and reloads the trusted local editor page.
- Pre-M14 project files and legacy media/effect preferences are copied to the original Guest workspace. Source data is not deleted. Missing project files and preference keys can be copied on retry.
- Account and workspace records are device-local. No cloud upload, billing, AI API key, or network account dependency is introduced.

## Google Sign-In: deliberately not enabled

The Settings UI reports the real configuration state and does not create a fake Google account. A production Google flow requires, at minimum:

1. A Google Cloud / Firebase project owned by the app publisher.
2. The Android package name `com.topcut.editor` and signing certificate SHA-1/SHA-256 registered in that project.
3. A real OAuth Web Client ID and Android OAuth client configuration.
4. A token-verification/authentication backend (or a rigorously configured identity provider) that validates the ID token before a Google profile can be trusted.
5. A secure, tested account-linking and sign-out lifecycle.

Those publisher-owned credentials and backend settings are not present in the repository. A client-side ID token alone is not treated as proof of a verified account. Until this configuration exists, Google Sign-In remains explicitly unavailable; Guest workspaces remain fully local and usable.

## Migration and recovery guarantees

- Legacy data is copied, never moved or deleted during startup migration.
- Migration writes only into the original Guest workspace.
- Existing destination files and preference keys are not overwritten.
- A failed or interrupted copy may be retried at next launch.
- A new Guest workspace starts empty and has a different project directory and SharedPreferences namespace.
- Switching back to a previous workspace reopens its saved local projects and media metadata.

## Acceptance tests in CI

- Workspace IDs reject traversal, slashes, blank values, and overlong path segments.
- Generated Guest workspace IDs are safe and unique.
- The original Guest identity is stable.
- Existing timeline, project, and Android build tests remain in the workflow.

## Manual device regression still required

On the TECNO POVA 7 5G (or another Android device), verify:

1. Upgrade-install over the previous TopCut build without clearing data.
2. Confirm previous projects and imported media appear in the original Guest workspace.
3. Create a new Guest workspace; confirm it starts empty.
4. Create and save a project in each workspace with clearly different names.
5. Switch between workspaces and confirm each list contains only its own projects/media.
6. Force-stop and relaunch; confirm the previously active workspace is restored.
7. Open and export a project in each workspace to check that existing editor/export behavior remains intact.
8. Confirm Google Sign-In is clearly marked unavailable and never reports a successful connection.

CI proves compilation and automated tests, not real-device data migration, media URI access, or runtime account isolation.