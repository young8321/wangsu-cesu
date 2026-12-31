# Speed Test （网速测速）

[中文](README.md)

A lightweight network speed test with an Android app and a web version. It measures your current connection (Wi-Fi or mobile data) against public test nodes — no relay server in between.

> Turn off any proxy/VPN to measure your local connection; otherwise you are measuring the proxy path. A test consumes data: roughly 10 s of download and 8 s of upload, possibly a few hundred MB on fast links. Mind your mobile data cap.

## Features

- **Latency / jitter / download / upload**: ring gauge with a smoothly animated readout; speed curve drawn per phase (blue for download, orange for upload, both shown when done)
- **Plain-language verdict**: what the result means for gaming, 4K video, and sending large files
- **Carrier latency （三网延迟）**: HTTPS round-trip latency to the official sites of China Telecom (189.cn), China Unicom (10010.com), and China Mobile (10086.cn), with jitter, minimum, and a fastest/slowest comparison. This is not ICMP ping, and the sites are CDN-backed — read it as a relative comparison
- **History**: every test is saved locally (SQLite, never uploaded) with stats (count, average/peak download), trend chart, node, and carrier results; shareable and deletable
- **Liquid-glass dock**: floating capsule navigation (Test / Tools / History) with swipe-to-switch, a stretchy follow-the-finger slider, and press-to-expand / release-to-shrink elasticity
- **Follows system theme**: the whole app, dock included, follows system dark/light mode
- **Sharing**: share the result as text or an image after a test

## Test nodes

12 public download nodes. Auto mode short-tests candidate throughput first and runs the full test on the fastest; manual selection is also available:

| Group | Nodes |
| --- | --- |
| China | Huawei Cloud mirror, Tsinghua mirror (Beijing), Nanjing University mirror, Volcengine mirror, npmmirror (Alibaba) |
| Overseas | Cloudflare, Vultr Singapore/Tokyo/Seoul, Hetzner Singapore, OVH Singapore, unpkg |

Downloads use large files from mirrors (HTTPS + Range segments, multiple parallel connections).

**Upload note**: there is no public upload endpoint in mainland China, so upload always goes to Cloudflare (overseas) and reads conservatively; the UI labels this.

## Android app

- Package `com.yang.speedtest`, minSdk 26 (Android 8.0+), targetSdk 34
- Permissions: only `INTERNET` and `ACCESS_NETWORK_STATE`
- Grab the APK from this repo's Releases; installing over an older version keeps your history

### Install

1. Download the latest APK from Releases
2. Open it on your phone and allow "install unknown apps" if prompted
3. Tap the center button to start

### Build from source

No Gradle — a manual pipeline (aapt2 + kotlinc + d8 + apksigner):

```bash
cd android
./build-apk.sh
```

Requires JDK 17, Android SDK (build-tools 34.0.0, platforms/android-34), and kotlinc. Override paths with `JAVA_HOME`, `ANDROID_SDK`, `KOTLINC_HOME`.

Signing needs your own keystore: put `speedtest-release.keystore` in `android/` and create `keystore.properties` from `keystore.properties.example`. Both are git-ignored and not in this repo. Without signing material the script produces an unsigned APK.

## Web version

The web version is an online Space of the same name (Bento style, with carrier latency, history, trends, and a share card). Its source is not in this repo; see the `web/` folder. If a GitHub Pages version goes up, the link will be added here.

## Notes

- Results are affected by node rate limits and peak-hour congestion; treat them as a relative reference, not your contracted bandwidth
- Carrier latency is HTTPS round-trip to the carriers' website edges, not backbone latency
