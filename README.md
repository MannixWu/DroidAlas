# TinyAlas

TinyAlas 基于 [DroidAlas 0.6.3](https://github.com/MannixWu/DroidAlas)，内置适配过的 TinyDroid Android ARM64 宿主和 Android 11 运行时。应用包名为 `com.tinydroid.alas`。保留挂机面板、ALAS WebUI、OCR 和后台保活。当前为个人测试构建，手机端兼容性待验证。

[下载测试 APK](https://github.com/ReDawn2020/TinyAlas/releases/tag/tinyalas-v0.6.3-preview.2) · [查看已验证项和已知限制](docs/tinydroid.md)

## 预览版更新

版本号 40 修复了客机桌面、日期和设置页中文显示为方框的问题，保留 39 版的 ADB 端口自动切换。可覆盖安装同签名旧版，重新启动客机即可，无需清除数据或重新导入游戏。字体随 APK 提供，详见 [Noto Sans SC 许可](docs/NotoSansSC-OFL.txt)。

## 首次使用

1. 在 Android 11 或更高版本的 ARM64 设备上安装发布页中的 `TinyAlas-0.6.3.apk`。原版可以保留，请先停止原版，避免争用本机端口。两个应用各自保存数据，原客机的游戏、存档和 ALAS 配置不会自动迁移。
2. 首启解包 TinyDroid 和 ALAS 环境，联网从 GitHub 拉取 ALAS 源码。如果网络受限，可在“设置 → ALAS 源码”导入可信的上游源码压缩包。首次解包和游戏资源需要额外的可用空间。
3. 停止调度器，在“设置 → TinyDroid → 导入游戏 APK”选择可信的单文件 ARM64 游戏 APK。确认后重启客机。游戏本体、资源和账号均未打包。每次只挂载一个 APK，导入新包会替换上一次的挂载文件，运行数据单独保存。
4. 点击挂机页预览进入全屏。先选中客机内的输入框，再使用悬浮菜单或侧边栏的“文字”按钮。自绘输入框可能不响应。当前支持单指触控、按键及文字，FrameBus 模式无游戏音频。
5. 在 ALAS 页面核对游戏包名。默认使用国服 `com.bilibili.azurlane`，截图和控制均为 `ADB`。客机优先复用上次端口，首次默认使用 `127.0.0.1:5566`。端口被占用时自动换用空闲端口，并同步默认配置或上次由应用写入的地址。请在设置页查看实际地址。导入其他设备的配置后，可点“设置 → 把 ADB 地址写入 ALAS 配置”，再重启调度器。

## 常见问题

- **通过应用下载的官方 ALAS 能跟随备用端口吗？** 能。启动 WebUI 前会检查下载目录中的 `alas-src/config/alas.json`，只同步默认地址或上次由本应用管理的地址。同步不会改变截图和控制方式。其他命名配置、另一个应用或电脑上独立运行的 ALAS 需要另外设置。手动点“把 ADB 地址写入 ALAS 配置”还会把截图和控制设为 ADB。
- **游戏在厂商标志后黑屏怎么办？** 先确认黑屏时能否用悬浮键返回客机桌面。可在客机桌面打开设置，在“游戏画面 (OpenGL)”下临时选择“处理器”，完全退出游戏再打开。软件渲染会较慢，测试结束后可改回“自动”。仍有问题时请保留黑屏时段的宿主日志，并遮住隐私信息。端口修复尚未验证能解决游戏黑屏。

## 运行边界

- 预览和全屏通过私有 FrameBus 连接。原版 ALAS 通过回环 ADB 访问客机。WebUI 和 OCR 分别使用本机 22267、22268 端口。
- TinyDroid 通过应用自身权限运行，客机 ADB 默认使用客机内的 UID 0。其他本机应用也可能连接回环端口。仅在可信设备上使用，不要转发这些端口。默认关闭统计上报和登录扫描。
- ALAS 源码和配置位于 `Android/data/com.tinydroid.alas/files/alas-src`。更新、重装或清除应用数据前请单独备份重要配置。应用私有目录内的客机数据随卸载删除。
- [构建、测试和后续优化](docs/tinydroid.md) · [上游原始说明和组件来源](docs/DroidAlas-0.6.3.md) · [上游开发记录](docs/CHANGELOG.md)

## 组件和使用范围

TinyDroid 的 LICENSE、NOTICE、NOTICE-runtime 和 Android 组件声明随运行时一起打包。上游声明涉及非商业用途、产品集成和自动化使用限制。此预发布构建仅供个人非商业兼容性测试。使用前请核对各组件许可、上游使用约定和游戏服务条款。

- [Tinydroid](https://github.com/zhinea/tinydroid) 的宿主使用 Android ARM64 预编译版本，通用运行时取自 v0.11.5。
- [AzurLaneAutoScript](https://github.com/LmeSzinc/AzurLaneAutoScript) 由设备在运行时获取。
- PRoot、OCR 和 Ubuntu 环境沿用 DroidAlas 及 [ALAS-AOS](https://github.com/Shinarin/ALAS-AOS) 的相关组件。应用图标沿用 DroidAlas，原作者与游戏方保留相应权利。
