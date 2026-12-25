// Built-in GeckoView proxy router for Gecklip local SNI bypass.
let state = {
  enabled: false,
  host: "127.0.0.1",
  port: 0,
  username: "",
  password: "",
  bypassHosts: []
};

function shouldBypass(urlStr) {
  try {
    const u = new URL(urlStr);
    if (u.protocol !== "https:" && u.protocol !== "wss:") return true;
    const h = (u.hostname || "").toLowerCase();
    if (!h || h === "localhost" || h === "127.0.0.1" || h === "::1" || h === "[::1]") {
      return true;
    }
    for (let i = 0; i < state.bypassHosts.length; i++) {
      if (h === state.bypassHosts[i]) return true;
    }
    return false;
  } catch (_) {
    return true;
  }
}

browser.proxy.onRequest.addListener(
  (details) => {
    if (!state.enabled || !state.port || shouldBypass(details.url)) {
      return { type: "direct" };
    }
    return {
      type: "socks",
      host: state.host,
      port: state.port,
      username: state.username,
      password: state.password,
      proxyDNS: true
    };
  },
  { urls: ["<all_urls>"] }
);

function connectNative() {
  try {
    const port = browser.runtime.connectNative("gecklip_sni_proxy");
    port.onMessage.addListener((msg) => {
      if (!msg || typeof msg !== "object") return;
      state = {
        enabled: !!msg.enabled,
        host: typeof msg.host === "string" && msg.host ? msg.host : "127.0.0.1",
        port: typeof msg.port === "number" ? msg.port : 0,
        username: typeof msg.username === "string" ? msg.username : "",
        password: typeof msg.password === "string" ? msg.password : "",
        bypassHosts: Array.isArray(msg.bypassHosts)
          ? msg.bypassHosts.map((h) => String(h).toLowerCase())
          : []
      };
    });
    port.onDisconnect.addListener(() => {
      setTimeout(connectNative, 1000);
    });
    port.postMessage({ ready: true });
  } catch (_) {
    setTimeout(connectNative, 1500);
  }
}

connectNative();
