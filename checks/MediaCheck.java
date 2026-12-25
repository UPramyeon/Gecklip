package io.gecklip.browser;

final class MediaCheck {
    public static void main(String[] args) {
        assert MediaRules.isHlsMime("application/vnd.apple.mpegurl; charset=utf-8");
        assert MediaRules.isHlsMime("application/x-mpegurl");
        assert !MediaRules.isHlsMime("video/mp4");

        assert MediaRules.isHlsUrl("https://cdn.example.com/index.m3u8?exp=1");
        assert MediaRules.isDirectVideoPath("https://cdn.example.com/movie.mp4?id=9");
        assert MediaRules.isDashUrl("https://cdn.example.com/stream.mpd");

        assert "mp4".equals(MediaRules.guessExtension("https://cdn.example.com/stream?id=123", "video/mp4"));
        assert "webm".equals(MediaRules.guessExtension("https://cdn.example.com/stream", "video/webm"));
        assert "ts".equals(MediaRules.guessExtension("https://cdn.example.com/master.m3u8", "text/plain"));
        assert "예시_영상.mp4".equals(MediaRules.buildFileName("예시 영상", "https://cdn.example.com/a", "mp4"));
        assert "clip.ts".equals(MediaRules.buildFileName("", "https://cdn.example.com/clip.m3u8?x=1", "ts"));
        assert "https://example.com:8443".equals(MediaRules.originOf("https://example.com:8443/watch?v=1"));
        assert "https://example.com".equals(MediaRules.originOf("https://example.com/watch"));
        assert "https://xn--bj0bj06e.kr".equals(MediaRules.originOf("https://한글.kr/watch"));
        assert "webp".equals(MediaRules.guessImageExtension("https://cdn.example.com/p?id=1", "image/webp"));
        assert "png".equals(MediaRules.guessImageExtension("https://cdn.example.com/a.png?x=1", "application/octet-stream"));
        assert "strip_01.webp".equals(MediaRules.guessImageFileName("https://cdn.example.com/strip_01.webp?sig=1", "image/webp", 1));
        assert "image_3.jpg".equals(MediaRules.guessImageFileName("https://cdn.example.com/image?id=9", "image/jpeg", 3));
        assert MediaRules.computeSampleSize(1024, 1024, 128) == 8;
        assert MediaRules.computeSampleSize(800, 120, 128) == 1;
        assert MediaRules.computeSampleSize(500, 500, 128) == 2;
        assert MediaRules.computeSampleSize(0, 500, 128) == 1;

        // Master playlist with separate audio track, sorted by bandwidth desc
        String master = "#EXTM3U\n"
                + "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aud\",NAME=\"ko\",URI=\"audio/index.m3u8\"\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360\n"
                + "low/index.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=3500000,RESOLUTION=1920x1080\n"
                + "https://cdn.example.com/high/index.m3u8\n";
        MediaRules.HlsPlaylist mp = MediaRules.parseHlsPlaylist("https://example.com/video/master.m3u8", master);
        assert mp.isMaster() && !mp.encrypted && mp.separateAudio && !mp.live && mp.variants.size() == 2;
        assert "1920x1080".equals(mp.variants.get(0).resolution);
        assert "https://example.com/video/low/index.m3u8".equals(mp.variants.get(1).url);

        // VOD media playlist with fMP4 init segment flags non-HTTPS segments instead of silently dropping them
        String media = "#EXTM3U\n"
                + "#EXT-X-MAP:URI=\"init.mp4\"\n"
                + "#EXTINF:4.0,\n"
                + "seg1.m4s\n"
                + "#EXTINF:4.0,\n"
                + "http://insecure.example.com/seg2.m4s\n"
                + "#EXTINF:4.0,\n"
                + "https://cdn.example.com/seg3.m4s\n"
                + "#EXT-X-ENDLIST\n";
        MediaRules.HlsPlaylist pl = MediaRules.parseHlsPlaylist("https://example.com/video/high/index.m3u8", media);
        assert !pl.isMaster() && !pl.encrypted && !pl.live && !pl.byteRange && !pl.truncated;
        assert pl.hasInvalidSegment;
        assert "https://example.com/video/high/init.mp4".equals(pl.initSegmentUrl);
        assert pl.segments.size() == 2;
        assert "https://example.com/video/high/seg1.m4s".equals(pl.segments.get(0));
        assert "https://cdn.example.com/seg3.m4s".equals(pl.segments.get(1));

        // Clean HTTPS VOD playlist has no invalid/truncated/byteRange flags
        String cleanVod = "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:4.0,\nseg1.m4s\n#EXT-X-ENDLIST\n";
        MediaRules.HlsPlaylist clean = MediaRules.parseHlsPlaylist("https://example.com/v/index.m3u8", cleanVod);
        assert !clean.hasInvalidSegment && !clean.truncated && !clean.byteRange && clean.segments.size() == 1;

        // Byte-range HLS playlists (segment tag or map attribute) are flagged
        String brSeg = "#EXTM3U\n#EXTINF:4.0,\n#EXT-X-BYTERANGE:100@0\nseg.ts\n#EXT-X-ENDLIST\n";
        assert MediaRules.parseHlsPlaylist("https://example.com/br.m3u8", brSeg).byteRange;
        String brMap = "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\",BYTERANGE=\"512@0\"\n#EXTINF:4.0,\nseg.m4s\n#EXT-X-ENDLIST\n";
        assert MediaRules.parseHlsPlaylist("https://example.com/brmap.m3u8", brMap).byteRange;

        // Over-limit (> MAX_HLS_SEGMENTS) playlist is flagged as truncated
        StringBuilder huge = new StringBuilder("#EXTM3U\n");
        for (int i = 0; i <= MediaRules.MAX_HLS_SEGMENTS; i++) {
            huge.append("#EXTINF:4.0,\nseg").append(i).append(".ts\n");
        }
        huge.append("#EXT-X-ENDLIST\n");
        MediaRules.HlsPlaylist over = MediaRules.parseHlsPlaylist("https://example.com/long.m3u8", huge.toString());
        assert over.truncated && over.segments.size() == MediaRules.MAX_HLS_SEGMENTS;

        // Non-media responses (e.g. expired link returning login HTML) are rejected
        assert MediaRules.isRejectedMediaMime("text/html; charset=utf-8");
        assert MediaRules.isRejectedMediaMime("application/json");
        assert !MediaRules.isRejectedMediaMime("video/mp4");
        assert !MediaRules.isRejectedMediaMime("application/octet-stream");

        // Live playlist (no #EXT-X-ENDLIST and not VOD)
        String livePl = "#EXTM3U\n#EXTINF:4.0,\nseg1.ts\n#EXTINF:4.0,\nseg2.ts\n";
        assert MediaRules.parseHlsPlaylist("https://example.com/live.m3u8", livePl).live;
        String vodPl = "#EXTM3U\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:4.0,\nseg1.ts\n";
        assert !MediaRules.parseHlsPlaylist("https://example.com/vod.m3u8", vodPl).live;

        // Encrypted playlist detection
        String enc = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n#EXTINF:4.0,\nseg1.ts\n#EXT-X-ENDLIST\n";
        assert MediaRules.parseHlsPlaylist("https://example.com/enc.m3u8", enc).encrypted;
        String clear = "#EXTM3U\n#EXT-X-KEY:METHOD=NONE\n#EXTINF:4.0,\nseg1.ts\n#EXT-X-ENDLIST\n";
        assert !MediaRules.parseHlsPlaylist("https://example.com/clear.m3u8", clear).encrypted;

        System.out.println("Media rules and HLS parser checks passed");
    }
}
