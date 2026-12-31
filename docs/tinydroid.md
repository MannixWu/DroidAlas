# TinyAlas 构建与验证

基线为 DroidAlas 0.6.3 的 `0e69e11`。TinyDroid 使用预编译的 Android ARM64 宿主。当前仓库提供安卓客户端与集成代码，不含宿主的 Rust 源码或游戏。桌面版以及普通 Linux ARM64 程序无法在这里直接替用。

## 本机重建

使用 Python 3.11+、JDK 17、Android SDK 36、Build Tools 36.0.0 和 NDK r28c。设置 `JAVA_HOME` 和 `ANDROID_HOME`。在项目根目录执行以下 PowerShell 命令。先将 [TinyAlas 预发布页](https://github.com/ReDawn2020/TinyAlas/releases/tag/tinyalas-v0.6.3-preview.2) 中的 APK 保存到根目录以外的上一级目录。脚本只提取经过 SHA-256 校验的宿主、系统镜像和版本标记。其余组件均使用当前源码和原版 ALAS 环境构建。

```powershell
python tools/fetch-deps.py
python tools/prepare_tiny.py --from-apk ../TinyAlas-0.6.3.apk
python build_app.py
python tests/verify_apk.py
$src = 'app/src/com/tinydroid/alas'
& "$env:JAVA_HOME/bin/javac" -encoding UTF-8 -d build/tests "$src/AlasAdb.java" "$src/FrameProtocol.java" tests/BridgeTest.java
& "$env:JAVA_HOME/bin/java" -cp build/tests com.tinydroid.alas.BridgeTest
& "$env:JAVA_HOME/bin/javac" -encoding UTF-8 -d build/tests "$src/GuestFont.java" tests/GuestFontTest.java
& "$env:JAVA_HOME/bin/java" -cp build/tests com.tinydroid.alas.GuestFontTest outputs/TinyAlas-0.6.3.apk
```

保留本机 build 目录下的 tinyalas.keystore 和 signing.pass 才能用同一开发签名覆盖安装。它仅用于本地测试，勿上传。生成的 APK、签名、游戏和大体积构建输入都不纳入 Git。

- 宿主 SHA-256 为 `559291d45803c791907330a00dcfe64774ff3edee3b913acd457fc8ceb15659e`。程序会校验 ARM64、PIE、Android 动态链接器及 FrameBus 特征，拒绝普通 Linux ARM64 宿主。
- 运行时来自本地 v0.11.5 归档，仅提取通用 image 和声明，不使用其中的 Linux 可执行程序。解包只更新 `files/tiny/runtime`，客机存储在 `files/tiny/storage`。
- ALAS 的 Ubuntu rootfs 来自上游 0.6.3 发布包，已验证 SHA-256。新配置从 APK 内单独的 `assets/alas.json` 生成，以免读取原 rootfs 中的 MaaTouch 默认值。已有配置可在设置页手动更新连接方式。

## 中文字体

构建前，`tools/fetch-deps.py` 会下载固定版本的 [Noto Sans SC Regular](https://github.com/notofonts/noto-cjk/blob/f8d157532fbfaeda587e826d4cd5b21a49186f7c/Sans/SubsetOTF/SC/NotoSansSC-Regular.otf) 并验证 SHA-256。字体原文件及 [SIL OFL 1.1 许可](NotoSansSC-OFL.txt) 随 APK 分发。手机首次启动无需联网下载字体。

宿主按字体文件名查找汉字回退字体。启动前，应用将字体安装到私有的 `files/tiny/.fonts/NotoSansSC-Regular.otf`。即使复用了以前解包的系统镜像，也会独立校验并修复缺失或损坏的字体，不修改游戏数据。

在隔离的 Windows 客机上，移除可用的中文宿主字体后能复现方框。仅加载从 40 版 APK 提取的字体后，桌面日期、文件、设置和游戏画面选项都能显示中文。仍需在安卓真机复核覆盖升级后的显示效果。

## 验收范围

APK 已验证 v3 签名、ZIP 对齐、包名、入口、标签、运行时清单、JNI 导出、配置与宿主文件一致性。Java 测试覆盖 FB02 帧头、INP1 事件、TXT1 中文编码、长度限制和黑边坐标。用同分支 Windows 实例离线验证了 Java ADB 连接、设备识别、启动状态、客机 UID 和 1280×720 截图。

旧版手机反馈中，宿主日志显示 5566 端口被占用，客机已经出图却仍停留在启动提示。版本号 39 将预览首帧与 ADB 检查分开。启动前在回环地址检查端口，必要时切换端口并同步默认配置。在 Windows 上占用 5566 后，用同一段 Java 端口选择代码启动离线客机，已验证备用端口的 ADB 握手、启动属性、截图和独立 FrameBus 连接。

修正版尚未在手机上复测。安装后先确认预览出现后遮罩消失，设置中的客机地址与 ALAS 地址一致，应用日志出现“ADB 已确认 TinyDroid 启动完成”。再检查全屏拖动、文字、切后台、游戏启动与重启后数据保留。最后查看 ALAS WebUI、OCR、截图和实际任务。Android 进程限制、GPU 驱动、JIT、16 KiB 系统页和受保护窗口都需要设备验证。APK 的 ZIP 对齐通过并不代表所有运行时均适配 16 KiB 页。

## 国服离线画面耗时

2026 年 12 月 31 日在本机 Windows x86-64 版 ReDawnDroid 上，以临时独立目录加载本地国服游戏包。保持离线，无账号登录。测试前后均确认前台是 `com.bilibili.azurlane/com.manjuu.azurlane.MainActivity`。固定 1280×720，交互与空闲上限 30/15，预热后按 300 毫秒间隔分别取 30 张图。FrameBus 共收到 30 个不同帧序号。每种点击测 20 次，按下后保留约 40 毫秒再抬起。

| 测量项 | 中位数（毫秒） | P95（毫秒） | 平均（毫秒） |
| --- | ---: | ---: | ---: |
| ADB 截图含 PNG 解码和转 RGB | 57.14 | 85.75 | 64.21 |
| FrameBus 取图含 RGB 拷贝 | 3.24 | 4.62 | 3.37 |
| ADB 完整点击 | 65.12 | 68.03 | 65.60 |
| FrameBus 完整点击 | 40.45 | 40.85 | 40.52 |
| FrameBus 按下至收到确认 | 0.07 | 0.24 | 0.09 |

按中位数计算，一张图节省 53.90 毫秒，完整点击节省 24.67 毫秒。按下确认仅代表客机接受了事件，游戏绘制响应还要等待后续帧。ADB 计时包含本机 ADB 服务和 PNG 解码，FrameBus 使用常驻连接及 Windows 共享内存，均未计入 OCR 和决策。数据仅供离线比较，不能外推到 Android 真机、战斗画面、端到端操作延迟或任务完成时间。

## 可继续优化的部分

1. **优先减少 ALAS 截图开销。** 当前手机面板用 FrameBus，共享 RGB 数据经 NEON 转成 RGBA，复用位图。上游 ALAS 仍走 ADB PNG。要让 ALAS 也能直连，需要在 PRoot 中映射私有套接字并适配同应用 UID 校验。客户端应校验服务端的身份。应保留对端校验和 ADB 回退。
2. **先量功耗再下调帧率。** 国服自适应上限为交互 30、空闲 15 FPS。挂机预览每 250 毫秒取一次，隐藏后释放读图连接。可在相同机型、相同场景下对比 24/12 和 30/15，记录误识别、触控延迟和电池温度。显示帧率、截图请求频率和任务吞吐量要分开看。
3. **缩小剩余安装体积。** 当前 APK 为 390,657,581 字节，原版 0.6.3 为 1,100,846,662 字节，减少 64.51%。其中 ALAS rootfs 占 318,858,011 字节。后续可优先排查 Python 测试文件、重复依赖与包缓存，保留 OCR、Git、证书和离线导入能力，逐项回归。
