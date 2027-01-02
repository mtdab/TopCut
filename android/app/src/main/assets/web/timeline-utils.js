(function (root, factory) {
    const api = factory();
    if (typeof module === "object" && module.exports) {
        module.exports = api;
    }
    if (root) root.TopCutTimeline = api;
})(typeof globalThis === "object" ? globalThis : this, function () {
    const MIN_SPLIT_SEGMENT_US = 100000;
    const MAX_TRIM_DURATION_US = 3600000000;

    function numberOr(value, fallback) {
        const parsed = Number(value);
        return Number.isFinite(parsed) ? parsed : fallback;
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

        if (!Number.isSafeInteger(sourceStartUs + durationUs)) return null;

        return {
            splitOffsetUs,
            firstDurationUs: splitOffsetUs,
            secondClip: {
                ...clip,
                startUs: startUs + splitOffsetUs,
                sourceStartUs: sourceStartUs + splitOffsetUs,
                durationUs: durationUs - splitOffsetUs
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
        splitClipAtPlayhead,
        maxTrimDurationUs
    };
});
