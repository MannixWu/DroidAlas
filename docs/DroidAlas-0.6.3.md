> 这里保留 DroidAlas 0.6.3 的原始设计供对照。TinyAlas 的使用和构建见[当前说明](../README.md)。

# DroidAlas

一个 Android app：**把免 root 的 droidbox 安卓客机 + 原版 AzurLaneAutoScript（ALAS）装进同一台手机**，用来挂机《碧蓝航线》。

- 碧蓝航线跑在手机里的「客机」里（droidbox，Android 11），不用 root，也不用手机本体的虚拟屏。
- ALAS **源码一字不改**，只是从 GitHub 原样 clone 下来，用配置 + 一个外挂 OCR 服务接上客机的 adb。
- 手机上只有一个普通应用：底部三个标签 —— 挂机 / ALAS / 设置，挂机页实时显示客机画面、仪表盘和日志。

| 挂机 | ALAS 控制台 | 设置 |
| --- | --- | --- |
| ![挂机](screenshots/hangar.png) | ![ALAS](screenshots/alas.png) | ![设置](screenshots/settings.png) |

## 功能

**挂机页**
- 16:9 客机实时画面预览，点一下全屏操控客机（直接用手点，或悬浮球里的 主页/返回/最近任务 导航键）。
- 一行「ALAS 调度器 运行中/已停止 + 开始挂机 / 停止挂机」：本质是去点 ALAS 网页上自己的「启动 / 停止」按钮，状态也读 ALAS 网页头部，所以和网页端永远一致。
- 仪表盘：从 ALAS 日志的 OCR 行解析 石油、物资、行动力、宿舍食物、演习、大舰队。
- 日志双标签：「ALAS」直接尾随 ALAS 自己的 `log/<日期>_alas.txt`；「应用」是本 app 的输出。带时间戳/级别高亮、自动滚动开关、日志省略日期。

**ALAS 页**
- 内嵌 ALAS WebUI（`127.0.0.1:22267`，WebView）。
- 桌面版网站 + 缩放（自动量宽度一次性缩放，不溢出）；ALAS 的「导出配置」可用（存到手机 `Download/`）。

**设置页**
- 运行状态（客机 / ADB 地址 / WebUI / OCR / 调度器）。
- 后台保活：电池优化白名单、后台限制、自启动、悬浮窗、通知权限的检查与跳转；「无声音频保活」（前台服务循环播一段静音）和「悬浮窗保活」（2×2 透明悬浮窗）。
- 启动与自动化：「启动后自动挂机」；「掉线自动拉起」看门狗（打开时会弹窗提醒先去 ALAS 配好推送服务）。
- 客机分辨率、重启客机、查看客机画面；导航键开关；「把 ADB 地址写入 ALAS 配置」；日志选项；诊断导出（一键把 ALAS 日志/报错截图 + 应用日志打成 zip 存 `Download/DroidAlas-logs-*.zip`）。
- ALAS 源码：状态、重新拉取（GitHub 直连失败自动换镜像）、从手机导入 `.zip/.tar.gz` 源码包。

**其它**
- ALAS 首次使用时从 GitHub clone（`--depth 1`）到 `Android/data/com.droidbox.app/files/alas-src`，之后 proot 里绑定成 `/opt/alas`；`.git` 保留，ALAS 自带的更新器（WebUI → Develop/更新）可以正常工作。
- 客机的声音只在打开全屏操控页时放出来，平时静音（通过客机内的媒体音量控制，每 20 秒确认一次）。

**看门狗（掉线自动拉起）**
- 只有你点过「开始挂机」且没点「停止挂机」时生效，每 30 秒看一次 ALAS 页面状态。
- 调度器应为「运行中」却变成「闲置」→ 自动再点一次「启动」。15 分钟内触发 3 次 → 认为游戏 / 调度器卡死：用客机 adb `am force-stop` 杀掉游戏（包名取自 ALAS 配置里的 `PackageName`，不一定是官服），再重启调度器（先停止再启动）；之后 5 分钟冷却。
- 连续两轮读不到页面状态 → 检查 `gui_with_reload.py` 进程在不在，不在就重启控制台，在就重载页面。
- 手动点了「停止挂机」不会自动拉起。

## 使用

1. 从 [Releases](https://github.com/MannixWu/DroidAlas/releases/latest) 下载 `DroidAlas-x.y.z.apk` 安装（arm64，Android 11+，建议 8G 内存，预留 ~25GB 空间：客机 + rootfs + 游戏资源）。
2. 首次启动会依次：解包客机 → 启动客机 → 修客机网络验证 → 解包 ALAS rootfs → 从 GitHub 拉取 ALAS 源码 → 起 OCR 服务与 ALAS 控制台。
   - Android 12+ 需要先关掉「子进程限制」（app 会给出提示和跳转；用电脑也可以：`adb shell settings put global settings_enable_monitor_phantom_procs false`）。
3. 客机里装好碧蓝航线（和正常手机一样在客机画面里下游戏 / 用 `adb -s 127.0.0.1:5566 install`）。游戏资源约 17.8GB。
4. 到「ALAS」页的配置里确认：模拟器 `Serial=127.0.0.1:5566`、`ScreenshotMethod=ADB`、`ControlMethod=MaaTouch`、`PackageName` 填你服务器版本的包名、OCR 服务 `127.0.0.1:22268`（这些在设置页点「把 ADB 地址写入 ALAS 配置」就会写好）。
5. 建议在 ALAS 配置的「调试设置 → 错误推送设置（OnePushConfig）」里配好推送（onepush 格式，如 pushplus）—— 出错时能收到通知。
6. 回挂机页点「开始挂机」，或在设置里开「启动后自动挂机」。

## 架构

```
┌──────────────────────────── 手机 (Android 11+) ────────────────────────────┐
│  DroidAlas app (com.droidbox.app, uid 10319)                               │
│   AlasActivity  三个标签：挂机 / ALAS(WebView) / 设置                       │
│   GuestScreen   全屏客机 + 导航键                                          │
│   Native (libdroidbox*.so)  display.sock / input.sock / audio.sock        │
│   AlasProot      proot 子进程                                              │
│     ├─ /opt/alas-ocr/server.py   zerorpc OCR 服务   127.0.0.1:22268        │
│     └─ /opt/alas-run/gui_with_reload.py  ALAS WebUI 127.0.0.1:22267        │
│           └─ /opt/alas -> Android/data/com.droidbox.app/files/alas-src     │
│   客机 droidbox（Android 11, redroid_arm64）里面的 adbd 监听 127.0.0.1:5566 │
│     └─ 碧蓝航线                                                           │
└────────────────────────────────────────────────────────────────────────────┘
```

ALAS 接入全靠配置（`config/alas.json` + `config/deploy.yaml`，都不是代码）：

| 配置 | 值 | 原因 |
| --- | --- | --- |
| `Emulator.Serial` | `127.0.0.1:5566` | 客机 adbd 在手机 loopback 的 5566 |
| `Emulator.ScreenshotMethod` | `ADB` | 客机 `screencap -p` 正常 |
| `Emulator.ControlMethod` | `MaaTouch` | 客机里 `input tap` 会永久挂起；MaaTouch（app_process 注入）可用，也是 ALAS 默认 |
| `Ocr.UseOcrServer` | `true`，`OcrClientAddress=127.0.0.1:22268` | ALAS 原生支持 OCR 走 zerorpc 服务端，mxnet/cnocr 不用装在 ALAS 里；OCR 由外挂 `/opt/alas-ocr/server.py` 提供（PP-OCR onnxruntime + azur_lane 字体模型，实现 ALAS `module/ocr/rpc.py` 里的同名方法） |
| `deploy.yaml` | `InstallDependencies: false`、`AutoUpdate: true`、`EnableReload: true`、`CheckUpdateInterval: 5` | 用自带更新器更新代码；依赖已钉在 rootfs 里 |

几个不得不做的「外挂」（都在 ALAS 源码之外）：

- **`/opt/alas-run/gui_with_reload.py`**：Android SELinux 不允许 app 建硬链接，glibc 的 `sem_open` 失败 → ALAS `gui.py` 的 `multiprocessing.Event()` 起不来。这个启动器用 pipe 做同样的事：fork 子进程跑 `gui.func(ev)`，`ev.set()`（更新器要求重载）时杀掉重新 fork。等价于 ALAS 自己的 reload 循环。
- **`/opt/alas-ocr/`**：OCR 服务（引擎代码来自 ALAS-AOS 的 in-proc OCR overlay，文件头有声明）。
- **`LinkerPatch`**：客机 Android 11 的 linker 会向 stderr 打 `WARNING: linker: ...[vdso] unused DT entry...`，混进 adb shell 流会让 MaaTouch 握手失败。app 在启动客机前把客机 `linker64` 里三处 `bl` 改成 NOP（带原指令校验）。
- **客机网络验证**：`captive_portal_mode 0` + 把探测地址换成 miui，没验证过就整体重启客机一次；否则客机永远 PARTIAL_CONNECTIVITY，游戏会报网络错误。
- **proot 绑 `/dev/shm`**、每次启动往 rootfs 写 IPv4 的 `/etc/resolv.conf`。

更多踩坑记录见 [docs/CHANGELOG.md](CHANGELOG.md)。

## 目录

```
app/                              Android app（可直接构建的源码）
  AndroidManifest.xml
  src/com/droidbox/app/           AlasActivity / AlasProot / AlasAdb / Guest / GuestScreen /
                                  Native / LinkerPatch / TarGz / ToggleView / KeepAliveService
  res/                            mipmap-*（图标）、raw/keepalive.wav
  lib/arm64-v8a/                  droidbox 4 个 .so + proot 4 个 .so
  assets/rootfs.id                ALAS rootfs 版本 id（变了就重新解包）
  assets/root.id                  = sha256(root.tgz)，变了就重新解包客机
  assets/root.tgz                 （不提交，tools/fetch-deps.py 取）
  assets/rootfs.tar.gz            （不提交，见 Releases）
rootfs-overlay/opt/               rootfs 的附加部分：alas-ocr / alas-run / alas-seed
tools/fetch-deps.py               从 droidbox、ALAS-AOS 的 release APK 取 root.tgz 和 .so
tools/tar-rootfs.sh               把 rootfs 目录重新打包成 app/assets/rootfs.tar.gz
build_app.py                      构建 APK（aapt2 / javac / d8 / zipalign / apksigner，不需要 gradle）
docs/CHANGELOG.md                 逐版本开发记录（0.1.0 → 0.6.3）
docs/screenshots/                 README 截图
```

## 构建

需要：Python 3、JDK 17、Android SDK（build-tools 36、platforms/android-36）。设置环境变量 `JAVA_HOME`、`ANDROID_HOME`（或把它们放在 `./toolchain/` 下）。

```sh
python tools/fetch-deps.py          # 下载 droidbox / ALAS-AOS 的 release APK，取 root.tgz、root.id 和 8 个 .so
# 把 rootfs.tar.gz 放到 app/assets/（从 Releases 下载，或自己打：tools/tar-rootfs.sh）
python build_app.py                 # 产物 outputs/DroidAlas-x.y.z.apk
```

`rootfs.tar.gz` 是一个 Ubuntu 24.04 arm64 rootfs（proot 视角的 `/`），外加 `rootfs-overlay/opt/` 里的三样东西；
Python 依赖按 ALAS `requirements.txt` 钉版（`rich==11.2.0`、`pywebio==1.6.2`、`uiautomator2==2.16.17`、`adbutils==0.11.0`、`numpy==1.26.4`、`scipy==1.13.1`、`opencv 4.10` 等），并改了 uiautomator2 的 atx 端口（7913）避开手机本体的 atx-agent。
改 rootfs 后重新打包并把 `app/assets/rootfs.id` 改成新值即可。

## 第三方组件与许可

- [ecooxai/droidbox](https://github.com/ecooxai/droidbox) v1.0.0 — 免 root 安卓客机引擎；`app/lib/arm64-v8a/libdroidbox*.so` 与 `root.tgz` 取自它的 release APK（`droidbox-noroot-android-arm64.apk`），未改动。
- [LmeSzinc/AzurLaneAutoScript](https://github.com/LmeSzinc/AzurLaneAutoScript)（GPL-3.0）— 运行时由 app 从 GitHub 拉取，源码未改动。
- [Shinarin/ALAS-AOS](https://github.com/Shinarin/ALAS-AOS) v0.1.9（AGPL-3.0）— `libproot.so` / `libproot-loader.so` / `libtalloc.so` / `libandroid-shmem.so`（proot，GPL-2.0）取自它的 release APK；`rootfs-overlay/opt/alas-ocr` 的 OCR 引擎来自它的 in-proc OCR overlay；rootfs 以其 rootfs 打底。
- ALAS 图标 / 应用图标：安克雷奇 Q 版立绘来自碧蓝航线 BWIKI，版权归原作者 / 游戏方所有。

本仓库是个人自用项目，与上述项目及游戏官方无关。
