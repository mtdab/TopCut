const test = require("node:test");
const assert = require("node:assert/strict");
const timeline = require("../main/assets/web/timeline-utils.js");

test("split uses the playhead's timeline position and advances source time", () => {
    const clip = { id: "clip-a", startUs: 5000000, sourceStartUs: 2000000, durationUs: 4000000 };
    const result = timeline.splitClipAtPlayhead(clip, 6200000);
    assert.equal(result.splitOffsetUs, 1200000);
    assert.equal(result.firstDurationUs, 1200000);
    assert.equal(result.secondClip.startUs, 6200000);
    assert.equal(result.secondClip.sourceStartUs, 3200000);
    assert.equal(result.secondClip.durationUs, 2800000);
});

test("split permits exactly 100ms on both sides", () => {
    const clip = { startUs: 0, sourceStartUs: 0, durationUs: 200000 };
    assert.ok(timeline.splitClipAtPlayhead(clip, 100000));
});

test("split rejects positions less than 100ms from either edge", () => {
    const clip = { startUs: 0, sourceStartUs: 0, durationUs: 1000000 };
    assert.equal(timeline.splitClipAtPlayhead(clip, 99999), null);
    assert.equal(timeline.splitClipAtPlayhead(clip, 900001), null);
});

test("trim limit respects remaining source duration", () => {
    assert.equal(timeline.maxTrimDurationUs({ sourceStartUs: 4000000, sourceDurationUs: 10000000 }), 6000000);
});

test("invalid source offsets cannot be trimmed", () => {
    assert.equal(timeline.maxTrimDurationUs({ sourceStartUs: 11000000, sourceDurationUs: 10000000 }), 0);
});

test("legacy clips keep the one-hour safety limit", () => {
    assert.equal(timeline.maxTrimDurationUs({}), 3600000000);
});

test("transform values are normalized to safe bounds", () => {
    const value = timeline.normalizeTransform({
        x: 50000, y: -50000, scaleX: 0, scaleY: 20,
        rotationX: 120, rotationY: -120, opacity: 2
    });
    assert.equal(value.x, 10000);
    assert.equal(value.y, -10000);
    assert.equal(value.scaleX, 0.01);
    assert.equal(value.scaleY, 10);
    assert.equal(value.rotationX, 80);
    assert.equal(value.rotationY, -80);
    assert.equal(value.opacity, 1);
});

test("keyframe easing interpolates values with selectable curves", () => {
    assert.equal(timeline.easingProgress(0.5, "linear"), 0.5);
    assert.equal(timeline.easingProgress(0.5, "easeIn"), 0.25);
    assert.equal(timeline.easingProgress(0.5, "easeOut"), 0.75);
    assert.equal(timeline.easingProgress(0.5, "easeInOut"), 0.5);
    assert.equal(timeline.easingProgress(0.5, "hold"), 0);
    const value = timeline.interpolateTransformKeyframes([
        {timeMs: 0, easing: "easeIn", transform: {x: 0}},
        {timeMs: 1000, transform: {x: 100}}
    ], 500);
    assert.equal(value.x, 25);
});

test("parent graph rejects cycles, missing parents and duplicate ids", () => {
    assert.equal(timeline.hasValidParentGraph([{id:"a",parentId:"b"},{id:"b",parentId:"a"}]), false);
    assert.equal(timeline.hasValidParentGraph([{id:"a",parentId:"missing"}]), false);
    assert.equal(timeline.hasValidParentGraph([{id:"a"},{id:"a"}]), false);
    assert.equal(timeline.hasValidParentGraph([{id:"a"},{id:"b",parentId:"a"}]), true);
});

test("split rebases transform keyframes and inserts boundary values", () => {
    const clip = {
        startUs: 0, sourceStartUs: 0, durationUs: 4000000,
        transform: {x: 0},
        transformKeyframes: [
            {timeMs: 0, transform: {x: 0}},
            {timeMs: 2000, transform: {x: 100}},
            {timeMs: 3500, transform: {x: 150}}
        ]
    };
    const result = timeline.splitClipAtPlayhead(clip, 2500000);
    assert.equal(result.firstTransformKeyframes.at(-1).timeMs, 2500);
    assert.equal(result.secondClip.transformKeyframes[0].timeMs, 0);
    assert.ok(Math.abs(result.secondClip.transformKeyframes[0].transform.x - 116.6666667) < 0.0001);
    assert.equal(result.secondClip.transformKeyframes[1].timeMs, 1000);
});

test("transform interpolation returns stable initial value before first keyframe", () => {
    const value = timeline.interpolateTransformKeyframes([
        {timeMs: 100, transform: {x: 10}}
    ], 0);
    assert.equal(value.x, 10);
});
