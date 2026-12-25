// Read-only media URL detector for Gecklip video downloads. No storage or blocking.
let port = null;
const recent = new Map();

function headerValue(headers, name) {
  if (!Array.isArray(headers)) return "";
  const target = name.toLowerCase();
  for (let i = 0; i < headers.length; i++) {
    const h = headers[i];
    if (h && typeof h.name === "string" && h.name.toLowerCase() === target) {
      return typeof h.value === "string" ? h.value : "";
    }
  }
  return "";
}

function cleanPath(urlStr) {
  try {
    return new URL(urlStr).pathname.toLowerCase();
  } catch (_) {
    return "";
  }
}

function parseSize(headers) {
  const range = headerValue(headers, "content-range");
  const slash = range.lastIndexOf("/");
  if (slash >= 0) {
    const total = parseInt(range.slice(slash + 1), 10);
    if (Number.isFinite(total) && total > 0) return total;
  }
  const len = parseInt(headerValue(headers, "content-length"), 10);
  return Number.isFinite(len) && len > 0 ? len : -1;
}

function classify(urlStr, headers) {
  if (!urlStr || !urlStr.startsWith("https://")) return null;
  const path = cleanPath(urlStr);
  if (!path) return null;
  if (/\.(ts|m4s|aac|vtt|srt|key|svg|ico|js|css)$/.test(path)) {
    return null;
  }
  const rawMime = headerValue(headers, "content-type");
  const mime = rawMime.split(";")[0].trim().toLowerCase();
  if (mime === "text/html" || mime === "application/json" ||
      mime === "image/svg+xml" || mime === "image/x-icon" || mime === "image/vnd.microsoft.icon") {
    return null;
  }
  const isHls =
    mime === "application/vnd.apple.mpegurl" ||
    mime === "application/x-mpegurl" ||
    mime === "audio/mpegurl" ||
    mime === "audio/x-mpegurl" ||
    path.endsWith(".m3u8");
  const isVideo =
    (mime.startsWith("video/") && mime !== "video/mp2t") ||
    /\.(mp4|webm|mov|m4v)$/.test(path);
  const isImage = !isHls && !isVideo && !path.includes("favicon") && (
    mime === "image/jpeg" || mime === "image/jpg" || mime === "image/png" ||
    mime === "image/webp" || mime === "image/gif" || mime === "image/avif" || mime === "image/bmp" ||
    ((!mime || mime === "application/octet-stream") && /\.(jpg|jpeg|png|webp|gif|avif|bmp)$/.test(path))
  );
  if (!isHls && !isVideo && !isImage) return null;

  const size = parseSize(headers);
  if (isVideo && size > 0 && size < 65536) return null;
  if (isImage && size > 0 && size < 15360) return null;
  return { url: urlStr, mime, size, isHls, isImage };
}

function connectNative() {
  try {
    const p = browser.runtime.connectNative("gecklip_media_sniffer");
    port = p;
    p.onDisconnect.addListener(() => {
      if (port === p) port = null;
      setTimeout(connectNative, 1500);
    });
  } catch (_) {
    port = null;
    setTimeout(connectNative, 2000);
  }
}

browser.webRequest.onHeadersReceived.addListener(
  (details) => {
    if (!port || !details) return;
    if (details.statusCode < 200 || details.statusCode >= 300) return;
    const item = classify(details.url, details.responseHeaders);
    if (!item) return;

    const pageUrl = details.documentUrl || details.originUrl || "";
    const tabId = typeof details.tabId === "number" ? details.tabId : -1;
    const isPrivate = !!details.incognito;

    if (!isPrivate) {
      const dedupeKey = `${tabId}|${pageUrl}|${item.url}`;
      const now = Date.now();
      const prev = recent.get(dedupeKey) || 0;
      if (now - prev < 5000) return;
      for (const [k, ts] of recent) {
        if (now - ts >= 5000) recent.delete(k);
      }
      if (recent.size > 400) recent.clear();
      recent.set(dedupeKey, now);
    }

    try {
      port.postMessage({
        url: item.url,
        mime: item.mime,
        size: item.size,
        isHls: item.isHls,
        isImage: item.isImage,
        pageUrl,
        incognito: isPrivate
      });
    } catch (_) {}
  },
  { urls: ["https://*/*"] },
  ["responseHeaders"]
);

connectNative();
