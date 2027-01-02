const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

test("embedded editor JavaScript parses without syntax errors", () => {
    const htmlPath = path.join(__dirname, "../main/assets/web/index.html");
    const html = fs.readFileSync(htmlPath, "utf8");
    const scripts = [...html.matchAll(/<script(?![^>]*\bsrc=)[^>]*>([\s\S]*?)<\/script>/gi)]
        .map(match => match[1])
        .filter(source => source.trim().length > 0);

    assert.ok(scripts.length > 0, "Expected at least one inline editor script");
    scripts.forEach((source, index) => {
        assert.doesNotThrow(
            () => new vm.Script(source, {filename: "index.inline." + index + ".js"}),
            "Inline editor script " + index + " should parse"
        );
    });
});

test("key editor actions are connected to real handlers", () => {
    const htmlPath = path.join(__dirname, "../main/assets/web/index.html");
    const html = fs.readFileSync(htmlPath, "utf8");
    for (const action of [
        "openSettings()", "clearTemporaryWorkspace()", "addLayerKeyframe()",
        "jumpLayerKeyframe(-1)", "deleteLayerKeyframe()", "addTextLayer()"
    ]) {
        assert.ok(html.includes(action), "Missing handler reference: " + action);
    }
});
