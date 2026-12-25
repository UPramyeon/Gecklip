const fs = require("node:fs");
const vm = require("node:vm");
const assert = require("node:assert/strict");

const folder = "app/src/main/assets/sni_proxy/";
const manifest = JSON.parse(fs.readFileSync(folder + "manifest.json", "utf8"));
assert.equal(manifest.browser_specific_settings.gecko.id, "sni-proxy@gecklip.local");
for (const perm of ["proxy", "nativeMessaging", "geckoViewAddons", "<all_urls>"]) {
  assert.ok(manifest.permissions.includes(perm), "Missing permission: " + perm);
}

let onRequestListener = null;
let onMessageListener = null;
const posted = [];
let nativeApp = null;

const eq = (actual, expected) =>
  assert.deepEqual(JSON.parse(JSON.stringify(actual)), expected);

const sandbox = {
  URL,
  setTimeout: () => 0,
  browser: {
    proxy: {
      onRequest: {
        addListener(listener, filter) {
          onRequestListener = listener;
          eq(filter.urls, ["<all_urls>"]);
        }
      }
    },
    runtime: {
      connectNative(appName) {
        nativeApp = appName;
        return {
          onMessage: { addListener(fn) { onMessageListener = fn; } },
          onDisconnect: { addListener() {} },
          postMessage(msg) { posted.push(msg); }
        };
      }
    }
  }
};

vm.runInNewContext(fs.readFileSync(folder + "proxy.js", "utf8"), sandbox);
assert.equal(nativeApp, "gecklip_sni_proxy");
assert.equal(posted.length, 1);
assert.equal(posted[0].ready, true);
assert.ok(onRequestListener && onMessageListener);

// Disabled by default
eq(onRequestListener({ url: "https://example.com/" }), { type: "direct" });

// Enabled routing
onMessageListener({
  enabled: true,
  host: "127.0.0.1",
  port: 44444,
  username: "u1",
  password: "p1",
  bypassHosts: ["DNS.Google", "1.1.1.1"]
});

eq(onRequestListener({ url: "https://example.com/login" }), {
  type: "socks",
  host: "127.0.0.1",
  port: 44444,
  username: "u1",
  password: "p1",
  proxyDNS: true
});
assert.equal(onRequestListener({ url: "wss://example.com/ws" }).type, "socks");
eq(onRequestListener({ url: "http://example.com/" }), { type: "direct" });
eq(onRequestListener({ url: "https://localhost/test" }), { type: "direct" });
eq(onRequestListener({ url: "https://127.0.0.1:8443/" }), { type: "direct" });
eq(onRequestListener({ url: "https://[::1]/" }), { type: "direct" });
eq(onRequestListener({ url: "https://dns.google/dns-query" }), { type: "direct" });
eq(onRequestListener({ url: "https://1.1.1.1/dns-query" }), { type: "direct" });

// Disabled again
onMessageListener({ enabled: false, port: 0 });
eq(onRequestListener({ url: "https://example.com/" }), { type: "direct" });

console.log("SNI proxy manifest and routing checks passed");
