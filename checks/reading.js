const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");
const events = {};
const messages = [];
let measure;
let onDisconnect;
let connectCount = 0;
const port = {
  onMessage: { addListener(fn) { measure = fn; } },
  onDisconnect: { addListener(fn) { onDisconnect = fn; } },
  postMessage(message) { messages.push(message); }
};
const box = { width: 400, height: 800, top: -300 };
const image = {
  tagName: "IMG", currentSrc: "https://example.test/strip.jpg?key=abc",
  complete: true, naturalHeight: 800, getBoundingClientRect: () => box
};
const document = { images: [image], elementsFromPoint: () => [image] };
vm.runInNewContext(fs.readFileSync("app/src/main/assets/reading/reading.js", "utf8"), {
  document, innerWidth: 400, scrollY: 4000, URL,
  getComputedStyle: () => ({ position: "static" }),
  browser: { runtime: { connectNative: () => { connectCount++; return port; } } },
  addEventListener(name, fn) { events[name] = fn; },
  removeEventListener() {},
  setTimeout(fn) { fn(); }, clearTimeout() {}
});
assert.equal(connectCount, 1);
onDisconnect();
assert.equal(connectCount, 2);
events.scroll();
const mark = messages.pop();
assert.equal(mark.fraction, 0.5);
assert.equal(mark.index, 0);
assert(!JSON.stringify(mark).includes("strip.jpg"));
// Small/unusable duplicate-filename image at index 0 must not abort searching index + 1.
document.images.unshift({
  tagName: "IMG", currentSrc: "https://example.test/strip.jpg?thumb=1",
  complete: true, naturalHeight: 40, getBoundingClientRect: () => ({ width: 40, height: 40, top: 0 })
});
image.currentSrc = "https://example.test/strip.jpg?key=def";
box.top += 1300;
box.height = 1000;
measure({ ...mark, attempt: 2 });
assert.equal(messages.pop().y, 5400);
image.complete = false;
measure(mark);
assert.equal(messages.length, 0);
image.complete = true;
image.currentSrc = "https://example.test/unrelated.jpg";
measure(mark);
assert.equal(messages.length, 0);
console.log("Reading image checks passed");
