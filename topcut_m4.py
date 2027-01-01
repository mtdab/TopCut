from pathlib import Path

ROOT = Path("android/app/src/main")
main = ROOT / "java/com/topcut/editor/MainActivity.kt"
html = ROOT / "assets/web/index.html"

def patch(path, old, new, label):
    text = path.read_text()
    count = text.count(old)
    if count != 1:
        raise SystemExit(f"STOP: anchor {label!r} ditemukan {count} kali.")
    path.write_text(text.replace(old, new, 1))
    print("OK:", label)

# 1. Native project timeline persistence bridge.
patch(
    main,
    '        @JavascriptInterface\n        fun listMedia(): String = mediaRepository.load().toString()',
    '''        @JavascriptInterface
        fun loadTimeline(projectId: String): String {
            return try {
                val project = projectRepository.load(projectId)
                val result = JSONArray()
                project?.clips?.forEach { clip ->
                    result.put(JSONObject(clip.toString()))
                }
                result.toString()
            } catch (_: Exception) {
                "[]"
            }
        }

        @JavascriptInterface
        fun saveTimeline(projectId: String, clipsJson: String): Boolean {
            return try {
                val project = projectRepository.load(projectId) ?: return false
                val incoming = JSONArray(clipsJson)
                val clips = mutableListOf<JSONObject>()

                for (index in 0 until incoming.length()) {
                    val clip = incoming.optJSONObject(index) ?: continue
                    val id = clip.optString("id")
                    val uri = clip.optString("uri")
                    val track = clip.optString("track")
                    val duration = clip.optLong("durationUs", 0L)

                    if (id.isBlank() || uri.isBlank()) continue
                    if (track !in setOf("video", "video2", "audio", "text")) continue
                    if (duration <= 0L) continue

                    clips.add(JSONObject(clip.toString()))
                }

                project.clips = clips
                projectRepository.save(project)
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun listMedia(): String = mediaRepository.load().toString()''',
    "timeline persistence bridge"
)

# 2. Timeline controls and styling.
patch(
    html,
    '\n</style>',
    '''
.timeline-controls{
display:flex;align-items:center;gap:7px;flex-wrap:wrap;
margin:10px 0 12px;padding:10px;background:#1b1b1b;
border:1px solid #333;border-radius:10px
}
.timeline-controls button{
background:#303030;border:1px solid #484848;border-radius:7px;
padding:9px 11px;font-size:10px
}
.timeline-controls button.primary-control{background:var(--lime);color:#111;border-color:var(--lime)}
.timeline-controls button:disabled{opacity:.35}
.timeline-playhead{display:grid;grid-template-columns:1fr auto;gap:10px;align-items:center;margin:8px 0 14px}
.timeline-playhead input{width:100%;accent-color:var(--lime)}
.timeline-playhead span{font-size:10px;color:#bbb;font-variant-numeric:tabular-nums}
.track-content{position:relative;min-height:54px;touch-action:pan-x}
.clip{position:relative;flex:0 0 auto;min-width:92px;max-width:190px;cursor:grab;user-select:none}
.clip.selected{outline:2px solid var(--lime);outline-offset:1px}
.clip small{display:block;font-size:8px;opacity:.7;margin-top:4px}
.clip-actions{display:flex;gap:4px;margin-top:6px}
.clip-actions button{background:#242424;color:#eee;border:1px solid #555;border-radius:4px;padding:4px 5px;font-size:8px}
.clip-actions button.delete-clip{color:#ff9999}
.track-content.drop-target{background:#292e1b;outline:1px dashed var(--lime)}
.timeline-empty{white-space:nowrap}
''',
    "timeline editor styles"
)

# 3. Add playhead and clip-edit controls.
patch(
    html,
    '<div class="timeline-head"><h2>Timeline</h2><span id="timeline-duration">00:00:00</span></div>',
    '''<div class="timeline-head"><h2>Timeline</h2><span id="timeline-duration">00:00:00</span></div>
<div class="timeline-controls">
<button class="primary-control" onclick="splitSelectedClip()">✂ SPLIT</button>
<button onclick="trimSelectedClip()">TRIM</button>
<button onclick="removeSelectedClip()">DELETE CLIP</button>
<button onclick="moveSelectedClip(-1)">← MOVE</button>
<button onclick="moveSelectedClip(1)">MOVE →</button>
</div>
<div class="timeline-playhead">
<input id="timeline-seek" type="range" min="0" max="1000" value="0" oninput="seekTimeline(this.value)">
<span id="timeline-playhead-time">00:00.0</span>
</div>''',
    "timeline editing toolbar"
)

# 4. Replace editor open function so saved clips are restored.
start = html.read_text().find("function openEditor(project) {")
end = html.read_text().find("\nfunction closeEditor()", start)
if start < 0 or end < 0:
    raise SystemExit("STOP: openEditor anchor missing.")

new_open = '''function openEditor(project) {
    activeProject = project;
    timelineItems = [];

    try {
        const saved = JSON.parse(
            window.TopCutAndroid.loadTimeline(project.id)
        );
        timelineItems = Array.isArray(saved) ? saved : [];
    } catch (_) {
        timelineItems = [];
    }

    selectedTimelineClipId = null;
    timelinePlayheadUs = 0;
    document.getElementById("home-view").classList.add("hidden");
    document.getElementById("editor-view").classList.remove("hidden");
    document.getElementById("editor-project-name").textContent =
        project.name || "Untitled Project";
    document.getElementById("editor-project-meta").textContent =
        (project.width || 1920) + " × " +
        (project.height || 1080) + "  ·  " +
        (project.frameRate || 30) + " FPS";
    renderTimeline();
    renderEditorMedia();
    window.scrollTo(0, 0);
    setTimeout(updatePreviewBounds, 100);
}
'''
html.write_text(html.read_text()[:start] + new_open + html.read_text()[end:])
print("OK: restore saved timeline")

# 5. Replace session-only clip functions with persistent editor operations.
text = html.read_text()
start = text.find("function addMediaToTimeline(media) {")
end = text.find("\nfunction openFirstProjectHint()", start)
if start < 0 or end < 0:
    raise SystemExit("STOP: timeline function anchors missing.")

new_timeline = r'''let selectedTimelineClipId = null;
let timelinePlayheadUs = 0;
let draggedTimelineClipId = null;

const TRACK_ORDER = ["video", "video2", "audio", "text"];
const TRACK_LABELS = {
    video: "VIDEO 1",
    video2: "VIDEO 2",
    audio: "AUDIO 1",
    text: "TEXT 1"
};

function timelineDurationUs() {
    return timelineItems.reduce((maximum, clip) => {
        const start = Math.max(0, Number(clip.startUs) || 0);
        const duration = Math.max(0, Number(clip.durationUs) || 0);
        return Math.max(maximum, start + duration);
    }, 0);
}

function timelineTime(us, tenths = false) {
    const seconds = Math.max(0, us / 1000000);
    const minutes = Math.floor(seconds / 60);
    const wholeSeconds = Math.floor(seconds % 60);
    const base = String(minutes).padStart(2, "0") + ":" +
        String(wholeSeconds).padStart(2, "0");
    return tenths ? base + "." + Math.floor((seconds % 1) * 10) : base;
}

function saveTimeline() {
    if (!activeProject || !window.TopCutAndroid) return false;
    try {
        const ok = window.TopCutAndroid.saveTimeline(
            activeProject.id,
            JSON.stringify(timelineItems)
        );
        if (!ok) console.warn("TopCut: timeline save failed");
        return !!ok;
    } catch (error) {
        console.warn("TopCut: timeline save error", error);
        return false;
    }
}

function selectTimelineClip(id) {
    selectedTimelineClipId = id;
    const clip = timelineItems.find(item => item.id === id);
    if (clip) {
        const media = mediaItems.find(item => item.uri === clip.uri);
        if (media && (media.mimeType || "").startsWith("video/")) {
            selectEffectClip({
                id: clip.id,
                name: clip.name
            });
        }
    }
    renderTimeline();
}

function addMediaToTimeline(media) {
    if (!activeProject || !media || !media.uri) return;

    const mime = media.mimeType || "";
    const track = mime.startsWith("audio/") ? "audio" :
        mime.startsWith("video/") ? "video" : "video2";

    const lastEnd = timelineItems
        .filter(item => item.track === track)
        .reduce((end, item) => Math.max(
            end,
            (Number(item.startUs) || 0) + (Number(item.durationUs) || 0)
        ), 0);

    const clip = {
        id: "clip-" + Date.now() + "-" + Math.random().toString(36).slice(2, 8),
        name: media.name || "Untitled media",
        uri: media.uri,
        mimeType: mime,
        track: track,
        startUs: lastEnd,
        sourceStartUs: 0,
        durationUs: 5000000
    };

    timelineItems.push(clip);
    selectedTimelineClipId = clip.id;

    if (mime.startsWith("video/")) {
        selectPreview(media);
        selectEffectClip(clip);
    }

    saveTimeline();
    renderTimeline();
}

function removeSelectedClip() {
    if (!selectedTimelineClipId) {
        alert("Select a clip first.");
        return;
    }
    timelineItems = timelineItems.filter(
        clip => clip.id !== selectedTimelineClipId
    );
    selectedTimelineClipId = null;
    saveTimeline();
    renderTimeline();
}

function splitSelectedClip() {
    const clip = timelineItems.find(
        item => item.id === selectedTimelineClipId
    );
    if (!clip) {
        alert("Select a clip to split.");
        return;
    }

    const duration = Number(clip.durationUs) || 0;
    const firstHalf = Math.floor(duration / 2);
    const secondHalf = duration - firstHalf;

    if (firstHalf < 250000 || secondHalf < 250000) {
        alert("This clip is too short to split.");
        return;
    }

    const originalStart = Number(clip.startUs) || 0;
    const second = {
        ...clip,
        id: "clip-" + Date.now() + "-" + Math.random().toString(36).slice(2, 8),
        startUs: originalStart + firstHalf,
        sourceStartUs: (Number(clip.sourceStartUs) || 0) + firstHalf,
        durationUs: secondHalf,
        name: (clip.name || "Clip") + " (2)"
    };

    clip.durationUs = firstHalf;
    timelineItems.push(second);
    selectedTimelineClipId = second.id;
    saveTimeline();
    renderTimeline();
}

function trimSelectedClip() {
    const clip = timelineItems.find(
        item => item.id === selectedTimelineClipId
    );
    if (!clip) {
        alert("Select a clip to trim.");
        return;
    }

    const current = (Number(clip.durationUs) || 5000000) / 1000000;
    const value = prompt("New clip duration in seconds:", current.toFixed(2));
    if (value === null) return;

    const seconds = Number(value);
    if (!Number.isFinite(seconds) || seconds < 0.25 || seconds > 3600) {
        alert("Duration must be between 0.25 and 3600 seconds.");
        return;
    }

    clip.durationUs = Math.round(seconds * 1000000);
    saveTimeline();
    renderTimeline();
}

function moveSelectedClip(direction) {
    const clip = timelineItems.find(
        item => item.id === selectedTimelineClipId
    );
    if (!clip) {
        alert("Select a clip first.");
        return;
    }

    const index = TRACK_ORDER.indexOf(clip.track);
    const next = TRACK_ORDER[index + direction];
    if (!next) return;

    clip.track = next;
    if (next === "audio" && !(clip.mimeType || "").startsWith("audio/")) {
        alert("This clip is not audio media, but it can still be placed on this track.");
    }
    saveTimeline();
    renderTimeline();
}

function seekTimeline(value) {
    const duration = timelineDurationUs();
    timelinePlayheadUs = Math.round(duration * Number(value) / 1000);
    document.getElementById("timeline-playhead-time").textContent =
        timelineTime(timelinePlayheadUs, true);
}

function renderTimeline() {
    const targets = {
        video: document.getElementById("track-video"),
        video2: document.getElementById("track-video2"),
        audio: document.getElementById("track-audio"),
        text: document.getElementById("track-text")
    };

    Object.entries(targets).forEach(([key, target]) => {
        if (!target) return;
        target.innerHTML = "";
        target.dataset.track = key;

        target.ondragover = event => {
            event.preventDefault();
            target.classList.add("drop-target");
        };
        target.ondragleave = () => target.classList.remove("drop-target");
        target.ondrop = event => {
            event.preventDefault();
            target.classList.remove("drop-target");
            const clip = timelineItems.find(
                item => item.id === draggedTimelineClipId
            );
            if (!clip) return;
            clip.track = key;
            selectedTimelineClipId = clip.id;
            saveTimeline();
            renderTimeline();
        };

        const clips = timelineItems
            .filter(item => item.track === key)
            .sort((a, b) => (a.startUs || 0) - (b.startUs || 0));

        if (!clips.length) {
            const empty = document.createElement("span");
            empty.className = "timeline-empty";
            empty.textContent = key === "video" ? "Add video media" :
                key === "video2" ? "Overlay track" :
                key === "audio" ? "Add audio media" : "Text overlays";
            target.appendChild(empty);
            return;
        }

        clips.forEach(clip => {
            const block = document.createElement("div");
            block.className = "clip" +
                (clip.id === selectedTimelineClipId ? " selected" : "");
            block.draggable = true;
            block.title = "Drag to move between tracks";
            block.addEventListener("dragstart", event => {
                draggedTimelineClipId = clip.id;
                event.dataTransfer.effectAllowed = "move";
                event.dataTransfer.setData("text/plain", clip.id);
            });
            block.addEventListener("dragend", () => {
                draggedTimelineClipId = null;
                Object.values(targets).forEach(node =>
                    node && node.classList.remove("drop-target")
                );
            });

            const title = document.createElement("span");
            title.textContent = clip.name || "Untitled clip";
            const meta = document.createElement("small");
            meta.textContent = timelineTime(clip.durationUs || 0, true) +
                " · " + timelineTime(clip.startUs || 0, true);

            const actions = document.createElement("div");
            actions.className = "clip-actions";
            const select = document.createElement("button");
            select.textContent = "SELECT";
            select.onclick = event => {
                event.stopPropagation();
                selectTimelineClip(clip.id);
            };
            const remove = document.createElement("button");
            remove.textContent = "×";
            remove.className = "delete-clip";
            remove.title = "Remove clip";
            remove.onclick = event => {
                event.stopPropagation();
                selectedTimelineClipId = clip.id;
                removeSelectedClip();
            };

            actions.append(select, remove);
            block.append(title, meta, actions);
            block.onclick = () => selectTimelineClip(clip.id);
            target.appendChild(block);
        });
    });

    const duration = timelineDurationUs();
    document.getElementById("timeline-duration").textContent =
        timelineItems.length + " CLIPS · " + timelineTime(duration, true);

    const seek = document.getElementById("timeline-seek");
    seek.value = duration > 0
        ? Math.round(timelinePlayheadUs / duration * 1000)
        : 0;
    document.getElementById("timeline-playhead-time").textContent =
        timelineTime(timelinePlayheadUs, true);
}
'''
html.write_text(text[:start] + new_timeline + text[end:])
print("OK: persistent timeline operations")

# 6. Keep playhead in range and clarify workspace status.
patch(
    html,
    '<p class="editor-note">Workspace foundation: clips are currently arranged in this session only. Playback, trimming, effects, project timeline saving and rendering will be implemented in upcoming milestones.</p>',
    '<p class="editor-note">Timeline autosaves to this project. Select clips to edit, drag them between tracks, or use Split and Trim controls.</p>',
    "workspace status text"
)

print("\\nMILESTONE 4 PATCH COMPLETE")
