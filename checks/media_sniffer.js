const fs = require("node:fs");
const vm = require("node:vm");
const assert = require("node:assert/strict");

const folder = "app/src/main/assets/media_sniffer/";
const manifest = JSON.parse(fs.readFileSync(folder + "manifest.json", "utf8"));
assert.equal(manifest.browser_specific_settings.gecko.id, "media-sniffer@gecklip.local");
for (const perm of ["webRequest", "nativeMessaging", "geckoViewAddons", "<all_urls>"]) {
  assert.ok(manifest.permissions.includes(perm), "Missing permission: " + perm);
}

let listener = null;
const messages = [];
let nativeApp = null;
let now = 10000;

const sandbox = {
  URL,
  Date: { now: () => now },
  setTimeout: () => 0,
  browser: {
    webRequest: {
      onHeadersReceived: {
        addListener(fn, filter, extra) {
          listener = fn;
          assert.deepEqual(JSON.parse(JSON.stringify(filter.urls)), ["https://*/*"]);
          assert.deepEqual(JSON.parse(JSON.stringify(extra)), ["responseHeaders"]);
        }
      }
    },
    runtime: {
      connectNative(name) {
        nativeApp = name;
        return {
          onDisconnect: { addListener() {} },
          postMessage(msg) { messages.push(JSON.parse(JSON.stringify(msg))); }
        };
      }
    }
  }
};

vm.runInNewContext(fs.readFileSync(folder + "sniff.js", "utf8"), sandbox);
assert.equal(nativeApp, "gecklip_media_sniffer");
assert.ok(listener);

// Extensionless video/mp4 via 206 Partial Content
listener({
  tabId: 1,
  url: "https://cdn.example.com/play?id=42",
  statusCode: 206,
  documentUrl: "https://example.com/watch/42",
  responseHeaders: [
    { name: "Content-Type", value: "video/mp4" },
    { name: "Content-Range", value: "bytes 0-1023/9876543" }
  ]
});
assert.equal(messages.length, 1);
assert.equal(messages[0].size, 9876543);
assert.equal(messages[0].isHls, false);
assert.equal(messages[0].pageUrl, "https://example.com/watch/42");
assert.equal(messages[0].incognito, false);

// Duplicate within 5s in same tab and document ignored
listener({
  tabId: 1,
  url: "https://cdn.example.com/play?id=42",
  statusCode: 206,
  documentUrl: "https://example.com/watch/42",
  responseHeaders: [
    { name: "Content-Type", value: "video/mp4" },
    { name: "Content-Length", value: "9876543" }
  ]
});
assert.equal(messages.length, 1);

// Same video URL in another tab/page within 5s is still delivered
listener({
  tabId: 2,
  url: "https://cdn.example.com/play?id=42",
  statusCode: 206,
  documentUrl: "https://example.com/watch/other",
  responseHeaders: [
    { name: "Content-Type", value: "video/mp4" },
    { name: "Content-Length", value: "9876543" }
  ]
});
assert.equal(messages.length, 2);
assert.equal(messages[1].pageUrl, "https://example.com/watch/other");

// Segments, tiny videos, and HTML error pages ignored
listener({
  url: "https://cdn.example.com/seg1.ts",
  statusCode: 200,
  responseHeaders: [{ name: "Content-Type", value: "video/mp2t" }]
});
listener({
  url: "https://cdn.example.com/tiny.mp4",
  statusCode: 200,
  responseHeaders: [
    { name: "Content-Type", value: "video/mp4" },
    { name: "Content-Length", value: "1024" }
  ]
});
listener({
  url: "https://cdn.example.com/fake.mp4",
  statusCode: 200,
  responseHeaders: [{ name: "Content-Type", value: "text/html; charset=utf-8" }]
});
assert.equal(messages.length, 2);

// HLS playlist accepted even without content-length
listener({
  tabId: 1,
  url: "https://cdn.example.com/master.m3u8?token=x",
  statusCode: 200,
  originUrl: "https://example.com/watch/99",
  responseHeaders: [{ name: "Content-Type", value: "application/vnd.apple.mpegurl" }]
});
assert.equal(messages.length, 3);
assert.equal(messages[2].isHls, true);
assert.equal(messages[2].pageUrl, "https://example.com/watch/99");
assert.equal(messages[2].incognito, false);

// Incognito requests bypass recent cache and propagate incognito=true
listener({
  tabId: 3,
  url: "https://cdn.example.com/secret.mp4",
  statusCode: 200,
  incognito: true,
  documentUrl: "https://example.com/private/1",
  responseHeaders: [{ name: "Content-Type", value: "video/mp4" }]
});
listener({
  tabId: 3,
  url: "https://cdn.example.com/secret.mp4",
  statusCode: 200,
  incognito: true,
  documentUrl: "https://example.com/private/1",
  responseHeaders: [{ name: "Content-Type", value: "video/mp4" }]
});
assert.equal(messages.length, 5);
assert.equal(messages[3].incognito, true);
assert.equal(messages[4].incognito, true);
assert.equal(messages[0].isImage, false);

// Raster images >= 15KB and octet-stream .jpg are detected; tiny icons/svg/favicon ignored
listener({
  tabId: 1,
  url: "https://img.example.com/comic/ep01_01.webp",
  statusCode: 200,
  documentUrl: "https://example.com/comic/1",
  responseHeaders: [
    { name: "Content-Type", value: "image/webp" },
    { name: "Content-Length", value: "120000" }
  ]
});
listener({
  tabId: 1,
  url: "https://img.example.com/photo.jpg",
  statusCode: 200,
  documentUrl: "https://example.com/comic/1",
  responseHeaders: [
    { name: "Content-Type", value: "application/octet-stream" },
    { name: "Content-Length", value: "65000" }
  ]
});
listener({
  tabId: 1,
  url: "https://img.example.com/tiny.png",
  statusCode: 200,
  documentUrl: "https://example.com/comic/1",
  responseHeaders: [
    { name: "Content-Type", value: "image/png" },
    { name: "Content-Length", value: "2048" }
  ]
});
listener({
  tabId: 1,
  url: "https://img.example.com/favicon.png",
  statusCode: 200,
  documentUrl: "https://example.com/comic/1",
  responseHeaders: [
    { name: "Content-Type", value: "image/png" },
    { name: "Content-Length", value: "30000" }
  ]
});
listener({
  tabId: 1,
  url: "https://img.example.com/logo.svg",
  statusCode: 200,
  documentUrl: "https://example.com/comic/1",
  responseHeaders: [{ name: "Content-Type", value: "image/svg+xml" }]
});
assert.equal(messages.length, 7);
assert.equal(messages[5].isImage, true);
assert.equal(messages[5].isHls, false);
assert.equal(messages[6].isImage, true);

console.log("Media sniffer manifest and detection checks passed");
