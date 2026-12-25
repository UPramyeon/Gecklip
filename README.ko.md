<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_mark.webp" alt="Gecklip" width="84" />
</p>

<h1 align="center">Gecklip</h1>

<p align="center">
  미디어 저장과 HTTPS 우회를 내장한 <strong>GeckoView</strong> 기반 Android 프라이버시 브라우저입니다.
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
    <img src="https://img.shields.io/badge/Download%20APK-GitHub%20Releases-2EA44F?style=for-the-badge&logo=android&logoColor=white" alt="GitHub Releases에서 APK 다운로드" />
  </a>
</p>

> 개인 오픈소스 프로젝트입니다. 결제·금융 등 민감한 작업에는 정기 보안 업데이트를 제공하는 주 브라우저 사용을 권장합니다.

<p align="center">
  <img src="docs/screenshots/home.webp" alt="Gecklip 시작 화면" width="240" />
  &nbsp;
  <img src="docs/screenshots/media.webp" alt="감지된 이미지 저장 시트" width="240" />
  &nbsp;
  <img src="docs/screenshots/settings.webp" alt="설정 시트" width="240" />
</p>

## 주요 기능

- **미디어 감지 & 저장** — 재생 중인 일반 영상, 비암호화 HLS(`.m3u8`, 화질 선택 지원), 페이지 이미지(썸네일 미리보기·일괄 저장)를 감지해 저장합니다. `GeckoWebExecutor`를 통해 브라우저 쿠키·`Referer`·HTTPS 우회가 적용된 상태로 다운로드합니다. *(YouTube·Netflix·OTT 등 DRM/암호화 보호 영상, 실시간 라이브, DASH `.mpd`, `blob:` 스트림은 지원하지 않습니다.)*
- **HTTPS 전용 & 내장 우회** — 모든 탭에 HTTPS 전용 모드를 적용합니다. 설정에서 **보안 DNS(DoH + ECH)** 또는 **로컬 SNI 패킷 분할**(인증 루프백 SOCKS5 프록시, TLS 비종단/MITM 없음)을 선택할 수 있습니다.
- **프라이버시 & 보안** — 서드파티 쿠키 격리, Gecko 추적·피싱 방지, 내장 오프라인 광고 필터, 시크릿 탭 캡처 보호(`FLAG_SECURE`), Android Keystore(AES-256-GCM) 로컬 저장소 암호화를 적용했습니다.

## 다운로드

[Releases](https://github.com/UPramyeon/Gecklip/releases)에서 최신 서명 `Gecklip.apk`(`io.gecklip.browser`, ARM64)를 내려받을 수 있습니다.

## 빌드

**JDK 17+** 및 **Android SDK** (Platform 37.2, Build Tools 37.0.0)가 필요합니다.

```sh
sh gradlew :app:testDebugUnitTest :app:assembleDebug
```

## 라이선스

- 앱 소스 코드: [MIT License](LICENSE)
- 내장 엔진: Mozilla GeckoView ([MPL 2.0](https://www.mozilla.org/MPL/2.0/), 변경 없이 사용)
