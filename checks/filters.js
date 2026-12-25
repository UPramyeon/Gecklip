const fs = require("node:fs");
const vm = require("node:vm");
const assert = require("node:assert/strict");
const folder = "app/src/main/assets/blocker/";
const manifest = JSON.parse(fs.readFileSync(folder + "manifest.json"));
assert.equal(manifest.browser_specific_settings.gecko.id, "filters@gecklip.local");
const before = {addListener(listener, filter, options) {
    assert.equal(listener().cancel, true);
    assert.equal(options[0], "blocking");
    assert.ok(filter.urls.includes("*://*.doubleclick.net/*"));
    assert.ok(filter.urls.length >= 30);
    assert.ok(filter.urls.every(url => /^\*:\/\/\*\.[a-z0-9.-]+\/\*$/.test(url)));
    console.log(filter.urls.length + " local rules checked");
}};
vm.runInNewContext(fs.readFileSync(folder + "block.js","utf8"), {
    browser: {webRequest: {onBeforeRequest: before}}
});
