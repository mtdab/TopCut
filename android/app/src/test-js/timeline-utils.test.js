const test = require("node:test");
const assert = require("node:assert/strict");
const timeline = require("../../main/assets/web/timeline-utils.js");

test("split uses the playhead's timeline position and advances source time", () => {
    const clip = {
        id: "clip-a",
        startUs: 5_000_000,
        sourceStartUs: 2_000_000,
        durationUs: 4_000_000
    };
    const result = timeline.splitClipAtPlayhead(clip, 6_200_000);

    assert.equal(result.splitOffsetUs, 1_200_000);
    assert.equal(result.firstDurationUs, 1_200_000);
    assert.equal(result.secondClip.startUs, 6_200_000);
    assert.equal(result.secondClip.sourceStartUs, 3_200_000);
    assert.equal(result.secondClip.durationUs, 2_800_000);
});

test("split permits exactly 100ms on both sides", () => {
    const clip = { startUs: 0, sourceStartUs: 0, durationUs: 200_000 };
    assert.ok(timeline.splitClipAtPlayhead(clip, 100_000));
});

test("split rejects positions less than 100ms from either edge", () => {
    const clip = { startUs: 0, sourceStartUs: 0, durationUs: 1_000_000 };
    assert.equal(timeline.splitClipAtPlayhead(clip, 99_999), null);
    assert.equal(timeline.splitClipAtPlayhead(clip, 900_001), null);
});

test("trim limit respects the remaining source duration", () => {
    const clip = { sourceStartUs: 4_000_000, sourceDurationUs: 10_000_000 };
    assert.equal(timeline.maxTrimDurationUs(clip), 6_000_000);
});

test("invalid source offsets cannot be trimmed", () => {
    const clip = { sourceStartUs: 11_000_000, sourceDurationUs: 10_000_000 };
    assert.equal(timeline.maxTrimDurationUs(clip), 0);
});

test("legacy clips without source metadata keep the one-hour safety limit", () => {
    assert.equal(timeline.maxTrimDurationUs({}), 3_600_000_000);
});
