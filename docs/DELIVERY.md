# Omalauncher Standalone 交付记录

本分支基于 Omalauncher v1.12.0，固定基线
`9e1e012b8e9d96b0d8939cc222a3ed1df30b2537`。检出目录为
`/home/hack/dev/miniDesktop`，分支为 `android-standalone`。
使用 `git diff 9e1e012..HEAD` 查看完整实现；本次没有推送、发布或创建远端 PR。

## 源码范围

删除手机端 Arch/rootfs、Proot、软件包管理、Wayland/Linux 窗口、终端/PTY/Ghostty、
guest 桥接、ComputerLink/DeviceSync、完整 Files、产品内 agent 和语音对话。
删除自带 ASR/TTS 模型及下载/设置、Play 与 GitHub 原版应用更新器、原版产品公告、
相关 JNI、资源、依赖、脚本和 CI 步骤。保留 MIT 和适用的上游归属。

保留 Android 桌面、抽屉、启动与快捷方式、文件夹/页面/网格/手势、主题/壁纸、
OWL 原生渲染、Canvas/图表/动画/3D/Shader、HTTP/HTTPS、WebSocket、请求头、JSON、
写入请求、Android 手机数据源和系统听写。原生库保留 `scene3d/mesh3d`、`pixels`、`aap`；
APK 还包含 Compose 的 AndroidX 图形库。

配置编辑器直接读写新应用 `filesDir` 中的 OWL、主题、style 和布局，使用原子保存，
保留错误反馈、状态保存及文件热重载。通用 `ManagedFiles`、`Versioned` 等机制保留。
`HomeInput` 承接 Browser/Input 的触摸、焦点、返回键、锁定和键盘避让。
修复首次选择默认桌面时新旧 MainActivity 交错导致 Browser 计时器被错误暂停的问题。
Browser 保留 HTTPS 范围、`js:true`、DOM storage 和前后台/熄屏暂停恢复；未增加 JS 桥接。

OWL 语言级别为 **28（本分支）**。Linux/guest/agent 源、动作、软件包依赖和 keybar
不再受支持。商店安装/更新、分享导入、本地加载共用最终编译器检查，包含 optional 源、
隐藏分支、点击动作和旧 Linux 应用键。上游组件元数据只作提示，实际文件仍会编译校验。
普通 Android 应用动作、网络能力和兼容卡片继续可用。

## 验证

工具链使用 Gradle 9.9.2、JDK 25，OWL 的 JVM toolchain 为 JDK 17；compile/target SDK 37、
NDK 30.0.16248370、CMake 3.22.1。开发环境在
`/home/hack/dev/minidesktop-android/env.sh`，未修改 nix-config。

最终执行的命令、测试数量和 APK 校验见下方交付产物记录。
宿主关闭了 IPv6 loopback，两个原有 WebSocket 用例在宿主首次失败；在独立网络命名空间
启用 `::1` 后，使用原测试完整通过，未修改宿主网络、跳过这些测试或放宽断言。
唯一未执行的可选 Autobahn 外部服务测试会在记录中单独列出。

专用 KVM 模拟器为 Android 17/API 37 Google APIs x86_64，支持 ARM64 转译。
ADB 操作均指定 `emulator-5568`，未操作真实设备。

- 全新初始化、主题首次启动、系统默认桌面选择通过；原版与新包同时出现在选择器。
- 默认 OWL、天气网络数据、抽屉搜索并启动 Android Settings 通过。
- 本地 HTTP GET/自定义请求头/JSON、POST、WebSocket 收发/echo 通过。
- 原生 Input 输入、键盘避让、`persist` 状态写入通过。
- Browser 网页输入、`js:true`、DOM storage 通过。修复后重新从首次默认桌面选择进入，
  页面正常显示。计数器在后台和熄屏保持不变，返回/亮屏后继续增长。
- 原生编辑器实际打开、修改、保存 OWL，编译结果更新，桌面显示 `EDITOR-SAVED`，热重载通过。
- Tokyo Night 切换 Vantablack 并写回 style；整机重启后布局和 style 文件哈希不变，
  `persisted-smoke` 状态保留，默认桌面身份保留。
- Chrome 新标签页快捷方式实际固定到桌面，图标拖拽成文件夹，从文件夹启动快捷方式成功。
- 上游商店目录加载、兼容 `simonschubert/today` 安装通过；不兼容条目显示原因。
  用模拟旧版本记录触发 `today 1.15 → 1.16`，真实下载/编译/校验/版本记录更新通过。
- 完整分享 URL 手动粘贴导入通过；ACTION_VIEW 的 widget extra 路径通过。
  含终端点击动作的分享无安装按钮并显示不支持原因；本地 optional cmd 同样明确拒绝。
- Release 的二维码图片分享成功打开系统分享面板；URI 为新应用自己的
  `content://dev.omalauncher.standalone.files/share/clock-qr.png`。
- ARM64 Release/R8 实际安装，最终包连续三次冷启动无崩溃，原生 3D `canyon run` 示例正常渲染。
- 原版官方 APK 安装于同一专用模拟器，未启动原版。原版测试哨兵文件 SHA-256 始终为
  `a31d7121a20032957a9cee23f3ab727703ebeb68a67259cc5c8fda660669e6ec`，新包操作未改变它。

系统听写已实际显示麦克风授权，并调用系统识别器：设备端缺少 en-US 模型时转向
系统常规识别器及在线后备。未验证实际音频转写准确率；模拟器没有注入语音音频。
没有应用自带模型下载、agent 会话或新增 TTS 接口。

## 直接限制

- 含被删除能力的旧卡片不兼容；动态 launcher 目标须能静态确定为支持的原生页面，
  `page:` 动态页码保留。动态外部数据给出的无效文件路径或旧键会明确报错。
- 上游域名的 App Links/网页显式原版包名不能保证自动唤起独立包。
  保留原分享格式，可从桌面菜单“导入组件链接”粘贴导入，也可使用显式 ADB ACTION_VIEW。
- 本阶段只手动安装 APK，不检查原版应用版本；兼容社区组件的更新继续工作。
- 没有真机测试或实际语音转写测试；可选 Autobahn 服务未启动。

## 安装产物

APK、SHA256SUMS、签名证书指纹、构建日志和选定截图保存在仓库 `dist/`。
`dist/` 是本地交付目录，不纳入源码提交。此处的 APK 是本任务独立 Android Debug
测试证书签名，Release 仍经过 R8；不使用上游发布密钥。

安装 ARM64 FOSS Release：

```sh
adb install -r dist/omalauncher-standalone-1.12.0-foss-arm64.apk
```

如连接多台设备，在命令中添加明确的 `-s <serial>`。版本、最终 SHA-256 和检查结果由
`dist/BUILD-RESULTS.md` 记录。
