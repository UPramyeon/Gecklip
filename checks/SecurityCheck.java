package io.gecklip.browser;
final class SecurityCheck {
    public static void main(String[] args) {
        assert UrlPolicy.https("https://example.com:443/x?q=ok");
        assert UrlPolicy.https("https://example.com/한글");
        assert UrlPolicy.https("https://한글.kr/");
        assert UrlPolicy.https("https://[::1]/");
        for (String s : new String[]{null, "http://example.com", "https://example.com:99999/",
                "file:///page", "data:text/html,x", "javascript:void(0)", "https:///path",
                "https://user:secret@example.com", "https://a\\@b.test", "https://a\nb",
                "https://a%40b.example", "https://a:0/"}) assert !UrlPolicy.https(s) : s;
        for (String q : new String[]{"?code=123", "?%63ode=x", "?user=1&Access_TOKEN=a",
                "?key=1", "?state=2", "?X-Amz-Signature=test", "#access_token=a", "?password=x"})
            assert !UrlPolicy.retain("https://example.com/" + q) : q;
        assert UrlPolicy.retain("https://example.com/watch?v=11");
        assert UrlPolicy.mediaName("x.apk") == null;
        assert UrlPolicy.mediaName("x.mp4.html") == null;
        assert !UrlPolicy.mediaName("../media.mp4").contains("/");
        assert UrlPolicy.mediaName("영상.mp4").equals("영상.mp4");
        assert UrlPolicy.downloadName("../../report.pdf").equals("report.pdf");
        assert UrlPolicy.downloadName("문서 (최종).zip").equals("문서__최종_.zip");
        assert UrlPolicy.downloadName(".hidden").equals("hidden");
        assert UrlPolicy.downloadName("   ").equals("download.bin");
        assert UrlPolicy.isExecutableDownload("app.apk");
        assert !UrlPolicy.isExecutableDownload("report.pdf");
        assert UrlPolicy.externalScheme("tel:01012345678");
        assert UrlPolicy.externalScheme("mailto:test@example.com");
        assert UrlPolicy.externalScheme("intent://pay#Intent;scheme=kakaotalk;end");
        for (String bad : new String[]{null, "", "http://example.com", "https://example.com",
                "javascript:alert(1)", "file:///etc/passwd", "data:text/html,hi", "content://a/b", "tel:123\n456"})
            assert !UrlPolicy.externalScheme(bad) : bad;
        assert UrlPolicy.allowedSubframe("https://accounts.google.com/o/oauth2/iframe");
        assert UrlPolicy.allowedSubframe("about:blank");
        assert UrlPolicy.allowedSubframe("about:srcdoc");
        assert UrlPolicy.allowedSubframe("blob:https://example.com/123");
        assert UrlPolicy.allowedSubframe("data:text/html,ok");
        for (String badSub : new String[]{null, "", "http://example.com/ad", "file:///etc/hosts",
                "content://media/1", "intent://x#Intent;end", "javascript:alert(1)"})
            assert !UrlPolicy.allowedSubframe(badSub) : badSub;
        assert UrlPolicy.safeExternalDataScheme(null);
        assert UrlPolicy.safeExternalDataScheme("kakaotalk");
        assert UrlPolicy.safeExternalDataScheme("https");
        for (String badScheme : new String[]{"file", "content", "android-app", "javascript", "data", "http"})
            assert !UrlPolicy.safeExternalDataScheme(badScheme) : badScheme;
        System.out.println("URL, retention and media checks passed");
    }
}
