# 飞牛音乐车机版

面向 Android 车机的飞牛音乐客户端。连接 NAS 上的飞牛音乐服务后，可在车机上浏览曲库、播放音乐和查看同步歌词。界面使用原生 Android View 和 XML，横屏采用左侧曲库、右侧播放器布局。

**当前版本 0.4.4** · **最低支持 Android 4.4（API 19）** · **ARM 32 位及 64 位**

![深色模式横屏首页预览](docs/home-dark.png)

*预览使用示例歌曲和占位封面。*

## 功能

- **曲库浏览**：按歌曲、歌手、专辑和歌单浏览，支持搜索、收藏和本机最近播放。
- **播放与歌词**：支持后台播放、播放队列、顺序播放、随机播放、单曲循环和同步歌词。横屏下点按封面进入沉浸式播放，点按队列可在右侧查看曲目。
- **车机界面**：支持深色、浅色和跟随系统主题，可在设置中切换亮绿色音符和车机白色线框图标。
- **桌面小组件**：显示歌名和当前歌词，支持上一首、播放／暂停和下一首。车机桌面需支持添加第三方 Android 小组件。
- **播放缓存**：可在设置中开启，已完整缓存的曲目可在 NAS 暂不可达时播放。

## 连接 NAS

1. 确认 NAS 上的飞牛音乐服务已运行，车机能够访问该服务。
2. 安装 APK，打开飞牛音乐车机版。
3. 选择 HTTP 或 HTTPS，填写车机可访问的 NAS 地址和端口，例如 `192.168.1.10:5666`，再用飞牛账号登录。

## HTTPS 播放与排查

恢复登录时，应用直接读取曲库首页验证会话。飞牛 HTTPS 音频与曲库共用连接池，服务器允许时可复用连接。音频到达后立即转发给系统播放器，实际起播时间还取决于网络、音频格式和车机缓冲策略。

开启播放缓存后，应用会异步保存从头连续读取、长度已知的完整音频。拖动产生的局部响应、磁盘写入过慢或空间不足时，可能无法生成离线缓存。断流时，只有服务器提供强 ETag 并正确响应 Range，才会尝试从断点续传一次。

排查起播延迟可使用 `adb logcat -s FnMusicNetwork FnMusicPlayback`。查看连接复用（`pooled`）、TLS、响应头、首个音频字节（`first-byte`）、播放器准备完成（`open-to-prepared`）和首次进度变化（`ready-to-progress`）。首次进度由定时采样获得，并非精确出声时间。

## 构建与验证

需要 JDK 17 和 Android SDK Platform 35。项目使用 Gradle Wrapper。

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest lintDebug
```

Windows 上将 `./gradlew` 换为 `gradlew.bat`。

调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。最低 Android 版本、应用版本和目标架构在 [app/build.gradle](app/build.gradle) 中配置。

更多旧版车机兼容性背景见 [Android 4.4.3 兼容性调研](docs/android-4.4.3-research.md)。
