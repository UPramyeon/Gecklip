<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_mark.webp" alt="Gecklip" width="84" />
</p>

<h1 align="center">Gecklip</h1>

<p align="center">
  Privacy-focused Android browser powered by <strong>GeckoView</strong>, with built-in media saving and HTTPS bypass.
</p>

<p align="center">
  <a href="README.md">English</a> · <a href="README.ko.md">한국어</a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(ARM64)-3DDC84?logo=android&logoColor=white" alt="Android 8.0+ ARM64" />
  <img src="https://img.shields.io/badge/Engine-GeckoView%20162-FF7139?logo=firefox&logoColor=white" alt="GeckoView 162" />
  <img src="https://img.shields.io/badge/License-MIT-blue" alt="MIT License" />
</p>

<p align="center">
  <a href="https://github.com/UPramyeon/Gecklip/releases">
    <img src="https://img.shields.io/badge/Download%20APK-GitHub%20Releases-2EA44F?style=for-the-badge&logo=android&logoColor=white" alt="Download APK from GitHub Releases" />
  </a>
</p>

> Personal open-source project. For banking, payments, or other high-sensitivity accounts, use a primary browser that receives regular security updates.

<p align="center">
  <img src="docs/screenshots/home.webp" alt="Gecklip start page" width="240" />
  &nbsp;
  <img src="docs/screenshots/media.webp" alt="Detected images sheet" width="240" />
  &nbsp;
  <img src="docs/screenshots/settings.webp" alt="Settings sheet" width="240" />
</p>

## Features

- **Media Detection & Download** — Detects playing videos (including direct streams and unencrypted HLS `.m3u8` with quality selection) and page images (with thumbnail previews and batch save). Downloads run through GeckoView with browser cookies, `Referer`, and HTTPS bypass applied. *(DRM-protected or encrypted streaming services such as YouTube, Netflix, and other OTT platforms, as well as live streams, DASH `.mpd`, and `blob:` URLs, are not supported.)*
- **HTTPS-Only & Built-in Bypass** — Enforces HTTPS-Only mode across all tabs. Optionally enable **Secure DNS (DoH + ECH)** or a local **SNI packet-splitting** proxy (authenticated loopback SOCKS5, no TLS termination / MITM).
- **Privacy & Security** — Third-party cookie isolation, Gecko tracking and phishing protection, built-in offline ad filter, `FLAG_SECURE` screen protection in private tabs, and Android Keystore (AES-256-GCM) encryption for local browser data.

## Download

Grab the latest signed `Gecklip.apk` (`io.gecklip.browser`, ARM64) from [Releases](https://github.com/UPramyeon/Gecklip/releases).

## Build

Requires **JDK 17+** and **Android SDK** (Platform 37.2, Build Tools 37.0.0).

```sh
sh gradlew :app:testDebugUnitTest :app:assembleDebug
```

## License

- App source code: [MIT License](LICENSE)
- Bundled engine: Mozilla GeckoView ([MPL 2.0](https://www.mozilla.org/MPL/2.0/), unmodified)
