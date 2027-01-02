# TopCut Regression and Integration Matrix

Baseline build: M10.1–M11.5 merged main  
Baseline commit: `51080a584798cf5b13e209587b389f5fc3445a74`  
Baseline Actions: [Run #60](https://github.com/mtdab/TopCut/actions/runs/53250079457)  
Baseline APK artifact: `TopCut-debug` (6,271,477 bytes)

## Baseline CI evidence

The baseline workflow completed successfully:

- JavaScript timeline tests: success.
- Kotlin unit tests: success.
- Android debug APK build: success.
- APK upload: success.

This result validates the baseline source's existing automated test/build pipeline. It does not represent a physical-device UI or media regression run.

## Required gates for every future milestone

### Gate A — Static and unit tests

- Run all Node.js tests under `android/app/src/test-js`.
- Run all Kotlin unit tests with `testDebugUnitTest`.
- Add pure domain tests for time conversion, track ordering, clip bounds, overlap, and schema migrations.
- Keep tests deterministic and independent of network services.

### Gate B — Android package compatibility

- Run `assembleDebug` for every candidate.
- Install the candidate on an emulator/device with the supported minimum SDK where practical.
- Verify app launch, navigation, lifecycle, and media permissions.
- Keep the prior milestone APK artifact available for comparison and rollback.

### Gate C — Previous milestone regression

For each milestone candidate:

1. Install the previous milestone APK on the test device.
2. Create a deterministic test project using local fixture media.
3. Verify and record project name/settings, source metadata, clip timing, track placement, and exported output.
4. Install the candidate APK as an in-place update using the same application ID; do not uninstall or clear app data.
5. Reopen the same project and verify that all existing data remains readable.
6. Repeat the previous milestone's smoke tests before testing new functionality.
7. Test a separate clean installation on another emulator/profile when available.
8. Record the device model, Android version, APK commit, and observed result.

If a migration changes project schema, test both an old project upgraded to the new schema and a new project created by the candidate. Never solve a migration bug by silently deleting user data.

### Gate D — Runtime behavior

- Verify UI controls perform the action their labels advertise.
- Verify preview reflects timeline time, layer order, transforms, masks, effects, and audio state.
- Verify export reflects the same project state as preview.
- Verify saving, closing, relaunching, and reopening preserve state.
- Verify cancellation, storage-full behavior, and lifecycle interruptions.
- Verify no severe crash, ANR, or unbounded memory growth on representative projects.

## Baseline test checklist

| ID | Scenario | Expected behavior |
|---|---|---|
| B-01 | Launch app | Home screen loads without crash. |
| B-02 | Create/open project | Project persists after closing and reopening. |
| B-03 | Import local video | Picker returns media URI, filename, MIME type, and source duration. |
| B-04 | Add video to timeline | Clip duration equals source duration; source offset starts at zero. |
| B-05 | Add overlay/audio/text | Clip is placed on its intended track and saved. |
| B-06 | Split | Split follows playhead; both resulting parts respect the 100 ms minimum. |
| B-07 | Trim | Source range remains within known source duration. |
| B-08 | Timeline seek | Preview seeks to the selected timeline position, including gaps. |
| B-09 | Transform inspector | Transform values persist and are clamped to supported bounds. |
| B-10 | Parent relationships | Invalid self, missing, duplicate, or cyclic parents are rejected. |
| B-11 | Mask controls | Selected mask state persists; preview limitation is recorded until export parity exists. |
| B-12 | Audio mute | Muted clip audio is omitted from exported audio. |
| B-13 | Export MP4 | File is saved to MediaStore/gallery and playable. |
| B-14 | Export M4A | Audio-only output is created when an audio-capable source exists. |
| B-15 | Export cancellation | Cancellation reports the correct state and cleans temporary output. |
| B-16 | Project duplication | New project and clip IDs are independent; parent references are remapped. |
| B-17 | Clear temporary cache | Projects and imported source-media references remain intact. |

## M14 account/workspace regression checks

| ID | Scenario | Expected behavior |
|---|---|---|
| A-01 | First launch / legacy upgrade | Old projects, media metadata, and effect preferences are copied to the original Guest workspace without deleting source data. |
| A-02 | Create another Guest workspace | The new workspace starts with an empty project list and media library. |
| A-03 | Switch workspaces | Project, media, and effect repositories all point to the selected workspace. |
| A-04 | Switch back | Previous workspace projects and metadata reappear unchanged. |
| A-05 | Restart app | The selected workspace remains active. |
| A-06 | Invalid workspace ID | Traversal or malformed IDs are rejected before a path or preference namespace is created. |
| A-07 | Google Sign-In unavailable | UI must state that auth is unconfigured; it must not fabricate a linked profile or claim success. |
| A-08 | Interrupted legacy migration | Retry copies missing data without deleting or overwriting source files. |

Google Sign-In remains blocked until publisher-owned OAuth configuration and token verification are supplied. See [M14 Account System](M14_ACCOUNT_SYSTEM.md).

## Known baseline limitations (not acceptance failures for the baseline build)

- Google Sign-In is not implemented.
- The editor does not expose the complete planned tool-category navigation.
- Timeline clip geometry is not duration-scaled and lacks a visible vertical playhead.
- Live preview is VIDEO 1 only; multi-track export composition exists separately.
- Text, full transform, and mask export rendering are incomplete.
- Full project/account isolation and cloud sync are not implemented.

These are tracked as roadmap work, not described as passing baseline features.

## Device test reporting template

For manual testing, record:

- Device and Android version.
- Baseline APK commit and candidate APK commit.
- Project fixture used.
- Test IDs executed.
- Pass/fail and exact observed behavior.
- Relevant logcat stack trace or screen recording, where available.

Do not mark a milestone fully verified until CI, regression, and required runtime checks have evidence.
