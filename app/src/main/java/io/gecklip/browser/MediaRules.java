package io.gecklip.browser;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure Java helpers for classifying video/HLS responses, parsing non-encrypted HLS playlists,
 * and generating safe media download filenames. Kept pure Java for CI checks.
 */
public final class MediaRules {
    private MediaRules() {}

    public static final int MAX_HLS_SEGMENTS = 3000;
    private static final Pattern BANDWIDTH = Pattern.compile("BANDWIDTH=(\\d+)");
    private static final Pattern RESOLUTION = Pattern.compile("RESOLUTION=(\\d+x\\d+)");
    private static final Pattern URI_ATTR = Pattern.compile("URI=\"([^\"]+)\"");
    private static final Pattern KEY_METHOD = Pattern.compile("METHOD=([^,\\s]+)");

    public static final class HlsVariant {
        public final String url;
        public final int bandwidth;
        public final String resolution;

        public HlsVariant(String url, int bandwidth, String resolution) {
            this.url = url;
            this.bandwidth = bandwidth;
            this.resolution = resolution;
        }
    }

    public static final class HlsPlaylist {
        public final boolean encrypted;
        public final boolean separateAudio;
        public final boolean live;
        public final boolean byteRange;
        public final boolean truncated;
        public final boolean hasInvalidSegment;
        public final List<HlsVariant> variants;
        public final String initSegmentUrl;
        public final List<String> segments;

        public HlsPlaylist(
                boolean encrypted,
                boolean separateAudio,
                boolean live,
                boolean byteRange,
                boolean truncated,
                boolean hasInvalidSegment,
                List<HlsVariant> variants,
                String initSegmentUrl,
                List<String> segments) {
            this.encrypted = encrypted;
            this.separateAudio = separateAudio;
            this.live = live;
            this.byteRange = byteRange;
            this.truncated = truncated;
            this.hasInvalidSegment = hasInvalidSegment;
            this.variants = variants;
            this.initSegmentUrl = initSegmentUrl;
            this.segments = segments;
        }

        public boolean isMaster() {
            return !variants.isEmpty();
        }
    }

    public static String normalizeMime(String raw) {
        if (raw == null) return "";
        int semi = raw.indexOf(';');
        return (semi >= 0 ? raw.substring(0, semi) : raw).trim().toLowerCase(Locale.ROOT);
    }

    public static boolean isRejectedMediaMime(String rawMime) {
        String mime = normalizeMime(rawMime);
        return mime.equals("text/html")
                || mime.equals("application/xhtml+xml")
                || mime.equals("application/json")
                || mime.equals("text/plain")
                || mime.equals("application/xml")
                || mime.equals("text/xml")
                || mime.equals("text/css")
                || mime.equals("text/javascript")
                || mime.equals("application/javascript");
    }

    public static boolean isHlsMime(String rawMime) {
        String mime = normalizeMime(rawMime);
        return mime.equals("application/vnd.apple.mpegurl")
                || mime.equals("application/x-mpegurl")
                || mime.equals("audio/mpegurl")
                || mime.equals("audio/x-mpegurl");
    }

    public static String cleanPath(String url) {
        if (url == null) return "";
        String noHash = url;
        int hash = noHash.indexOf('#');
        if (hash >= 0) noHash = noHash.substring(0, hash);
        int q = noHash.indexOf('?');
        if (q >= 0) noHash = noHash.substring(0, q);
        return noHash.toLowerCase(Locale.ROOT);
    }

    public static boolean isHlsUrl(String url) {
        return cleanPath(url).endsWith(".m3u8");
    }

    public static boolean isDirectVideoPath(String url) {
        String path = cleanPath(url);
        return path.endsWith(".mp4") || path.endsWith(".webm")
                || path.endsWith(".mov") || path.endsWith(".m4v");
    }

    public static boolean isDashUrl(String url) {
        return cleanPath(url).endsWith(".mpd");
    }

    public static String guessExtension(String url, String rawMime) {
        String mime = normalizeMime(rawMime);
        if (isHlsMime(mime) || isHlsUrl(url)) return "ts";
        if (mime.equals("video/webm")) return "webm";
        if (mime.equals("video/quicktime")) return "mov";
        if (mime.equals("video/x-m4v")) return "m4v";
        if (mime.equals("video/mp4")) return "mp4";
        String path = cleanPath(url);
        if (path.endsWith(".webm")) return "webm";
        if (path.endsWith(".mov")) return "mov";
        if (path.endsWith(".m4v")) return "m4v";
        return "mp4";
    }

    public static String extensionMime(String ext) {
        switch (ext) {
            case "webm": return "video/webm";
            case "mov": return "video/quicktime";
            case "m4v": return "video/x-m4v";
            case "ts": return "video/mp2t";
            default: return "video/mp4";
        }
    }

    public static String buildFileName(String preferredTitle, String url, String ext) {
        String safeExt = ext.matches("mp4|webm|mov|m4v|ts") ? ext : "mp4";
        String base = preferredTitle == null ? "" : preferredTitle.trim();
        if (base.isEmpty()) {
            String path = cleanPath(url);
            int slash = path.lastIndexOf('/');
            String leaf = slash >= 0 ? path.substring(slash + 1) : "";
            int dot = leaf.lastIndexOf('.');
            base = dot > 0 ? leaf.substring(0, dot) : leaf;
        }
        String sanitized = UrlPolicy.downloadName(base.isEmpty() ? "video" : base);
        int dot = sanitized.lastIndexOf('.');
        if (dot > 0) {
            String existingExt = sanitized.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (existingExt.matches("mp4|webm|mov|m4v|ts|m3u8")) {
                sanitized = sanitized.substring(0, dot);
            }
        }
        if (sanitized.isEmpty()) sanitized = "video";
        if (sanitized.length() > 64) sanitized = sanitized.substring(0, 64);
        return sanitized + "." + safeExt;
    }

    public static String guessImageExtension(String url, String rawMime) {
        String mime = normalizeMime(rawMime);
        if (mime.equals("image/png")) return "png";
        if (mime.equals("image/webp")) return "webp";
        if (mime.equals("image/gif")) return "gif";
        if (mime.equals("image/avif")) return "avif";
        if (mime.equals("image/bmp")) return "bmp";
        if (mime.equals("image/jpeg") || mime.equals("image/jpg")) return "jpg";
        String path = cleanPath(url);
        if (path.endsWith(".png")) return "png";
        if (path.endsWith(".webp")) return "webp";
        if (path.endsWith(".gif")) return "gif";
        if (path.endsWith(".avif")) return "avif";
        if (path.endsWith(".bmp")) return "bmp";
        return "jpg";
    }

    public static String guessImageFileName(String url, String rawMime, int fallbackIndex) {
        String ext = guessImageExtension(url, rawMime);
        String path = cleanPath(url);
        int slash = path.lastIndexOf('/');
        String leaf = slash >= 0 ? path.substring(slash + 1) : "";
        int dot = leaf.lastIndexOf('.');
        String base = dot > 0 ? leaf.substring(0, dot) : leaf;
        String sanitized = UrlPolicy.downloadName(base.isEmpty() ? "image" : base);
        int sdot = sanitized.lastIndexOf('.');
        if (sdot > 0) {
            String existing = sanitized.substring(sdot + 1).toLowerCase(Locale.ROOT);
            if (existing.matches("jpg|jpeg|png|gif|webp|avif|bmp")) {
                sanitized = sanitized.substring(0, sdot);
            }
        }
        if (sanitized.isEmpty() || sanitized.equals("download") || sanitized.equals("image")) {
            sanitized = fallbackIndex > 0 ? "image_" + fallbackIndex : "image";
        }
        if (sanitized.length() > 60) sanitized = sanitized.substring(0, 60);
        return sanitized + "." + ext;
    }

    public static int computeSampleSize(int width, int height, int targetPx) {
        if (width <= 0 || height <= 0 || targetPx <= 0) return 1;
        int sample = 1;
        while ((width / (sample * 2)) >= targetPx && (height / (sample * 2)) >= targetPx) {
            sample *= 2;
        }
        return sample;
    }

    public static String originOf(String url) {
        if (!UrlPolicy.https(url)) return null;
        try {
            URI u = new URI(UrlPolicy.normalizeIdnHost(url));
            String host = u.getHost();
            if (host == null || host.isEmpty()) return null;
            int port = u.getPort();
            return port > 0 && port != 443 ? "https://" + host + ":" + port : "https://" + host;
        } catch (Exception e) {
            return null;
        }
    }

    public static String resolveHttps(String baseUrl, String ref) {
        if (ref == null || ref.trim().isEmpty()) return null;
        try {
            String resolved = new URI(baseUrl).resolve(ref.trim()).toString();
            return UrlPolicy.https(resolved) ? resolved : null;
        } catch (Exception e) {
            return null;
        }
    }

    public static HlsPlaylist parseHlsPlaylist(String baseUrl, String text) {
        if (text == null || !UrlPolicy.https(baseUrl)) {
            return new HlsPlaylist(false, false, false, false, false, false,
                    new ArrayList<>(), null, new ArrayList<>());
        }
        String[] lines = text.split("\\r?\\n");
        boolean encrypted = false;
        boolean separateAudio = false;
        boolean hasEndList = false;
        boolean isVod = false;
        boolean byteRange = false;
        boolean truncated = false;
        boolean hasInvalidSegment = false;
        boolean expectVariant = false;
        int pendingBw = 0;
        String pendingRes = "";
        boolean expectSegment = false;
        String initUrl = null;
        List<HlsVariant> variants = new ArrayList<>();
        List<String> segments = new ArrayList<>();

        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXT-X-KEY:") || line.startsWith("#EXT-X-SESSION-KEY:")) {
                Matcher m = KEY_METHOD.matcher(line);
                if (m.find() && !m.group(1).equalsIgnoreCase("NONE")) {
                    encrypted = true;
                }
                continue;
            }
            if (line.startsWith("#EXT-X-BYTERANGE:")) {
                byteRange = true;
                continue;
            }
            if (line.startsWith("#EXT-X-MEDIA:")) {
                String upper = line.toUpperCase(Locale.ROOT);
                if (upper.contains("TYPE=AUDIO") && upper.contains("URI=\"")) {
                    separateAudio = true;
                }
                continue;
            }
            if (line.equals("#EXT-X-ENDLIST")) {
                hasEndList = true;
                continue;
            }
            if (line.equalsIgnoreCase("#EXT-X-PLAYLIST-TYPE:VOD")) {
                isVod = true;
                continue;
            }
            if (line.startsWith("#EXT-X-MAP:")) {
                if (line.toUpperCase(Locale.ROOT).contains("BYTERANGE=")) {
                    byteRange = true;
                }
                Matcher m = URI_ATTR.matcher(line);
                if (m.find()) {
                    String resolvedInit = resolveHttps(baseUrl, m.group(1));
                    if (resolvedInit == null) hasInvalidSegment = true;
                    else initUrl = resolvedInit;
                }
                continue;
            }
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                expectVariant = true;
                Matcher bw = BANDWIDTH.matcher(line);
                pendingBw = bw.find() ? parseIntSafe(bw.group(1)) : 0;
                Matcher res = RESOLUTION.matcher(line);
                pendingRes = res.find() ? res.group(1) : "";
                continue;
            }
            if (line.startsWith("#EXTINF:")) {
                expectSegment = true;
                continue;
            }
            if (line.startsWith("#")) continue;

            String resolved = resolveHttps(baseUrl, line);
            if (expectVariant) {
                expectVariant = false;
                if (resolved != null) {
                    variants.add(new HlsVariant(resolved, pendingBw, pendingRes));
                }
                pendingBw = 0;
                pendingRes = "";
            } else if (expectSegment) {
                expectSegment = false;
                if (resolved == null) {
                    hasInvalidSegment = true;
                } else if (segments.size() >= MAX_HLS_SEGMENTS) {
                    truncated = true;
                } else {
                    segments.add(resolved);
                }
            }
        }
        variants.sort(Comparator.comparingInt((HlsVariant v) -> v.bandwidth).reversed());
        boolean live = variants.isEmpty() && !segments.isEmpty() && !hasEndList && !isVod;
        return new HlsPlaylist(encrypted, separateAudio, live, byteRange, truncated,
                hasInvalidSegment, variants, initUrl, segments);
    }

    private static int parseIntSafe(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
