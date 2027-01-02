(function (root, factory) {
    const api = factory();
    if (typeof module === "object" && module.exports) {
        module.exports = api;
    }
    if (root) root.TopCutTimeline = api;
})(typeof globalThis === "object" ? globalThis : this, function () {
    const MIN_SPLIT_SEGMENT_US = 100000;
    const MAX_TRIM_DURATION_US = 3600000000;
    const TRANSFORM_KEYS = [
        "x", "y", "scaleX", "scaleY", "rotation",
        "rotationX", "rotationY", "opacity", "anchorX", "anchorY"
    ];
    const TRANSFORM_DEFAULTS = {
        x: 0, y: 0, scaleX: 1, scaleY: 1, rotation: 0,
        rotationX: 0, rotationY: 0, opacity: 1, anchorX: 0.5, anchorY: 0.5
    };
    const EASINGS = new Set(["linear", "easeIn", "easeOut", "easeInOut", "hold"]);

    function numberOr(value, fallback) {
        const parsed = Number(value);
        return Number.isFinite(parsed) ? parsed : fallback;
    }

    function normalizeTransform(raw) {
        const value = raw && typeof raw === "object" ? raw : {};
        const next = {};
        TRANSFORM_KEYS.forEach(key => {
            const n = numberOr(value[key], TRANSFORM_DEFAULTS[key]);
            if (key === "x" || key === "y") next[key] = Math.max(-10000, Math.min(10000, n));
            else if (key === "scaleX" || key === "scaleY") next[key] = Math.max(0.01, Math.min(10, n));
            else if (key === "rotation") next[key] = Math.max(-3600, Math.min(3600, n));
            else if (key === "rotationX" || key === "rotationY") next[key] = Math.max(-80, Math.min(80, n));
            else if (key === "opacity" || key === "anchorX" || key === "anchorY") {
                next[key] = Math.max(0, Math.min(1, n));
            }
        });
        return next;
    }

    function easingProgress(progress, easing) {
        const t = Math.max(0, Math.min(1, numberOr(progress, 0)));
        switch (EASINGS.has(easing) ? easing : "linear") {
            case "easeIn": return t * t;
            case "easeOut": return 1 - (1 - t) * (1 - t);
            case "easeInOut": return t * t * (3 - 2 * t);
            case "hold": return t < 1 ? 0 : 1;
            default: return t;
        }
    }

    function cleanFrames(frames) {
        const byTime = new Map();
        (Array.isArray(frames) ? frames : []).forEach(frame => {
            const timeMs = Number(frame && frame.timeMs);
            if (!Number.isSafeInteger(timeMs) || timeMs < 0) return;
            byTime.set(timeMs, {
                timeMs,
                easing: EASINGS.has(frame.easing) ? frame.easing : "linear",
                transform: normalizeTransform(frame.transform)
            });
        });
        return Array.from(byTime.values()).sort((a, b) => a.timeMs - b.timeMs);
    }

    function interpolateTransformKeyframes(frames, timeMs, fallback) {
        const sorted = cleanFrames(frames);
        const base = normalizeTransform(fallback);
        if (!sorted.length) return base;
        const time = Math.max(0, numberOr(timeMs, 0));
        const before = [...sorted].reverse().find(frame => frame.timeMs <= time);
        const after = sorted.find(frame => frame.timeMs >= time);
        if (!before) return {...sorted[0].transform};
        if (!after || before.timeMs === after.timeMs) return {...before.transform};

        const rawProgress = (time - before.timeMs) / (after.timeMs - before.timeMs);
        const progress = easingProgress(rawProgress, before.easing);
        const result = {};
        TRANSFORM_KEYS.forEach(key => {
            const a = before.transform[key];
            const b = after.transform[key];
            result[key] = a + (b - a) * progress;
        });
        return normalizeTransform(result);
    }

    function hasValidParentGraph(layers) {
        if (!Array.isArray(layers) || layers.length > 512) return false;
        const map = new Map();
        for (const layer of layers) {
            if (!layer || typeof layer.id !== "string" || !layer.id.trim() ||
                map.has(layer.id)) return false;
            const parent = typeof layer.parentId === "string" && layer.parentId.trim()
                ? layer.parentId : null;
            map.set(layer.id, parent);
        }
        for (const parent of map.values()) {
            if (parent !== null && !map.has(parent)) return false;
        }
        const done = new Set();
        for (const id of map.keys()) {
            const path = new Set();
            let current = id;
            while (current !== null && !done.has(current)) {
                if (path.has(current)) return false;
                path.add(current);
                current = map.get(current);
            }
            path.forEach(node => done.add(node));
        }
        return true;
    }

    function splitClipAtPlayhead(clip, playheadUs) {
        if (!clip || typeof clip !== "object") return null;
        const startUs = Math.max(0, numberOr(clip.startUs, 0));
        const durationUs = numberOr(clip.durationUs, 0);
        const sourceStartUs = Math.max(0, numberOr(clip.sourceStartUs, 0));
        const splitOffsetUs = numberOr(playheadUs, NaN) - startUs;

        if (!Number.isSafeInteger(durationUs) || durationUs <= 0 ||
            !Number.isSafeInteger(splitOffsetUs) ||
            splitOffsetUs < MIN_SPLIT_SEGMENT_US ||
            durationUs - splitOffsetUs < MIN_SPLIT_SEGMENT_US) {
            return null;
        }

        if (!Number.isSafeInteger(sourceStartUs + durationUs) ||
            !Number.isSafeInteger(startUs + durationUs)) return null;

        const splitOffsetMs = Math.floor(splitOffsetUs / 1000);
        const transform = normalizeTransform(clip.transform);
        const frames = cleanFrames(clip.transformKeyframes);
        let firstFrames = frames;
        let secondFrames = [];
        if (frames.length) {
            const boundary = interpolateTransformKeyframes(frames, splitOffsetMs, transform);
            firstFrames = frames.filter(frame => frame.timeMs < splitOffsetMs);
            firstFrames.push({
                timeMs: splitOffsetMs,
                easing: "linear",
                transform: boundary
            });
            secondFrames = [{
                timeMs: 0,
                easing: "linear",
                transform: boundary
            }, ...frames.filter(frame => frame.timeMs > splitOffsetMs).map(frame => ({
                ...frame,
                timeMs: frame.timeMs - splitOffsetMs
            }))];
        }

        return {
            splitOffsetUs,
            firstDurationUs: splitOffsetUs,
            firstTransformKeyframes: firstFrames,
            secondClip: {
                ...clip,
                startUs: startUs + splitOffsetUs,
                sourceStartUs: sourceStartUs + splitOffsetUs,
                durationUs: durationUs - splitOffsetUs,
                transformKeyframes: secondFrames.length ? secondFrames : (clip.transformKeyframes || [])
            }
        };
    }

    function maxTrimDurationUs(clip) {
        if (!clip || typeof clip !== "object") return 0;
        const sourceDurationUs = Math.max(0, numberOr(clip.sourceDurationUs, 0));
        const sourceStartUs = Math.max(0, numberOr(clip.sourceStartUs, 0));
        if (sourceDurationUs > 0) {
            return Math.max(0, sourceDurationUs - sourceStartUs);
        }
        return MAX_TRIM_DURATION_US;
    }

    return {
        MIN_SPLIT_SEGMENT_US,
        MAX_TRIM_DURATION_US,
        TRANSFORM_DEFAULTS,
        normalizeTransform,
        easingProgress,
        interpolateTransformKeyframes,
        hasValidParentGraph,
        splitClipAtPlayhead,
        maxTrimDurationUs
    };
});
