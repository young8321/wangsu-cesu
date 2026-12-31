# 网速测速

[English](README.en.md)

一个轻量的网速测速工具，有安卓 App 和网页版两个版本。测的是你当前网络（WiFi 或移动数据）到测速节点的真实速度，不经过任何自建服务器中转。

> 测本地真实网速时请关掉代理/VPN，否则测的是代理那条路。测速会消耗流量，下载约 10 秒、上传约 8 秒，流量大时可能用掉几百 MB，移动数据下请留意。

## 功能

- **延迟 / 抖动 / 下载 / 上传**：圆环仪表盘实时显示，大数字平滑跳数，速度曲线分阶段绘制（下载蓝线、上传橙线，测完双线一起显示）
- **一句话结论**：测完给出场景化评价（打游戏、看 4K、发大文件分别怎么样）
- **三网延迟**：分别测到电信（189.cn）、联通（10010.com）、移动（10086.cn）官网的 HTTPS 往返延迟，带抖动、最低值和谁快谁慢的结论。注意这不是 ICMP ping，官网多走 CDN，看相对快慢即可
- **历史记录**：每次测速自动保存（本地 SQLite，不上传），含统计（次数、平均/最高下载）、趋势图、节点和三网结果，可分享、删除
- **液态玻璃 dock**：底部悬浮胶囊导航（测速 / 工具 / 历史记录），支持手指滑动切换、滑块跟手拉伸、按下扩大松手回缩
- **跟随系统深浅色**：全 App（含 dock）跟随系统深色/浅色模式
- **分享**：测完可分享结果文字或图片

## 测速节点

下载节点池共 12 个公开节点，自动模式先短测候选节点吞吐、选最快的正式测，也可以手动指定：

| 类别 | 节点 |
| --- | --- |
| 国内 | 华为云镜像、清华镜像（北京）、南大镜像（南京）、火山引擎镜像、npmmirror（阿里） |
| 海外 | Cloudflare、Vultr 新加坡/东京/首尔、Hetzner 新加坡、OVH 新加坡、unpkg |

下载用镜像站的大文件（HTTPS + Range 分段、多连接并发）。

**上传说明**：国内没有公开的上传测速端点，上传固定走境外节点 Cloudflare，结果偏保守，界面上有标注。

## 安卓 App

- 包名 `com.yang.speedtest`，minSdk 26（Android 8.0+），targetSdk 34
- 权限只有 `INTERNET` 和 `ACCESS_NETWORK_STATE`
- APK 在本仓库的 Releases 里下载，覆盖安装保留历史记录

### 安装

1. 从 Releases 下载最新 APK
2. 手机上打开安装，系统提示时允许「安装未知来源应用」
3. 打开后点中央按钮开始测速

### 从源码构建

不用 Gradle，手工流水线（aapt2 + kotlinc + d8 + apksigner）：

```bash
cd android
./build-apk.sh
```

前置：JDK 17、Android SDK（build-tools 34.0.0、platforms/android-34）、kotlinc。路径可用环境变量覆盖：`JAVA_HOME`、`ANDROID_SDK`、`KOTLINC_HOME`。

签名需要自备 keystore：把 `speedtest-release.keystore` 放到 `android/` 目录，并按 `keystore.properties.example` 写一份 `keystore.properties`。两者都已被 `.gitignore` 排除，不在仓库里。没有签名材料时脚本只产出未签名包。

## 网页版

网页版是同名的在线 Space（Bento 风格，含三网延迟、历史、趋势、分享卡），源码不在本仓库，见 `web/` 目录说明。后续如开 GitHub Pages 会在这里更新链接。

## 说明

- 测速数值受节点限流、时段拥堵影响，是相对参考，不等于运营商签约带宽
- 三网延迟测的是到官网边缘的 HTTPS 往返，不是运营商骨干延迟
