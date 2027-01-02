# TopCut Native Migration Decisions

Status: Proposed architecture baseline  
Date: 2027-01-02  
Applies from: M12 onward

## Decision 1 — Native UI

Use Kotlin and Jetpack Compose for new application and editor UI.

- Compose becomes the target for Home, project library, settings, editor shell, tool navigation, timeline, and contextual panels.
- The existing WebView remains available during migration as a fallback and comparison baseline.
- New Compose screens should be introduced behind explicit navigation/state boundaries rather than mixed into the HTML document.
- Avoid a one-shot rewrite of MainActivity. Split application state, project operations, playback, and export into focused components as the native shell grows.

The official Compose setup guide currently recommends the Compose BOM `2026.09.00`. Pin and validate dependency versions in the migration branch rather than relying on floating versions.

## Decision 2 — One typed project/timeline model

Create a versioned domain model independent of UI and rendering implementation.

Expected concepts:

- ProjectDocument and ProjectSettings.
- MediaAsset reference and source metadata.
- TimelineTrack with stable ID, order, type, mute/lock state, and compositing role.
- TimelineClip with timeline start, source in/out, duration, playback speed, and asset reference.
- LayerTransform with position, scale, rotation, anchor, and opacity.
- Keyframe channels with explicit interpolation/easing.
- EffectStack and MaskSpec.
- Parent/child relationships with cycle validation.
- Text/caption payloads and audio automation.

Use integer microseconds as the canonical stored timebase for compatibility with current data, with frame snapping derived from project frame rate. Do not use floating-point seconds as the persisted source of truth.

The UI, preview, and export must all consume this same domain model. Any temporary legacy JSON bridge must be an adapter at the boundary, not a second competing source of truth.

## Decision 3 — Persistence

Introduce Room after the typed model and migration rules are tested.

- Preserve current project JSON as an import/migration source.
- Add explicit schema version upgrades and rollback-safe writes.
- Keep source-media URI permissions and file references separate from timeline metadata.
- Do not delete legacy project files until the migrated project has been reopened and validated.
- Keep guest/local projects separate from any future signed-in account namespace.

Room is not required to be introduced in the first Compose shell commit. Avoid adding a database before the domain model and migration tests are ready.

## Decision 4 — Media3 and composition

The repository currently uses Media3 1.5.1. The official Media3 release page lists 1.11.2 as the stable release dated 2026-12-21. The compatibility batch should evaluate an upgrade to 1.11.2, with all Media3 artifacts kept on the same version.

Media3 Composition supports multiple sequences, including separate video sequences that overlap for overlays and separate audio sequences. This is a strong fit for TopCut's multi-track export model.

CompositionPlayer can preview a Composition, which offers a promising path for preview/export consistency. However, the API is marked experimental and documented as still under development. Therefore:

1. Build a small CompositionPlayer compatibility spike.
2. Test VIDEO 1 + VIDEO 2 overlap, gaps, seek, audio, and lifecycle behavior on the target device.
3. Keep it behind a PlaybackBackend interface.
4. Do not make the whole app depend on experimental behavior until the spike passes and limitations are documented.
5. Maintain a fallback preview backend during the transition.

Media3 Composition documentation currently lists crossfading video/audio tracks as an unsupported operation. Transitions requiring crossfade need a separate design and must not be promised merely because basic multi-sequence composition works.

## Decision 5 — Rendering and GPU

Do not commit the entire renderer to a graphics API before measuring actual workloads.

- First evaluate Media3's video effect pipeline and custom shader support for common editor effects.
- Define a renderer interface for preview and export so UI and project data are independent from the GPU backend.
- Android supports OpenGL ES, and Media3 transformations support custom OpenGL shader effects. OpenGL ES is useful for compatibility and integration with the current Media3 effect path, but Android documentation says it is no longer under active feature development.
- Vulkan is Android's primary low-level graphics API and offers lower driver overhead, but a custom Vulkan renderer carries substantial implementation and device-testing cost.

Initial recommendation: use Media3's supported effect/composition pipeline for the first native milestones; create a measured OpenGL ES/Vulkan rendering spike only when required by a feature or profiling result. Do not introduce C++/NDK as a default dependency.

## Decision 6 — Authentication and offline-first

- Guest editing must work without registration, internet, cloud storage, or payment.
- Google sign-in is optional and must use a valid OAuth configuration.
- Account switching must never silently mix, overwrite, or delete another workspace's projects.
- Guest cleanup must be explicit and must never affect signed-in projects.
- Cloud sync is a separate optional capability, not a prerequisite for editing.
- No mandatory paid AI service, API key, or subscription may be introduced.

## Decision 7 — Incremental migration order

1. M12: audit, architecture decisions, regression baseline, CI test strategy.
2. M13: Compose application shell, design system, Home, navigation, Settings.
3. M14: project/media adapters and account state model; guest local workspace first, Google sign-in only after OAuth configuration is available.
4. M15: typed project graph and multi-track timeline engine.
5. M16: unified preview/composition backend.
6. M17–M20: transforms, keyframes, graph, effects, masks, audio, text.
7. M21: export from the same composition/render model.
8. M22–M23: advanced effects, performance, reliability, and release.

Dependencies may be batched where safe, but each milestone keeps its own acceptance tests and rollback checkpoint.
