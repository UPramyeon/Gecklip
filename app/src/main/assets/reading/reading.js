(() => {
  const line = 100; // CSS pixels below the top edge, independent of toolbar height.
  let port = null;
  let timer;
  let retries = 0;
  function key(img) {
    // Compare filenames locally, ignoring changes to signed query strings.
    if (!img.currentSrc.startsWith("https://")) return 0;
    const name = new URL(img.currentSrc).pathname.split("/").pop();
    let value = 0;
    for (const ch of name) value = (31 * value + ch.charCodeAt(0)) | 0;
    return value;
  }
  function usable(img, box) {
    return img.complete && img.naturalHeight > 0 && box.width >= innerWidth * 0.55 &&
      box.height >= 180 && getComputedStyle(img).position !== "fixed";
  }
  function capture() {
    if (!port || document.hidden || scrollY < 1) return;
    const img = document.elementsFromPoint(innerWidth / 2, line).find(el => el.tagName === "IMG");
    if (!img) return;
    const box = img.getBoundingClientRect();
    if (!usable(img, box)) return;
    const id = key(img);
    if (id) port.postMessage({ index: Array.prototype.indexOf.call(document.images, img),
      id, fraction: (line - box.top) / box.height, y: Math.round(scrollY) });
  }
  function schedule() {
    clearTimeout(timer);
    timer = setTimeout(capture, 140);
  }
  function onMeasure({ index, id, fraction, attempt }) {
    // Nearby adverts may have inserted another image above the strip.
    for (const offset of [0, -1, 1, -2, 2]) {
      const img = document.images[index + offset];
      if (!img || key(img) !== id) continue;
      const box = img.getBoundingClientRect();
      if (!usable(img, box)) continue;
      const y = Math.round(scrollY + box.top + fraction * box.height - line);
      if (port) port.postMessage({ attempt, y });
      return;
    }
  }
  function connect() {
    try {
      const p = browser.runtime.connectNative("gecklip_reading");
      port = p;
      p.onMessage.addListener(onMeasure);
      p.onDisconnect.addListener(() => {
        if (port === p) port = null;
        if (++retries <= 5) {
          setTimeout(connect, 250 * retries);
        } else {
          clearTimeout(timer);
          removeEventListener("scroll", schedule);
          removeEventListener("load", schedule);
        }
      });
    } catch (_) {
      port = null;
      if (++retries <= 5) setTimeout(connect, 250 * retries);
    }
  }
  addEventListener("scroll", schedule, { passive: true });
  addEventListener("load", schedule, { once: true });
  connect();
})();
