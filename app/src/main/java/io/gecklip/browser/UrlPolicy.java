package io.gecklip.browser;

import java.net.IDN;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

final class UrlPolicy {
    private static final Pattern TOKEN = Pattern.compile(
        "(?i)(?:[?&;]|^)(?:code|state|ticket|key|api[_-]?key|auth|password|passwd|sso|jwt|signature|sig|session(?:id)?|[^&=]*token[^&=]*|x-amz-[^&=]+|samlresponse)=");
    static boolean https(String value) {
        if (value == null || !value.regionMatches(true, 0, "https://", 0, 8)) return false;
        try {
            URI u = new URI(normalizeIdnHost(value));
            return u.getHost() != null && u.getRawUserInfo() == null && u.getPort() <= 65535
                && u.getPort() != 0 && !u.getRawAuthority().endsWith(":");
        } catch (Exception e) { return false; }
    }
    static String normalizeIdnHost(String value) {
        int end = value.length();
        for (int i = 8; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '/' || c == '?' || c == '#') { end = i; break; }
        }
        String authority = value.substring(8, end);
        boolean nonAscii = false;
        for (int i = 0; i < authority.length(); i++) {
            if (authority.charAt(i) > 127) { nonAscii = true; break; }
        }
        if (!nonAscii || authority.indexOf('@') >= 0 || authority.indexOf('\\') >= 0 || authority.startsWith("[")) {
            return value;
        }
        int colon = authority.lastIndexOf(':');
        String host = colon >= 0 ? authority.substring(0, colon) : authority;
        String port = colon >= 0 ? authority.substring(colon) : "";
        String asciiHost = IDN.toASCII(host, IDN.ALLOW_UNASSIGNED);
        return value.substring(0, 8) + asciiHost + port + value.substring(end);
    }
    static boolean retain(String value) {
        if (!https(value) || value.length() > 8192) return false;
        URI u = URI.create(value);
        String query = u.getQuery();
        return u.getRawFragment() == null && (query == null || !TOKEN.matcher(query).find());
    }
    static String mediaName(String raw) {
        String name = raw.replaceAll("[^a-zA-Z0-9가-힣._ -]", "_");
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot+1).toLowerCase(Locale.ROOT);
        if (!ext.matches("mp4|webm|mov|m4v|jpg|jpeg|png|gif|webp|avif|bmp")) return null;
        String base = name.substring(0, dot).replaceAll("[. ]+", "_");
        return (base.isEmpty() ? "media" : base.substring(0, Math.min(60, base.length()))) + "." + ext;
    }
    static String downloadName(String raw) {
        if (raw == null || raw.isBlank()) return "download.bin";
        String leaf = raw.replace('\\', '/');
        int slash = leaf.lastIndexOf('/');
        if (slash >= 0) leaf = leaf.substring(slash + 1);
        String clean = leaf.replaceAll("[^a-zA-Z0-9가-힣._ -]", "_").trim();
        while (clean.startsWith(".")) clean = clean.substring(1);
        if (clean.isEmpty()) return "download.bin";
        int dot = clean.lastIndexOf('.');
        if (dot > 0 && dot < clean.length() - 1) {
            String ext = clean.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (ext.matches("[a-z0-9]{1,10}")) {
                String base = clean.substring(0, dot).replaceAll("[. ]+", "_");
                if (base.isEmpty()) base = "download";
                return base.substring(0, Math.min(80, base.length())) + "." + ext;
            }
        }
        String base = clean.replaceAll("[. ]+", "_");
        return base.isEmpty() ? "download.bin" : base.substring(0, Math.min(80, base.length()));
    }
    static boolean isExecutableDownload(String fileName) {
        if (fileName == null) return false;
        int dot = fileName.lastIndexOf('.');
        if (dot < 0) return false;
        String ext = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        return ext.matches("apk|apks|xapk|aab|dex|so|sh|exe|msi|bat");
    }
    static boolean externalScheme(String value) {
        if (value == null || value.isEmpty() || value.length() > 4096) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == 0x7f) return false;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.startsWith("tel:") || lower.startsWith("mailto:")
            || lower.startsWith("sms:") || lower.startsWith("smsto:")
            || lower.startsWith("intent://");
    }
    static boolean allowedSubframe(String value) {
        if (value == null || value.isEmpty()) return false;
        if (https(value)) return true;
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.equals("about:blank") || lower.equals("about:srcdoc")
            || lower.startsWith("blob:") || lower.startsWith("data:");
    }
    static boolean safeExternalDataScheme(String scheme) {
        if (scheme == null || scheme.isEmpty()) return true;
        String lower = scheme.toLowerCase(Locale.ROOT);
        return !lower.equals("file") && !lower.equals("content")
            && !lower.equals("android-app") && !lower.equals("javascript")
            && !lower.equals("data") && !lower.equals("http");
    }
}
