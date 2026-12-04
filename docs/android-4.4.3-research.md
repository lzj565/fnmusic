# 飞牛音乐 Android 4.4.3 车机版可行性调研

建议用 Java 和 Android 原生视图独立实现，最低版本为 Android 4.4.3 所在的 API 19。首版包含账号登录、全部歌曲和歌单、上一曲／播放暂停／下一曲、后台播放，以及逐行同步歌词。优先在可信私网通过 HTTP 直连 NAS，由系统 MediaPlayer 播放。首版能否采用纯直连，取决于目标 NAS 的鉴权、音频响应和目标车机的解码表现。

## 目标车机

| 项目 | 车机信息 |
| --- | --- |
| Android 版本 | Android 4.4.3（KitKat，API 19） |
| 内核版本 | `3.10.53+` |
| 内核编译时间 | `2020-10-20 20:10:05 CST` |
| 基带版本 | 未知 |

内核编译时间用于记录当前车机环境。音频解码、HTTP 流播放和休眠唤醒表现以这台车机的实测为准。

### 第一版真车界面

![第一版飞牛音乐车机界面，左侧为歌曲列表，右侧为歌词、进度与播放控制](images/car-ui-v1.png)

车机已打开 App 的横屏双栏界面。「全部歌曲」列表有数据，已选中 Nightwish 的《The Siren - Edit》。右侧显示歌曲名、歌手、一行歌词和播放进度 0:13 / 3:47，主控显示「播放」。照片可作为 App 已启动、曲库已加载且播放位置已到 13 秒的记录。实际音频输出、拖动、后台播放和导航音频焦点仍需实测。

照片未显示系统设置或 App 的「设备信息」页。CPU、ABI、NEON、内存、屏幕分辨率和密度仍待补录。

### 设备信息页

首版在设置中提供「设备信息」页，方便收集真车环境和排查播放问题。

| 类别 | 显示字段 |
| --- | --- |
| 设备与系统 | 厂商、型号、Android 版本、API 级别、系统构建号、内核版本 |
| CPU 与架构 | CPU 型号（系统可读时）、可用核心数、主 ABI 和备用 ABI、ARM NEON 支持状态 |
| 运行环境 | 总内存、可用内存、屏幕分辨率和密度、应用版本 |

兼容 API 19 的设备信息接口。主 ABI 和备用 ABI 使用旧版 Android 提供的字段，NEON 可在系统允许读取时根据 CPU 特性判断。读取失败或字段缺失时显示「未知」，尤其不要根据 ABI 推断 NEON。页面提供「复制设备信息」，只包含上表字段，便于贴到问题记录里。验收时在目标车机打开页面，核对 API 19、实际 ABI 与 NEON 状态，再检查复制结果。

## 飞牛音乐接口

FeiNiuMusic 是 Flutter 客户端。原生版可参考其协议和数据模型。上游的 `auth_service.dart`、`api_client.dart` 和 `api_models.dart` 分别用于核对登录流程、请求构造和返回字段。实现时应记录参考提交与 NAS 音乐服务版本，采用独立实现。若要复制上游源码或资产，先核对相应许可。 [FeiNiuMusic 服务源码](https://github.com/kuilei0926/FeiNiuMusic/tree/main/lib/app/services/feiniu) · [上游开源协议说明](https://github.com/kuilei0926/FeiNiuMusic#开源协议)

以下端点相对于 `/music/api/v1`。请求参数大小写以目标版本为准。 [上游 API 客户端](https://github.com/kuilei0926/FeiNiuMusic/blob/main/lib/app/services/feiniu/api_client.dart) · [独立客户端协议记录](https://github.com/seasonyuu/FnMusic/blob/main/api.md)

| 功能 | 请求 | 首版处理 |
| --- | --- | --- |
| 登录和会话检查 | `POST /user/password-login`、`GET /user/me` | 核对密码摘要、设备 ID、签名要求及业务码。从登录响应读取 `data.userToken`，按协议构造 `music-token` Cookie。冷启动用受保护接口检查会话。 |
| 全部歌曲 | `GET /track/list` | 分页加载，保留曲目 GUID、标题、歌手等播放所需字段。 |
| 歌单 | `GET /playlist/list`、`GET /track/playlist-detail/list` | 传入 `playlistGUID` 分页读取曲目。 |
| 专辑 | `GET /album/list`、`GET /track/album-detail/list` | 接口可作后续扩展。 |
| 音频 | `GET /track/stream?guid=…` | 确认流请求所需头、最终 URL、MIME 及 Range 行为。 |
| 歌词 | `GET /lyric/list?trackGUID=…` | 优先选取 `preferred` 指向的歌词，找不到时取第一项。 |

鉴权需要按端点确认。上游使用 `music-token` 处理资源鉴权，另有项目记录了 Web 登录及 JSON API 的 `authx` 签名。目标 NAS 应分别验证登录、列表、歌词、初始音频 GET 和后续 Range GET。若音频重连或拖动要求为每个请求重新签名，MediaPlayer 的固定请求头无法满足，需评估受控下载到缓存或经网关转发。登录成功需同时检查 HTTP 状态和业务码，会话失效后提示重新登录。 [上游 API 客户端](https://github.com/kuilei0926/FeiNiuMusic/blob/main/lib/app/services/feiniu/api_client.dart) · [鉴权和会话记录](https://github.com/seasonyuu/FnMusic/blob/main/api.md#5-authx-签名)

### 直连登录与调用顺序

1. 登录页接收音乐服务可访问的 NAS 地址、账号和密码。首版按私网直连设计，保留用户填写的端口，并从规范化的服务地址拼接一次 `/music/api/v1`。
2. 向 `POST /music/api/v1/user/password-login` 发送 JSON，其中 `username` 为账号，`password` 为原密码的 UTF-8 字节的 SHA-256 小写十六进制摘要，`deviceId` 为安装时生成并复用的 32 字符十六进制标识。上游直连登录方法未显式添加 `authx`，独立 Web 协议记录则要求签名。实现前在目标 NAS 上确认登录和受保护 JSON 端点各自的签名要求。
3. 仅在 HTTP 成功、业务 `code == 0` 且 `data.userToken` 非空时建立会话。将 token 与对应服务地址绑定，后续发出 `Cookie: music-token=<token>`。密码、摘要及 token 均不记录到日志。
4. 冷启动有 token 时，先调用 `GET /music/api/v1/user/me` 校验会话。进入主界面后读 `playlist/list`、`track/list?page=1&size=50`，打开歌单时按 `playlistGUID` 分页读曲目。确认会话失效才清 token 并要求重登，断网和超时保留会话供重试。
5. 点歌后，HTTP 客户端请求 `lyric/list?trackGUID=…`。将 `track/stream?guid=…` 的完整 URL 和所需认证头交给 MediaPlayer。播放器独立发起音频请求，验证其首次 GET 和拖动时的 Range GET 都能通过鉴权。退出登录时清除会话并停止旧会话的播放。

上游仓库与公开协议提供请求依据，目标 NAS 尚未实测。 [FeiNiuMusic 登录和列表源码](https://github.com/kuilei0926/FeiNiuMusic/blob/main/lib/app/services/feiniu/api_client.dart#L2922) · [FnMusic 协议记录](https://github.com/seasonyuu/FnMusic/blob/main/api.md)

## HTTP 和播放兼容性

- **网络。** 直连需要登录、接口和最终音频地址均可在车机所在网络访问。HTTP 上的密码摘要、签名和会话 Cookie 均应视作可被截获的凭据。使用可信局域网，或让支持加密组网的网关负责远端链路，并限制 NAS HTTP 端口的访问。手机能访问 NAS 仅能证明手机自身可达，热点下的车机要单独验证 DNS、路由和回程。API 19 无需 `usesCleartextTraffic`，该属性从 API 23 开始用于平台明文策略。高版本调试时根据目标版本和网络安全配置启用指定 NAS 的 HTTP。 [Android 明文流量策略](https://developer.android.com/guide/topics/manifest/application-element#usesCleartextTraffic)
- **原生直流。** 带头的 `MediaPlayer.setDataSource(Context, Uri, Map)` 从 API 14 可用。应用把网络地址和所需请求头交给播放器，并异步准备。播放器由系统媒体栈读取音频，应用 HTTP 客户端的 CookieJar、拦截器和 TLS 设置不会随之传入。对于跨源跳转，避免转发 NAS 凭据。上游记录了网盘歌曲可能 302 到 CDN，首版优先覆盖 NAS 本地曲库。验证快速切歌时旧的准备、错误和歌词回调不会覆盖当前曲目。 [MediaPlayer 参考](https://developer.android.com/reference/android/media/MediaPlayer) · [上游流地址解析](https://github.com/kuilei0926/FeiNiuMusic/blob/main/lib/app/services/feiniu/api_client.dart#L3194)
- **格式。** MP3 和 AAC-LC 是首版样本，AAC 分别验证 ADTS 和 M4A。Android 格式表列出 FLAC 解码支持，车机仍需实测裸 FLAC 的 16-bit / 44.1 kHz 和常见高规格样本，同时测试首播、拖动与切歌。FLAC 首版可加入兼容范围，最终声明以样本矩阵为准。少量不兼容曲目优先使用库内兼容版本或离线转换为 MP3。是否引入 NAS 实时转码取决于实际可用的输出格式与车机支持，首版可先省去 FFmpeg 和媒体插件。 [Android 支持的媒体格式](https://developer.android.com/media/platform/supported-formats)
- **故障定位。** 在目标路径验证 HTTP 200 的正常响应，以及请求 Range 时的 HTTP 206 和正确的 `Content-Range`。对比带头和不带头的状态，留意登录 HTML、401、302 到 HTTPS、MIME 异常和连接中断。播放器错误 `-1004` 代表 I/O 错误，结合服务端日志区分原因。若只能使用 HTTPS，先验证播放器自身兼容性，或用保留证书和主机名验证的客户端下载至私有缓存后本地播放。整曲缓存会增加首播等待与磁盘用量，本地代理还需处理 Range、取消和重试。 [MediaPlayer 错误常量](https://developer.android.com/reference/android/media/MediaPlayer#MEDIA_ERROR_IO) · [飞牛音频流记录](https://github.com/seasonyuu/FnMusic/blob/main/api.md#83-音频流)

## 歌词可以纳入首版

逐行 LRC 可由 Java 解析并用原生文本视图显示。以播放器的实际毫秒位置定位当前行，暂停时保持位置，拖动和切歌后立即重新定位。首版显示当前行及相邻行即可。支持常见时间戳、同文多时间戳及 offset，并用目标 NAS 样例验证。歌词为空、格式不支持或请求失败时，继续播放并清空上一首的歌词。逐字歌词、翻译、TTML 和歌词编辑可留待后续。车机横屏左侧放歌单和曲目，右侧固定大号播控，歌词保持简短并可收起。 [上游歌词选择逻辑](https://github.com/kuilei0926/FeiNiuMusic/blob/main/lib/app/services/feiniu/api_client.dart#L3860)

## 车机界面风格

推荐深色底、高对比文字和单一青绿色强调色。背景可用 `#111418`，面板用 `#1C2228`，正文用 `#F4F6F8`，辅助文字用 `#B0BAC4`，选中歌曲和主按钮用 `#64D8B7`。使用系统字体、纯色面板和细分隔线，方便在 API 19 上用原生视图实现。

| 页面 | 布局建议 |
| --- | --- |
| 主播放页 | 横屏左侧约 55% 放「全部歌曲／歌单」和列表，右侧放曲名、歌手、进度、当前歌词和固定播控。窄屏压缩歌词与次要信息，保留播控尺寸。 |
| 歌曲列表 | 行高从 60–64 dp 起测，曲名从 20 sp 起测。正在播放的曲目同时使用播放图标、文字或选中标记与强调色。 |
| 播控和歌词 | 播放／暂停按钮约 72 dp，上一曲和下一曲触控区至少 56 dp。歌词默认一行，可展开相邻行，展开后保持播控位置固定。 |
| 登录 | 单列填写 NAS 地址、账号和密码。连接中、连接失败和认证失败分别显示在登录按钮附近。 |
| 设备信息 | 用「系统」「CPU 与架构」「运行环境」分组。字段和值对齐，长字段允许换行，底部保留「复制设备信息」。 |

以上尺寸用于首版布局，装车后按实际分辨率、系统密度和座位视距调整。白天优先验证反光下的文字与进度可读性，夜间验证亮部是否刺眼。视觉上优先保证曲名、播放状态和三枚播控按钮清晰可辨。

## 后台播放与构建基线

- **播放服务。** 由前台 Service 持有队列与 MediaPlayer，Activity 重建或切换到导航时重新连接服务。播放期间保留通知和停止入口，按需用 `setWakeMode` 和 `WAKE_LOCK` 缓解休眠造成的 CPU 停顿。真车需验证长时间后台、熄火休眠和唤醒，前台服务的存活仍取决于系统及车机固件。 [MediaPlayer 生命周期与 WakeMode](https://developer.android.com/reference/android/media/MediaPlayer)
- **音频焦点。** 在 API 19 使用旧版 `AudioManager.requestAudioFocus`。获准后播放，收到可 duck 的焦点丢失时主动降音量，暂时丢失时暂停，恢复时只恢复由焦点事件打断的播放。永久丢失时停止并放弃焦点。导航和收音机的行为取决于厂商应用是否参与焦点机制。 [Android 音频焦点](https://developer.android.com/media/optimize/audio-focus)
- **构建。** 建议先用原生 Activity、ListView、TextView 和系统 `org.json`。简单 HTTP API 可用 `HttpURLConnection`，若需要统一 HTTP 客户端，也可评估锁定 OkHttp 3.12.13。Square 已把 3.13 的最低版本提高到 API 21，3.12.x 是历史兼容分支。AppCompat、Gson 和 MultiDex 均按实际需求加入，依赖以最终解析出的传递依赖、合并 Manifest 和 API 19 安装验证为准。 `compileSdk` 与 `targetSdk` 根据构建和分发需要确定，`targetSdk 28` 只是自用侧载候选。验收时确认 API 19 可识别 APK 签名，并实际记录 APK 大小、内存峰值和首播耗时。 [Square 的 Android 版本说明](https://developer.squareup.com/blog/okhttp-3-13-requires-android-5/) · [AppCompat 版本记录](https://developer.android.com/jetpack/androidx/releases/appcompat)

## HTTPS 实现难度

登录、列表和歌词走 HTTPS 的工作量相对可控。Android 的默认 SSLSocket 从 API 16 支持 TLS 1.2，到 API 20 才默认启用。API 19 应先测试目标 NAS 的握手，再按需为应用 HTTP 客户端启用 TLS 1.2。还需核对双方的密码套件、车机信任的根证书、服务端证书链、主机名和车机时钟。证书与主机名验证应保持开启。 [Android SSLSocket 默认配置](https://developer.android.com/reference/javax/net/ssl/SSLSocket)

HTTPS 直播放行条件更严格。应用接口握手通过后，还要在真车上独立验证 MediaPlayer 能带鉴权头完成首播、拖动和断线重连。一旦系统媒体栈无法连接，HTTPS 下载到私有缓存再本地播放是实现较简单的退路，代价是首播等待和磁盘占用。需要即时流播时，可评估在可信网关终止远端 HTTPS，车机一侧继续使用私网 HTTP。

## 播放器性能取舍

| 方案 | APK 和集成成本 | 播放性能与格式 |
| --- | --- | --- |
| 原生 MediaPlayer | 使用系统媒体栈，APK 无需打包额外解码库，最适合 Java 首版。 | 音频可能走软件解码或设备专用路径，受固件和容器支持影响。优先验证 MP3、AAC-LC 和常用 FLAC 样本。 |
| FFmpeg | 需构建匹配 API 19 与车机 ABI 的原生库，并接入音频输出、缓冲和播放控制。包体随编译选项变化。 | 格式和处理能力更广。软件解码的 CPU、内存和首播开销需按具体编译配置和样本测量。 |
| media_kit | Flutter/Dart 播放组件，Android 依赖 libmpv 原生音频库。若采用这条路线，还需验证 Flutter、插件和原生库均可运行于 API 19。 | 可复用现成的播放器能力。播放器配置、缓冲、音频输出与原生库构建共同决定性能。 |

没有这台车机的实测数据，无法给出 CPU 或内存的倍率。若需要比较，用同一台车机、同一批曲目、相同音量和网络，记录首播耗时、拖动到出声的耗时、持续播放 CPU、卡顿次数和内存。MediaPlayer 的部分工作在系统媒体进程，统计时应同时观察应用和媒体进程。 [MediaPlayer](https://developer.android.com/reference/android/media/MediaPlayer) · [FFmpeg](https://ffmpeg.org/about.html) · [media_kit](https://github.com/media-kit/media-kit)

### FFmpeg 在 KitKat 上的支持

FFmpeg 可以在 Android 4.4.3 上运行，前提是具体构建面向 API 19，并与车机的 ABI 和 CPU 指令集匹配。自编译可从 Android NDK r25 LTS 评估起；若 ARM 车机不支持 NEON，则评估 r23 LTS。NDK 从 r26 起移除了 KitKat 支持。当前车机记录尚未确认 ABI 和 NEON，选定的 FFmpeg 版本、原生库及其依赖仍需在真车上验证加载与解码。 [Android NDK 版本记录](https://developer.android.com/ndk/downloads/revision_history)

原 FFmpegKit 的历史 Android LTS 包标注最低 API 16，覆盖 API 19，主线包最低 API 24。原项目已归档。若只是少数曲目无法用 MediaPlayer 播放，优先评估在 NAS 侧转换为兼容格式。若确实需要车机端实时解码，再评估 FFmpeg，播放器仍需接入音频输出和播放控制。 [FFmpegKit 项目与版本矩阵](https://github.com/arthenica/ffmpeg-kit#11-lts-releases)

## Java 与构建 JDK

应用源码使用 **Java 8**，保留 `minSdk 19`。如果选择 Android Gradle Plugin 8.x，开发机用 **JDK 17** 运行 Gradle。两者服务于不同环节，车机直接运行 APK 内的 DEX。Java 8 的 lambda 和方法引用可由 Android 构建工具转换。使用 `java.time` 等较新的标准库 API 时，要逐项确认 API 19 支持或配置对应的核心库 desugaring。首版优先使用 API 19 已有的系统 API。 [Android 构建的 JDK 版本](https://developer.android.com/build/jdks) · [Java 8 语言和 API 支持](https://developer.android.com/studio/write/java8-support)

## 首版验证顺序

| 顺序 | 验证内容 | 通过标准 |
| --- | --- | --- |
| 1 | 目标 NAS 上的 HTTP 登录、会话过期、歌单分页和歌词样例 | 打通账号到曲目 GUID 的路径，记录 NAS 版本和各端点需要的鉴权。 |
| 2 | 目标车机直播放行 | 在实际联网方式下，MP3 和 AAC 样本可首播、暂停继续、拖动、自然播完和连续切歌。记录 FLAC 样本、重定向和 Range 表现。 |
| 3 | 真车后台与焦点 | 切换导航、播放语音、切收音机、短时断网和熄火重启后，行为符合预期，没有意外抢播。 |
| 4 | 歌词和横屏界面 | 暂停、跳转和连续切歌后歌词与音频一致。空歌词与网络失败均可正常切歌。 |

当前结论基于上游源码、公开协议记录和 Android 文档。目标 NAS 的 HTTP 响应、API 19 车机的实际解码和系统行为有待设备验证。

## 分阶段开发计划

每阶段交付可安装的 APK，并在前一阶段的入口上增加功能。第 2、3 阶段优先确认目标 NAS 登录和车机直播放行条件，再扩展曲库和后台功能。

| 阶段 | 实现功能 | 完成条件 |
| --- | --- | --- |
| 1. 安装与设备信息 | 建立 Java 8 原生工程，最低 API 19。搭建横屏首页和设置入口，实现设备信息与复制。 | 真车能安装、启动、打开设置并复制 CPU、ABI、NEON 和系统信息。 |
| 2. NAS 直连与登录 | 输入和保存 NAS 地址，测试私网 HTTP 连通性，完成登录、`user/me` 验证、会话恢复和退出。 | 目标 NAS 登录成功，关闭再打开 App 可恢复会话。错误密码、不可达和会话失效各有明确提示。 |
| 3. 单曲直播 | 读第一页歌曲。点选后用 MediaPlayer 带头直播，加入播放／暂停、进度、拖动和失败重试。 | 真车 MP3 和 AAC-LC 样本能首播、暂停继续及拖动。记录 FLAC、Range 和重定向表现，确认直连方案可用或确定回退方式。 |
| 4. 曲库与队列 | 实现全部歌曲分页、歌单与歌单内曲目。支持上一曲、下一曲、自然续播和当前曲目高亮。 | 从全部歌曲和歌单都能开始播放，翻页及连续快速切歌时队列、曲名和实际音频一致。 |
| 5. 后台播放与音频焦点 | 将播放器和队列交给前台 Service，提供通知和停止操作，实现导航提示降音或暂停、焦点恢复及短时断网处理。 | 切出 App 后可继续播放，切回时状态一致。真车验证导航、收音机、失去网络、休眠和唤醒。 |
| 6. 同步歌词与横屏布局 | 请求并解析逐行 LRC，随播放进度更新，完善横屏双栏、大按钮和错误反馈。 | 切歌、拖动和暂停时歌词与实际播放对应。空歌词或失败时可继续播放，白天和夜间都能看清主要播控。 |
| 7. 发布验收 | 全量回归并产出侧载签名 APK，记录支持的 NAS 连接方式、已测格式和兼容性限制。 | 在目标车机验证全新安装与覆盖安装，完成从登录到后台播放的完整流程，并记录包体、首播时间和内存表现。 |

启动开发后可从第 1 阶段开始，无需等待 NAS。第 2 阶段的实服验收需要车机可访问的飞牛音乐地址和测试账号，第 3 阶段需要真车及音频样本。HTTPS 直连与车机内置 FFmpeg 根据实测结果另行评估。

## 构建和上车验证

开发机使用 JDK 17 和 Android SDK Platform 35。Gradle Wrapper 固定为 8.9。执行 `./gradlew assembleDebug lintDebug`，生成的调试签名 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`，可通过 ADB 侧载做兼容性验收。

首次运行可在登录页直接打开「设备信息」。完成登录需要车机可访问的飞牛音乐 HTTP 地址及测试账号。原生播放用同源 Cookie。当前实现采用 FeiNiuMusic 的直连登录字段，并按公开 Web 协议为 JSON 请求添加 `authx`。目标 NAS 的签名兼容性、访问码要求和音频 Range 鉴权仍需实测。
