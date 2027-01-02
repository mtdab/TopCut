# TopCut Architecture Audit

Audit date: 2027-01-02  
Audited branch: `main`  
Baseline commit: `51080a584798cf5b13e209587b389f5fc3445a74`  
Baseline workflow: [Run #60](https://github.com/mtdab/TopCut/actions/runs/53250079457) — success  
Baseline APK artifact: `TopCut-debug`, 6,271,477 bytes, artifact ID `18445134455`

This document records what is present in the repository at the baseline commit. It deliberately separates implemented foundations from user-facing capabilities that are not yet complete.

## 1. Repository inventory

| Area | Current implementation | Audit notes |
|---|---|---|
| Android application | Single `ComponentActivity` in `MainActivity.kt` | The activity owns UI hosting, media playback, project bridge, and export orchestration. |
| UI | One HTML document in Android assets, rendered in Android WebView | `index.html` is approximately 85.6 KB / 2,013 lines. CSS and most JavaScript are embedded in the same file. |
| Android bridge | `TopCutBridge` exposed with `@JavascriptInterface` | JavaScript and Android are connected through string/JSON bridge calls. |
| Playback | Media3 ExoPlayer and PlayerView | PlayerView is placed above the WebView in a FrameLayout and positioned from web UI coordinates. |
| Export | Media3 Transformer and Composition | Export creates separate media sequences for VIDEO 1, VIDEO 2, and AUDIO. |
| Project persistence | JSON files written with Android AtomicFile | Project clips are currently stored as mutable JSON objects. |
| Media library | SharedPreferences containing JSON | This is device-local storage, not a relational database. |
| Effect persistence | SharedPreferences | Effects are scoped by project and clip. |
| Timeline domain | Timeline and TimelineMath Kotlin files | The active editor primarily passes JSON clip arrays; TimelineMath is used, while the Timeline data classes are not the active editor's source of truth. |
| Layer foundations | EditorLayer JSON normalization and validation | Transform, keyframe metadata, parent references, and mask metadata exist, but renderer coverage is incomplete. |
| Tests | Node.js tests and Kotlin unit tests | No Android UI/instrumentation test suite is present in the current tree. |

## 2. Confirmed gaps and defects

### Authentication and account ownership

- No login or registration screen exists.
- No Google Sign-In implementation or OAuth configuration exists.
- The current local workspace behaves like an implicit guest workspace, but it is not a full account/guest state machine.
- Projects and media are local to the application installation. There is no account ownership boundary or cloud synchronization layer.

### Editor navigation and tools

- The editor toolbar currently exposes Import, Cut, Text, and Effects.
- `showToolNotice` directly implements Cut, Text, and Effects. Other tool names fall back to an unavailable-feature alert.
- The requested full category navigation and contextual tool panels are not implemented.
- The Settings screen exists, but account actions are not implemented as real authentication flows.

### Timeline layout and manipulation

- Four fixed track rows exist: VIDEO 1, VIDEO 2, AUDIO 1, and TEXT 1.
- Clip blocks are appended as flex children. Their visual width is constrained by CSS minimum/maximum widths instead of being calculated from `startUs`, `durationUs`, and the visible timeline scale.
- The ruler uses fixed labels. There is no shared horizontal time-to-pixel mapping for ruler, clips, and playhead.
- Drag-and-drop currently changes the clip's track. It does not provide a complete time-position drag/trim experience.
- Clips on separate rows can be represented separately, but there is no full lane/stack model that supports arbitrary layer counts and overlap semantics.

### Playhead

- A timeline range input (`#timeline-seek`) exists and invokes timeline seeking.
- The time readout is updated, and the native preview is asked to seek.
- There is no visible vertical playhead cursor synchronized over the ruler and all timeline tracks. A range input is not a substitute for that visual editing affordance.

### Preview and export parity

- Live timeline preview filters to VIDEO 1 video clips. VIDEO 2 overlays, audio clips, and text layers are not composited into the live timeline preview.
- Export builds Media3 sequences for VIDEO 1, VIDEO 2, and AUDIO, so export and live preview do not consume the same rendered composition.
- Basic brightness, contrast, and saturation are applied through Media3 effects. Other saved effect settings are not fully represented in the native effect builder.
- Transform and mask metadata is persisted and some transform controls update the current preview surface, but those properties are not yet applied as a complete per-layer export render pipeline.
- Text layers are stored as timeline metadata but are not rendered into the final video.
- Effect keyframes are segmented and sampled during export; this is not equivalent to continuous per-frame interpolation.

### Data architecture

- Projects are versioned JSON files; clip data is still largely raw `JSONObject` data.
- The Kotlin `Timeline` model is not currently the single source of truth for the active editor.
- Room is not included.
- There is no explicit schema migration framework for a future multi-track native project graph.
- Existing saved projects must remain readable throughout migration. No destructive reset or silent data deletion is acceptable.

### Build and test coverage

- Current GitHub Actions runs JavaScript tests, Kotlin unit tests, the Android debug build, and APK artifact upload.
- The HTML script test checks syntax and selected handler strings. It does not validate actual rendered UI or Android/WebView interaction.
- There are no Android instrumentation/UI tests in the repository tree.
- A green APK build proves compile/package success, not device playback, preview/export parity, UI behavior, performance, or account correctness.

### Documentation mismatch

The current README lists TypeScript and FFmpeg, but the active source tree and Gradle dependencies audited here do not contain an active TypeScript build or FFmpeg integration. The README has been corrected to describe the actual implementation.

## 3. Security and platform notes

- WebView uses WebViewAssetLoader for local assets.
- File access and content access in WebView are disabled.
- WebView network loads are blocked.
- Navigation is restricted to the app asset host.
- JavaScript is enabled because the current interface requires it; therefore, the bridge must remain narrowly scoped and only local trusted assets may reach it.
- The manifest currently declares the application and launcher activity, with no authentication or network permissions.
- Media access is mediated through Android's picker and content URIs. Future migrations must retain scoped access rather than request broad storage access without necessity.

## 4. Recommended target

The target direction is a native Android application:

- Kotlin + Jetpack Compose for application and editor UI.
- A typed, versioned project/timeline domain model as the single source of truth.
- Media3 for playback, media effects, and export.
- Media3 Composition/CompositionPlayer evaluated for multi-sequence preview and export parity; CompositionPlayer must be isolated behind an adapter while it remains experimental.
- A renderer abstraction for transforms, masks, blending, and custom effects. GPU implementation is selected after device profiling, not by assumption.
- Room for structured project metadata once migration rules and ownership boundaries are defined.
- Offline-first editing with no mandatory paid AI or cloud service.

## 5. Migration guardrails

1. Do not delete the legacy WebView editor until the equivalent native flow passes regression tests.
2. Migrate by vertical feature slices with a working APK at each gate.
3. Keep project JSON backward-readable and add explicit, tested forward migrations.
4. Keep preview and export driven by one project/composition model.
5. Do not expose account UI as functional until the actual identity state and persistence rules exist.
6. Do not mark features complete based only on the presence of a button or stored metadata.
7. Keep old milestone APKs and workflow artifacts as reproducible regression baselines.
8. Test both upgrade installation with existing project data and a clean installation.

## 6. Audit outcome

The repository is suitable for incremental native migration. A full rewrite in one change would put imported media, existing projects, and the working export path at unnecessary risk. The next code batch should establish the native Compose shell and navigation while preserving the current editor as a temporary fallback, then migrate the project and timeline model before replacing live preview.
