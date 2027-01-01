# 开发日志

> 逐版本记录（0.1.0 起）。项目总览见仓库根目录的 [README.md](../README.md)。

APK：`outputs/ALAS-Droidbox-0.1.0.apk`（约 1.24 GB，内含 droidbox 客机镜像 + ALAS rootfs）

## 0.6.7（2027-01-01 23:22）挂机页「开始挂机」没反应：ALAS 页面停在「开发/主页」时回不到总览

**现象**：点「开始挂机」没动静，日志 `没找到 ALAS 的「启动」按钮，请到 ALAS 页面看一眼`；之前还会看到看门狗每 30 秒 `调度器已停止，自动重新开始挂机` → `ALAS 已在运行` 死循环（甚至 15 分钟内反复杀游戏）。

**原因**：ALAS 会把侧边栏最后停留的入口记在浏览器 localStorage（`aside`），重开页面 / 重启 ALAS 后回到上次的页面。如果上次停在「开发」的「主页」（语言/主题那个页面），页面**有** `#pywebio-scope-header_status`（且文本为空），但**没有** `#pywebio-scope-scheduler_btn`。旧代码：
- `JS_READ_STATE` 只看 header → 把空文本当成 `idle` → 看门狗以为掉线，不停点启动；
- `clickSchedButton` 只认 `总览` 按钮 → 开发主页的菜单是 主页/更新器/远程控制/工具，没有「总览」，于是报「没找到按钮」直接放弃。

**修复**：
- `JS_READ_STATE`：没有 `#pywebio-scope-scheduler_btn` 的页面返回 `devpage`（不是 idle）；`等待更新` 也算 running。
- `pollSchedState`：读到 `devpage` 且当前不在 ALAS 标签页时（用户没在看），自动点侧边栏实例图标 `#pywebio-scope-alas-instance-0 button` 回到总览（每 3 秒最多一次）。
- `clickSchedButton`：不再只试 1 次（改 6 次，间隔 2 秒）；每次先找按钮，找不到依次尝试点菜单里的「总览」、任意「返回」按钮、侧边栏实例图标；只有 `nopage`（还没加载出来）才重新 `loadUrl`，`notoverview` 只重试不刷新页面（避免刚点完菜单就被刷新掉）。按钮已显示「停止」/「启动」时按 `running`/`idle` 处理。

**真机验证**（0.6.7，versionCode 42）：在 ALAS 页手动点「开发」停在语言页面后，切回挂机页 → 自动回到总览、日志正常；「停止挂机」→ `挂机已停止`；「开始挂机」→ `已开始挂机（ALAS 调度器运行中）`；重启 app 后从开发主页状态也能自动回总览并「启动后自动挂机」成功。看门狗开着时不再误触发。

## 0.6.6（2027-01-01 16:47）看门狗默认关；返回键只退后台；设置里加红色「退出应用」

- 「掉线自动拉起」默认值 `true` → `false`（SharedPreferences 里已存过值的机器需手动关一下；本机已关）。
- 返回键不再退出：`onBackPressed()` → `moveTaskToBack(true)`，退到后台继续挂机（tick、看门狗、音量规则都继续）；全屏操控页按返回仍然只退出操控页。
- 设置页最底部（关于下面）新增红色按钮「退出应用」（`C_DANGER` 红底白字）：点了先弹确认框「将停止挂机并关闭客机与 ALAS 控制台，完全退出 DroidAlas。只想让它去后台继续挂机的话，按返回键就好。」→ 确认后停 tick、`proot.stopWebui()`、`guest.stop()`、等客机退出、停 KeepAliveService、`finishAndRemoveTask()` + `killProcess`。
- 真机验证（0.6.6，versionCode 41）：启动后 `watchdog=false` 不再自动重开挂机；按返回键 → 回到桌面，app 进程还在（pid 不变）、日志无「退出」；设置最底部红色按钮 + 确认框正常；确认后 app 被杀、客机引擎 / python3 进程 0 个、5566/22267/22268 端口全部释放；重新打开一切正常。

## 0.6.5（2027-01-01 12:21）启动时自动挑空闲端口 + 每次启动都把端口写进 ALAS 配置

- 端口不再是写死的常量，改成运行时三个字段：`adbPort`（客机 adbd，默认 5566）、`alasPort`（ALAS WebUI，默认 22267）、`ocrPort`（外挂 OCR，默认 22268）。
- **客机 ADB 端口**（`chooseAdbPortBeforeStart()`，在起客机之前）：5566 能 bind 就用 5566；被占用则沿用上次客机用的端口（若它也空着）否则从 5567 往上找第一个空端口，写进客机 `system/build.prop` 的 `service.adb.tcp.port`（`Guest.adbPort()/setAdbPort()`），客机 adbd 就听在新端口上。客机已经在运行时直接读它 build.prop 里的端口。
- **ALAS WebUI / OCR 端口**（`chooseAlasPorts()`，在起 OCR 和 ALAS 之前）：先 `proot.stopWebui()` 清掉自己上次残留的进程（否则端口会被自己占着误判），再分别从 22267 / 22268 往上找空闲端口。
- **每次启动推送配置**（`pushPortsToAlas()`）：`alas.json` 的 `Alas.Emulator.Serial = 127.0.0.1:<adbPort>`（截图 ADB、操控 MaaTouch），`deploy.yaml` 的 `WebuiPort`、`OcrServerPort`、`OcrClientAddress=127.0.0.1:<ocrPort>`；`proot.setOcrPort(ocrPort)` 让 OCR 服务也听新端口；设置页「重新拉取 / 导入源码包」后重启控制台前同样会推一次。所有 web 加载、看门狗、音量静音、重启客机等都改用当前字段。
- 设置页「运行状态」的 ADB 地址 / ALAS WebUI / OCR 服务三行随当前端口刷新；配置提示文字改成「每次启动都会自动把当前端口写进去」。
- 真机验证：用 `nc -L` 占住 5566/22267/22268 后启动 → 日志 `端口 5566 被占用，客机 ADB 改用 5567`、`端口 22267 被占用，ALAS WebUI 改用 22269`、`端口 22268 被占用，OCR 服务改用 22270`、`已写入 ALAS 配置：Serial=127.0.0.1:5567，WebUI 端口 22269，OCR 端口 22270`；`ss -ltn` 见 5567 / 22269 / 22270 在听，deploy.yaml 与 alas.json 同步更新。清掉占用后重启恢复正常 5566/22267/22268（客机 build.prop 也改回 5566）。

## 0.6.4（2027-01-01 12:07）

**客机挂着过夜后 adbd 不响应 → 自动重开客机。** 现象：app 停在「正在启动环境…」，预览还是客机桌面，但 ALAS 日志一直 `failed to connect to '127.0.0.1:5566': Connection timed out`，4 分钟后 `启动失败: java.io.IOException: 等待客机启动超时`。

- 原因：`bootGuest()` 只凭 `Native.state() != 0`（客机 `alive` 锁文件还在）就认定「客机已在运行」，然后 `waitBoot()` 干等 240 秒。实际上客机引擎进程还在、5566 端口也还在 LISTEN，但里面的 adbd 已经不 accept（socket 全是 CLOSE-WAIT），客机已经「假活」。
- 修复：`Native.state() != 0` 时先用 `guestAdbAlive(9000)`（连 5566 跑 `echo ok`，最多等 9 秒）确认客机 adbd 还答不答话；不答就 `guest.stop()` → 等 `Native.state()` 归 0 → `startGuestProcess()` 重开客机，再走 `waitBoot()` / `configureGuest()`。
- 真机验证：本机 0.6.4 覆盖安装后正常启动并自动开始挂机。手动遇到时也可以「设置 → 重启客机」或强停 app 后杀残留的 libdroidbox-engine 进程再开。

## 它做什么

一个 app = 三件套：

1. **droidbox 免 root 客机**（ecooxai/droidbox v1.0.0，Android 11，原样复用它的引擎/GPU 驱动/root.tgz）
   —— 碧蓝航线装在客机里，跑在客机自己的系统里，不用手机本体的虚拟屏，也不占手机前台。
2. **proot Ubuntu 24.04 arm64 rootfs**（来自 ALAS-AOS 的运行环境思路，Python 3.12 + 全部依赖）
   —— 里面装的是 **上游原版 AzurLaneAutoScript（git clone，一字未改）**，外挂一个 zerorpc OCR 服务 `/opt/alas-ocr`。
3. **这个 app 的 Java 层**：启动客机、修客机网络、解包 rootfs、拉起 OCR 与 ALAS WebUI，提供三个页面：
   主界面（状态+日志）、客机画面（可直接点触客机）、ALAS WebUI（WebView，http://127.0.0.1:22267）。

## 为什么不改 ALAS 也能连上

ALAS 是纯配置接入（`config/alas.json` + `config/deploy.yaml`，都不是代码）：

| 配置 | 值 | 原因 |
|---|---|---|
| Emulator.Serial | 127.0.0.1:5566 | 客机的 adbd 就在手机 loopback 的 5566（proot 内 /usr/bin/adb 直连） |
| Emulator.ScreenshotMethod | ADB | 客机 screencap -p 正常 |
| Emulator.ControlMethod | MaaTouch | 客机里 input 命令会挂，MaaTouch（app_process 注入）可用，且是 ALAS 默认 |
| Emulator.PackageName | com.bilibili.azurlane | |
| Ocr.UseOcrServer | true，OcrClientAddress 127.0.0.1:22268 | ALAS 原生支持 OCR 走 zerorpc 服务端 —— 所以 mxnet/cnocr 不用装，OCR 由外挂 `/opt/alas-ocr` 提供（PP-OCR onnxruntime + azur_lane numpy 字体模型） |

OCR 服务 `/opt/alas-ocr/server.py` 实现 ALAS 自己 `module/ocr/rpc.py` 里 OCRServer 的同名 zerorpc 方法，
引擎代码来自 ALAS-AOS 的 in-proc OCR overlay（AGPL-3.0，已在文件头声明）。

## 启动流程（app 自动完成）

1. 解包 droidbox 客机（首次），写 start.sh（客机 1280×720@150dpi），给客机 linker64 打补丁（见下），启动客机
2. adb 连 127.0.0.1:5566 等 `sys.boot_completed=1`
3. 修客机网络验证：`captive_portal_mode 0` + 探测地址换成 miui，`kill` 掉 networkstack 让它重建网络
   （不修的话客机永远 PARTIAL_CONNECTIVITY，游戏会报 neterror 拒绝下载资源）
4. 解包 ALAS rootfs（首次，~460MB gz，4 秒），起 `/opt/alas-ocr/server.py` 和 `/opt/alas/gui.py`
5. ALAS WebUI 起在 127.0.0.1:22267，点「ALAS WebUI」进去配置任务、点启动即可

## 踩过的坑（都已修进代码）

- **客机 adb 的 `input tap` 会永久挂起** → 不用 ADB 控制，用 MaaTouch（ALAS 默认）
- **客机 linker 打印 `WARNING: linker: ...[vdso] unused DT entry...`**（Android 11 linker 遇到新内核的 vdso）：
  adb shell 流把 stderr 混进 stdout，MaaTouch 握手第一行变成这行告警 → ALAS 解析 ValueError → 关掉流 → EBADF。
  修法：app 在启动客机前把客机 `system/apex/com.android.runtime/bin/linker64` 里 3 处 `bl` 调用（向 stderr 输出该告警）
  改成 NOP（`LinkerPatch.java`，带原指令校验，不匹配就不动）
- **客机 `pidof` 无输出** → 用 `ps -A -o PID,ARGS | grep` 取 networkstack pid 再 kill
- **npm 式老包冲突**：rootfs 原带 uiautomator2 3.x / adbutils 2.x，ALAS 需要 2.16.17 / 0.11.0（`u2.init.appdir` 等）
  → 换成 ALAS 钉的版本 + 依赖（adbutils 0.11 还需要 xmltodict/cigam/pyelftools/wrapt，已装）
- **numpy 2 与 ALAS 不兼容**（`np.vstack(生成器)` 会 TypeError，ALAS 它处有这种写法）→ numpy 1.26.4 + scipy 1.13.1 + opencv 4.10
- **proot 环境变量**：`TMPDIR`/`HOME` 必须是 rootfs 内路径（/tmp、/root），不能用手机路径（adb 起服务会写不了 log）；
  `PROOT_TMP_DIR` 保持手机路径
- **解包 rootfs 删除旧目录**时符号链接指向的目录（etc/alternatives 等）会被当目录删不干净 → deleteTree 先判断 symlink

## 目录

```
work/app/                 app 源码（Java）
  src/com/droidbox/app/   AlasActivity / AlasProot / AlasAdb / TarGz / GuestScreen / AlasWeb / LinkerPatch
  lib/arm64-v8a/          droidbox 4 个 .so + proot 4 个 .so
  assets/                 root.tgz(客机) + rootfs.tar.gz(ALAS) + 版本 id
work/rootfs/rootfs/       ALAS rootfs 源目录（opt/alas 是上游 git clone，一字未改；opt/alas-ocr 是外挂 OCR）
work/build_app.py         构建脚本（aapt2/javac/d8/zipalign/apksigner，不用 gradle；工具链在 work/toolchain/）
work/droidbox/            droidbox 上游 android-host 分支源码（参考用）
tmp/                      下载/临时文件（可删）
```

重新构建：`python work/build_app.py`（需要 work/toolchain 下的 JDK17 + build-tools 36 + platform-36）。
注意 rootfs 改动后要重新 tar：WSL 里 `cd work/rootfs/rootfs && tar --format=gnu -czf ../rootfs.tar.gz .`，拷到
`work/app/assets/rootfs.tar.gz`，并把 `work/app/assets/rootfs.id` 改个新值（app 靠它决定是否重新解包）。

## 现状 / 未完成

- 真机（SM-F7310 / Android 15 / 8G+）验证过：客机启动、网络验证修复、rootfs 解包、OCR 服务、ALAS WebUI(200)、
  ALAS 对客机截图（1280×720）、MaaTouch 点击/滑动（用 app uid 跑过，均成功）。
- 尚未真机跑完的：在 WebUI 里点「启动」跑完整调度循环；游戏资源之前只下到 11G/17.8G（此前的单独测试）。
- 内存：客机+游戏+proot(ALAS) 在 8G 手机上偏紧，长时间挂机注意。

## 0.2.5 更新（2026-12-30 晚）

- 界面按 ALAS-AOS 风格重做：底部三个 tab —— 「挂机」「ALAS」「设置」
  - 挂机页：16:9 实时客机画面预览（点一下全屏，手指直接操作客机）、运行配置 / ALAS 调度器状态、开始挂机 / 停止挂机、日志、设备信息
  - ALAS 页：内嵌 ALAS WebUI（http://127.0.0.1:22267）
  - 设置页：环境状态、查看客机画面、重启客机、关于
- 调度器控制：开始挂机 → 在 proot 里跑 `/opt/alas-run/runner.py`（等价于 ALAS 自己的 ProcessManager 以 func='alas' 拉起 `AzurLaneAutoScript().loop()`，ALAS 源码仍一字未改）；停止挂机 → 结束该进程。
- 修过的 bug：
  1. GuestScreen 触控坐标错乱（点到 (1279,719)）：上一个 Activity 的 Surface 销毁把 native 窗口尺寸清 0 → onResume/onWindowFocus 重新 Native.surface 一次。
  2. 退出全屏后客机黑屏：GuestScreen.onStop 发了 SLEEP 键让客机休眠 → 不再发，并在客机里设 screen_off_timeout 无限、stay_on_while_plugged_in=7。
  3. 客机网络验证：不再 kill networkstack（会连带客机 system_server 崩成 DeadSystemException，agent 断连、触控失效）→ 写 settings 后未验证就整体重启客机一次。
  4. uiautomator2 把 shell 发到手机：手机有旧 atx-agent 占 127.0.0.1:7912，客机与手机共用网络命名空间 → ALAS 的 u2.app_current() 拿到手机前台。修：rootfs 里 u2 的 atx 端口改 7913、shell() 直连 adb、跳过 atx-agent 自动安装、newCommandTimeout 失败忽略。
  5. 解包 rootfs 残留 root 属主的旧文件删不掉 → `su rm -rf files/alas` 清理一次即可。
  6. 构建 javac 加 `-encoding UTF-8`。
- 真机验证：挂机页预览看到客机里的碧蓝航线；点开始挂机后 ALAS 自动启动游戏、过协议弹窗、过登录、进入游戏资源下载，截图/点击/滑动全部走通；停止挂机可结束调度器。

## 0.2.7（2026-12-30 深夜）

- 修：ALAS 控制台里「管理 → 导入」点「浏览文件」没反应（WebView 没设 WebChromeClient）。已补上系统文件选择器；同时补了「导出」下载（blob 通过 JS bridge 存到手机 Download）。
- 设置页新增「控制台显示」：
  - 显示模式：自动 / 手机 / 电脑。电脑模式把 WebView 的 UA 换成桌面 Chrome，ALAS 页面按桌面双栏排版（同 ALAS-AOS 的布局）。
  - 缩放比例：50% / 67% / 80% / 100% / 125% / 150%，用 CSS zoom 应用在页面加载完成后，并持久化在 SharedPreferences（alas_ui.xml）。
- 真机实测：电脑模式 + 80% 缩放可正常显示 ALAS 双栏总览；已恢复默认（自动 / 100%）。

## 0.2.9（2026-12-30 深夜）

- 修：电脑模式下 ALAS 页面比视口宽（手机 CSS 宽仅约 427px，桌面布局约 1100px），会露出一截并可以左右滑动。
  现在电脑模式加载完成后会先量出页面自然宽度，按 视口宽/页面宽 一次性把 CSS zoom 缩到刚好铺满屏幕（下限 0.25），
  再叠加用户设置的缩放比例；不再迭代相乘（0.2.8 的迭代写法会把页面越缩越小直至空白，已废弃）。
- 真机验证：电脑模式 + 100% → 页面完整铺满无横向溢出；电脑模式 + 80% → 更小、内容更多。

## 0.3.0（2026-12-31 凌晨）

- **客机分辨率可选**：设置 →「客机显示 → 分辨率」，默认 **1280×720 横屏**，另有 1600×900 横屏、1920×1080 横屏、720×1280 竖屏、1080×1920 竖屏。启动客机时直接按选定值下 `androidboot.redroid_width/height`，dpi = 手机密度 × (客机短边/手机短边) 保持与手机相同的逻辑大小；修改后提示「立即重启 / 稍后」，立即重启即用新分辨率重开客机。实测 720×1280 竖屏可用（手机跟着转成竖屏，悬浮球正常）。
- **导航键（返回 / 主页 / 最近任务）**：
  - 挂机页：预览图下方、日志上方新增一排「返回 / 主页 / 最近任务」按钮。
  - 全屏控制页（GuestScreen）：可拖动的**悬浮球**（☰），点一下展开「返回 / 主页 / 最近 / 侧边」四个键，再点收起；拖到任意位置；面板/小球自动限制在屏幕内。
  - 点「侧边」切到**右侧纵向栏**（返回 / 主页 / 最近 + 一个小的「悬浮」键切回悬浮球）：画面自动缩到侧栏左边，不遮挡画面（SurfaceView 加 rightMargin）。
  - 设置页「导航键」可配：挂机页按钮 开/关、控制页按键 悬浮窗/侧边栏/关闭，存在 SharedPreferences（alas_ui: nav_hangar / nav_guest）。

## 0.4.0（2026-12-31 凌晨）

**ALAS 不再打进 APK，首次使用时从 GitHub 拉取。**

- 首次启动（`AlasProot.ensureAlas()`）：在 proot 里 `git clone --depth 1 https://github.com/LmeSzinc/AzurLaneAutoScript.git` 到
  `/storage/emulated/0/Android/data/com.droidbox.app/files/alas-src`（= 手机「Android/data/com.droidbox.app/files/alas-src」，用户可见），
  再 bind 成 proot 的 `/opt/alas`。失败自动重试（最多 4 次），成功后日志 `ALAS cloned from GitHub`。约 455MB，实测 20~90 秒（看网）。
- rootfs 里删掉了 /opt/alas 的源码（只留空挂载点），体积 463MB → 320MB，APK 1245MB → 1101.6MB；`/opt/alas-seed/config/` 里保留种子 alas.json 与 deploy.yaml。
- 旧版已经配好的 ALAS 配置：升级解包前会先把旧 rootfs 的 `opt/alas/config/*.json` 抢救到 `files/alas/rescued-config`，clone 完再复制回 `alas-src/config`。`deploy.yaml` 没被改过就补一份 seed（Repository=github、AutoUpdate=true、EnableReload=true、CheckUpdateInterval=5、AutoRestartTime=03:50）。
- **DNS**：proot 里 `/etc/resolv.conf` 原本是空的 → 域名解析不了（`git clone` 报 Could not resolve host）。现在每次启动写入：只取 IPv4 DNS（跳过 `fe80::…%wlan0` 这类链路本地 v6，glibc 连它要卡死）+ `223.5.5.5` / `119.29.29.29` + `options timeout:2 attempts:2`；`/etc/hosts` 空则补 `127.0.0.1 localhost`。

**ALAS 自带更新器**

- 真机验证：WebUI 启动日志 `Add task <check_update (delay=300)>`、`Add task <schedule_update (delay=86400)>`、`git fetch origin master` → `[ success ] No update`，更新页不再有「更新模块未启用」的警告。
- ⚠️ Android SELinux 不允许 app 建硬链接（Java 的 `Files.createLink` 也抛 AccessDenied）→ glibc 的 `sem_open` 报 EACCES（它不是普通 open：会在 /dev/shm 建临时文件再 link() 到 sem.NAME）→ ALAS gui.py 顶层的 `multiprocessing.Event()` 起不来。
  所以加了一个**外部启动器** `/opt/alas-run/gui_with_reload.py`（ALAS 源码不动）：fork 子进程跑 `gui.func(ev)`，`ev` 是 `threading.Event` 子类，`set()` 时通过 pipe 通知父进程 kill 并重新 fork（等价于 gui.py 自己的 EnableReload 循环），日志显示 `[Reload] True`。
- 另：proot 增加 `-b <files>/alas/shm:/dev/shm`（multiprocessing 需要，虽被 SELinux 挡住硬链接）。

## 0.4.0 附：清理

- 卸载了宿主机上的 DroidDeck Launcher（com.droiddeck.launcher v0.8.0）并删了 /sdcard/Download/DroidDeck，腾出 ~84G。

## 0.4.1（2026-12-31 凌晨 02:00）

ALAS 源码获取更稳：**GitHub 直连失败会自动换镜像；也可以在设置里导入源码包。**

- `AlasProot.ALAS_MIRRORS`：`https://github.com/LmeSzinc/AzurLaneAutoScript.git` → `https://gh-proxy.com/<github url>` → `https://ghproxy.net/<github url>`，每个源最多试 2 次（`--depth 1`），全部失败才报错。真机测过：GitHub 直连约 2.5 分钟；ghproxy.net 镜像约 45 秒克隆完成（gh-proxy.com 当时慢/断）。
- 设置页新增「ALAS 源码」卡片：
  - 状态：未安装 / 已安装 · GitHub / 已安装 · 导入 xxx.tar.gz（来源记在 `files/alas-source.txt`）
  - **重新拉取**：停掉 ALAS 控制台 + OCR → 重新 clone（走镜像链）→ 还原配置 → 重启控制台，WebView 自动刷新
  - **导入源码包**：选手机里的 `.zip` 或 `.tar.gz`（GitHub 的 AzurLaneAutoScript 仓库 ZIP / 本地 tar 包都行，自动剥掉外层目录，找 `gui.py`），解到 `Android/data/com.droidbox.app/files/alas-src`，配置保留（alas.json / deploy.yaml 自动补种），然后重启控制台
- 真机验证：导入 alas-src-test.tar.gz（144MB，8023 个文件）110 秒内完成并重启 WebUI 200；重新拉取 → `ALAS cloned from GitHub` → WebUI 200。

## 0.4.2（2026-12-31 凌晨 02:40）

修两个从 0.3.x 就存在、0.4.0 之后才被注意到的 WebUI 显示问题。根因都是 **rootfs 里装的 PY 包版本与 ALAS `requirements.txt` 不一致**（ALAS 锁 `rich==11.2.0`、`pywebio==1.6.2`，rootfs 里之前装的是 `rich 15.0.0`、`pywebio 1.8.4`）：

1. **日志面板一直空白**（ALAS 网页「日志」区打开后什么都没有）：rich 15 的 `Console.capture()` 不再把内容记进 `record_buffer`，`RichLog.render()` 拿到的 HTML 是空串 → `put_log` 一直 append 空。换回 `rich==11.2.0` 后 `render()` 返回 128+ 字符的表格 HTML，日志区正常刷出来（真机实测 `START` / `Start scheduler loop` / 检测设备等全显示）。
2. **左上角「运行中」前的黑方框**：那是 pywebio 的 `.spinner-border`，pywebio 1.8.4 升级了 Bootstrap（v5）但 ALAS 的 `alas.css` 只给 `--loading-border--` 容器设了 `border`（不带圆角、不带旋转动画）→ 1.8.4 下 `.spinner-border` 的样式被覆盖错位成方框。换回 `pywebio==1.6.2` 后变成正常的绿色圆形转圈。

- 打包：`rich` 15.0.0 → 11.2.0（`pip download rich==11.2.0` 解压替换）；`pywebio` 1.8.4 → 1.6.2（从 sdist 拷 `pywebio/`，建最小 dist-info）。rootfs 资产 `rootfs.id` = `alasdroidbox-rootfs-8-20261231`，大小 318859681 B；APK 1100633197 B（versionCode 24）。
- 真机验证（0.4.2，装上后首次解包 8s）：WebUI 状态图标转圈正常，点「启动」日志立即刷出；调度器 02:38 起来并进入设备检测；更新器日志 `git fetch origin master` 照常。

## 0.4.3 ~ 0.4.5（2026-12-31 凌晨 03:00–04:00）

**0.4.3 — 修「改了配置不生效」**：`AlasProot.seedConfig()` 每次启动都把 `files/alas/rescued-config/alas.json`（解包 rootfs 前的备份）覆盖回 `alas-src/config/alas.json`，把用户（和 ALAS 自己）在控制台里改的配置冲掉了，于是 Serial 一直被改回 192.168.3.222:5555（手机自己）→ 调度器卡在 `DETECT DEVICE`。现在 rescued-config 只在目标文件不存在时才还原，已存在的配置一律不动。

**0.4.4 / 0.4.5 — 挂机页的「开始挂机 / 停止挂机」改为直接操作 ALAS 页面自己的调度器按钮**

以前挂机页的按钮是另起一个 `/opt/alas-run/runner.py` 进程去跑调度器（程序自己直接调 AzurLaneAutoScript().loop()），跟 ALAS 页面（WebUI）里点「启动」出来的调度器是两个互不相干的进程，所以两边状态完全对不上。

现在：
- 挂机页的 **开始挂机 / 停止挂机** 就是去点 ALAS 页面上的那个「启动 / 停止」按钮（WebView 里 `evaluateJavascript` 找 `#pywebio-scope-scheduler_btn button` 并 `.click()`；若当前不在总览页，会先点菜单里的「总览」再点）。
- 挂机页的 **ALAS 调度器 运行中/已停止** 直接读 ALAS 页面头部状态 `#pywebio-scope-header_status` 的「运行中 / 闲置」文本（每秒检查一次，同一份状态来源）。ALAS 页面点「启动/停止」后，挂机页最多 1–2 秒内跟着变。
- 应用启动后会自动把 ALAS 页面（隐藏的 ALAS tab 的 WebView）提前加载好，所以一进挂机页就能控制。
- 0.4.5：去掉了直接走 WebSocket 的 alasctl.py（轮询会每次新开会话，ALAS 日志里刷出一堆 `RuntimeError: Cannot call "send" once a close message has been sent`）；现在全程用 WebView 那一个会话，日志干干净净。rootfs.id = `alasdroidbox-rootfs-10-20261231`。

真机验证（0.4.5）：挂机页点「开始挂机」→ 2 秒后日志「已开始挂机（ALAS 调度器运行中）」，ALAS 页显示 运行中 + 停止按钮 + 日志滚动、游戏启动；ALAS 页点「停止」→ 挂机页立即变「已停止」、开始挂机按钮恢复可点。

## 0.4.6 ~ 0.4.9（2026-12-31 凌晨 04:20–04:35）挂机页/控制页/设置页 UI 改版

- **挂机页**：横屏两列 —— 左列：16:9 客机预览 → 导航键（图标，顺序 最近任务(□) / 主页(○) / 返回(◁)，返回在最右）→ 一行「ALAS 调度器 状态 + 开始挂机 / 停止挂机」；右列：日志。竖屏单列同样顺序（预览 / 导航键 / 控制行 / 日志）。设备信息卡从挂机页移到设置页（运行状态）。
- **日志双标签**：「应用」= 本 app 的输出（带 HH:mm:ss 时间）；「ALAS」= 直接尾随 ALAS 自己的 `log/<日期>_alas.txt`（调度器自己的日志，每秒刷新）。不显示 ALAS 进程 stdout 的杂音（[ocr] / RuntimeError 等）。
- **控制页（GuestScreen）导航**：悬浮球 ☰ 可拖动、点一下后**小球位置不变**，屏幕底部中央弹出横向按键条（□ ○ ◁ 侧边）；「侧边」切换到侧边栏模式：按键铺满整个右侧边缘（竖排，□ ○ ◁ 各占 1/3 高度 + 底部「悬浮」），画面右缩不遮挡。
- **设置页重排**（顺序：ALAS 控制台 → 挂机页 → 客机 → ALAS 配置 → 运行状态 → ALAS 源码 → 关于）：
  - 「桌面版网站」胶囊开关（= 旧显示模式 auto/desktop）、「缩放比例」保持可点选择；
  - 「导航键」胶囊开关（挂机页按钮）、「控制页导航键」（悬浮窗/侧边栏/关闭）；
  - 「客机」：分辨率 + 查看客机画面 / 重启客机按钮；
  - **「ALAS 配置」新增「把 ADB 地址写入 ALAS 配置」按钮**：把 `Alas.Emulator.Serial=127.0.0.1:5566`、`ScreenshotMethod=ADB`、`ControlMethod=MaaTouch` 写进 `Android/data/com.droidbox.app/files/alas-src/config/alas.json`（`org.json` 读写），状态行显示当前配置里的 Serial；调度器运行时需停止后重新开始挂机才用新地址。
  - 胶囊开关是自绘的 `ToggleView`（胶囊形，开=青色）。
- 横竖屏切换时挂机页会按当前方向重建（onConfigurationChanged → rebuildHangarPage）。
- APK: outputs/ALAS-Droidbox-0.4.9.apk（versionCode 31，rootfs 仍是 rootfs-10）。真机验证：横屏两列、竖屏单列、日志标签切换（ALAS 标签显示调度器日志）、开始挂机 1 秒内响应、悬浮球/底部按键条/侧边栏均正常。

## 0.5.0 / 0.5.1（2026-12-31 凌晨 05:00–05:10）

**挂机页日志**
- 高亮：时间戳灰蓝、`INFO` 青色加粗、`WARNING` 琥珀、`ERROR/CRITICAL/Traceback/失败` 红色整行，DEBUG 灰；应用日志的时间戳同样变暗。
- 「日志省略日期」胶囊开关（设置 → 挂机页；存 `alas_ui: log_no_date`）：开 = ALAS 日志只显示 `时:分:秒`，去掉 `yyyy-MM-dd`。
- 自动滚动规则：日志视图在底部时才跟随新日志滚到底；用户往上翻看时位置不动，翻回底部后恢复跟随（`ScrollView.setOnScrollChangeListener` 判断，切换日志标签时回到跟随）。
- 防日志过多：每次只显示最后 300 行（`LOG_MAX_LINES`）；应用日志缓冲 6 万字符截半；ALAS 日志只读文件最后 40KB。

**设置页**
- 卡片顺序：运行状态（客机 / ADB / ALAS WebUI / OCR / 调度器）→ ALAS 控制台 → 挂机页 → 客机 → ALAS 配置 → ALAS 源码 → 关于。「运行状态」移到标题正下方。

**ALAS 页（WebView）**
- 桌面版 80% 缩放下面空一大块：CSS `zoom` 会把布局盒子一起缩小 → 加补偿：`html.style.width = 100/z vw`、`minHeight = 100/z vh`，并注入 `#alas-zoom-fix` 样式让 `body` 和 `#pywebio-scope-ROOT` 的 100vh 变成 `100vh * (1/z)`；桌面 Chrome 与真机都验证 80% 铺满整屏。
- 导出配置用不了：pywebio 的下载走 FileSaver → 创建 `<a download href=blob:>` 并 `dispatchEvent(click)`，WebView 的 DownloadListener 拿不到文件名也没触发保存。改为在 `onPageFinished` 注入 `JS_SAVE_HOOK`：重写 `HTMLAnchorElement.prototype.dispatchEvent/click`，拦截带 `download` 的 blob:/data: 链接，读出数据交给 Android 的 `AlasSave.saveDataUrl` 存到 `Download/<文件名>`，并弹 Toast「已保存到 下载/alas.json」。真机验证导出 alas.json（59105 字节，合法 JSON）。
- 0.5.1：访问「管理」等 `?app=manage` 页面时调度器状态轮询不再把页面强行跳回首页（检测 URL 的 app 参数，`otherapp` 时跳过；开始/停止挂机若当前不在 index 页会先点页面里的「返回」）。

## 0.6.0（2026-12-31 05:45–05:55）改名 DroidAlas，加仪表盘 / 保活 / 看门狗

- **改名**：应用名 `DroidAlas`（原 ALAS Droidbox），图标换成安克雷奇（Anchorage）Q 版小人（`res/mipmap-*/ic_launcher.png`，源图取自碧蓝航线 BWIKI 安克雷奇Q版立绘）。APK 名 `DroidAlas-0.6.0.apk`。
- **仪表盘**（挂机页控制行下方）：从 ALAS 日志的 OCR 行增量解析并显示 ——
  石油 `[OCR_OIL]`、物资 `[OCR_COIN]`、行动力 `Action points: a(t), oil`（显示 a/t）、宿舍食物 `[OCR_DORM_FILL] x/y`、演习 `[OCR_EXERCISE_REMAIN]`、大舰队 `[OCR_GUILD_OPERATIONS_PROGRESS]`；右上角显示日志最后写入时间。每 1.5s 增量扫描 ALAS 的 `<日期>_alas.txt`（最多读 8MB/轮，按换行对齐）。日志验证数据（12 月）：石油 8000–10000、物资 22–55 万、宿舍食物常年 95k/96k。
- **日志**：标签顺序改成 ALAS 在前、应用在后（默认 ALAS）；标签栏右侧加了「自动滚动 开/关」按钮（存 `alas_ui: log_follow`，默认开；开=有新日志就滚到底，关=保持当前位置）。
- **诊断导出**（设置 → 诊断）：一键把 ALAS 的 log/*.txt、log/error/ 下的报错截图和本应用日志打成 `Download/DroidAlas-logs-yyyyMMdd-HHmm.zip`，真机验证 11 个文件 1.5MB。
- **后台保活**：设置页新增「后台保活」卡片：显示电池优化白名单（已加入/未加入）、后台限制（受限制/不受限制）、自启动（手动确认）、悬浮窗权限、通知权限，每行带「去设置」按钮跳对应系统页（电池白名单直接弹系统授权框；自启动尝试 MIUI/华为/OPPO/vivo/三星的厂商页，找不到就跳应用详情）。
  - 无声音频保活：前台服务（mediaPlayback）+ 循环播放 res/raw/keepalive.wav 静音；悬浮窗保活：2×2 像素透明悬浮窗（TYPE_APPLICATION_OVERLAY）；两者任选，存 `alas_ui: keep_audio / keep_overlay`。真机验证服务启动、MediaPlayer 播放、关闭后服务停止。前台服务通知「DroidAlas 后台运行中」。
- **启动与自动化**：「启动后自动挂机」（ Alas 页面回报 idle 时自动点「开始挂机」）、「掉线自动拉起」看门狗（默认开）：调度器本应运行（用户点过开始且没点停止）却是 idle → 自动 schedClick("start")；连续两轮读不到状态 → 检查 `gui_with_reload.py` 进程，不在就重启控制台否则重载页面；每 30 秒一轮。为支持后台运行，tick 在 onStop 后继续跑（onDestroy 才停）。
- 代码：新增 KeepAliveService.java、res/mipmap-*/ic_launcher.png、res/raw/keepalive.wav；AlasProot.webuiAlive()。

## 0.6.1（2026-12-31 06:05）

**不点开操控不放声音**：访客的声音只在使用「操控页」（GuestScreen）时放出来。
- 实现：GuestScreen 加 `static volatile boolean visible`（onResume=true / onPause、onStop=false）；AlasActivity 的 tick 里 `syncGuestVolume()`：`ready` 后若 GuestScreen 不在前台 → 通过访客 adb（127.0.0.1:5566）执行 `cmd media_session volume --stream 3 --set 0`；进操控页 → 恢复成之前的媒体音量（先在 mute 前读 `settings get system volume_music_speaker`，默认 12）。
- 细节：访客开机完成后音量会被系统重置一次，所以只在 `ready`（开机+configureGuest 完成）后才应用，并在 `startAlasServices`/`restartGuest` 重置状态；静音状态每 20 秒重发一次以防被改回去。
- 真机验证：主界面时访客 STREAM_MUSIC streamVolume=0；点预览进操控页 → 变回 12；返回主界面 → 又变 0。日志 `guest-vol muted / unmuted to 12`。

## 0.6.2（2026-12-31 06:13）看门狗升级

看门狗 15 分钟内触发 ≥3 次（只计「调度器应跑却是闲置」的自动重启）→ 升级处理：
1. 用访客 adb 执行 `am force-stop <游戏包名>`；包名从 ALAS 配置 `config/alas.json` 的 `Alas.Emulator.PackageName` 读取（B 服/官服/日服等不同），读不到时退回 `com.bilibili.azurlane`。
2. 然后重启 ALAS 调度器：先点「停止」（清掉僵尸调度器，调度器已闲置时跳过），等停稳后再点「启动」，并把 `desiredRunning` 置回 true。
3. 升级后清空计数并进入 5 分钟冷却，冷却期内不再升级（只做普通的点启动）。
- 真机验证（06:18）：第 3 次触发时日志 `看门狗：15 分钟内第 3 次掉线，杀掉游戏 com.bilibili.azurlane 并重启 ALAS` → `已杀掉 com.bilibili.azurlane` → 重新点启动 → `已开始挂机`。
- 普通触发日志带计数：`看门狗：调度器已停止，自动重新开始挂机（2/3）`。

## 0.6.3（2026-12-31 06:20）开看门狗前提示配推送

- 打开「掉线自动拉起」开关（从关到开）时弹窗：「先在 ALAS 里配置推送服务」——提示到 ALAS 页配置里找「调试设置 → 错误推送设置（OnePushConfig）」按 onepush 格式填推送（如 pushplus），保存后再开；不配照样开「后果自负」。
- 按钮：取消（开关弹回关）／去 ALAS 配置（开关弹回关并切到 ALAS 标签）／仍要开启（写入 watchdog=true）。
- 真机验证：点开关弹窗出现；点「取消」后 pref 为 false；再点开关点「仍要开启」后 pref 为 true。
