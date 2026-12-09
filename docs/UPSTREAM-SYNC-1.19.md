# 同步 Omalauncher v1.19.0

2026-12-09，将上游 `v1.19.0`（`ede7540949dfbb0eae24870b8fd7d193515aa5e5`）
合入原 Standalone 提交 `f01edd4a1938cde178b14a70ee2c89b521ce74c0`。
使用合并提交保留双方历史，下次同步的共同基线推进到 v1.19.0。

## 合并范围

- 保留 Android 桌面、原生配置编辑器、系统听写，以及 Browser/Input 的独立输入处理。
- 保持 Linux/rootfs、终端、shell、agent、模型下载、设备同步和原版应用更新器的删除。
  同时清除上游新增的相关源码、构建任务和测试引用。
- 接入短信、系统与第三方通话历史、双击锁屏、面板商店、面板分享、启动动画、壁纸视差开关、
  中文商店、评分和社区展示，以及 v1.13–v1.19 的 Android 修复。
- OWL 对齐上游 30，保留 Android-only 编译检查。新电话、短信和剪贴板动作可以通过商店检查；
  Linux/终端/agent 能力仍在本地、商店和分享导入时统一拒绝。
- 面板编辑使用原生编辑器，分享使用现有无 AI 流程。商店 AI 星级仅展示目录元数据。
- 保留 `dev.omalauncher.standalone`、现有签名方式、数据目录和 ManagedFiles/Versioned 策略。

## 构建验证

JDK 25、OWL JDK 17、Gradle 9.9.3、SDK 37.1、build-tools 36.0.0、
NDK 30.0.16248370、CMake 3.22.1。

以下任务全部通过：

```sh
./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar
./gradlew :app:assembleFossDebug :app:lintFossDebug
./gradlew :app:assembleFossRelease
```

242 项 OWL 测试、330 项 Android 单元测试通过，包括宿主 JNI 对照测试；
1 项可选 Autobahn 测试因未启动外部测试服务而跳过。
宿主未开启 IPv6 回环，最终检查在仅启用本地回环的独立网络命名空间中离线运行；
未修改宿主网络配置，也未跳过或放宽网络测试。

更新了两份 CI 工作流的 SDK 版本，并成功运行主题刷新脚本，生成 Omarchy 4.6 的
颜色、默认壁纸和下载清单；清单只保留独立 Android 版使用的资源。

## 模拟器验证

使用既有 Android 17/API 37 模拟器的只读运行副本，ADB 明确指定 `emulator-5568`：

- 使用原始 1.12.0 Debug APK 建立 OWL 28 自定义组件及持久化值，再覆盖安装 1.19.0。
- 待旧版启动稳定后取样：升级前后 `home/layout.toml`、`style/style.toml`、自定义 OWL 文件
  及对应状态 JSON 字节一致；新版本界面继续显示保存值。
- ARM64/R8 Release 覆盖安装成功，三次冷启动均正常，界面继续显示旧 OWL 28 保存值。
- 已安装包为 versionCode 55 / versionName 1.19.0，锁屏服务和短信/通话权限声明存在；
  新权限未被自动授予。未发现 AndroidRuntime 崩溃。

未执行真机、实际短信收发/拨号或启用无障碍后的锁屏操作验证。
本地 APK 和校验值放在不纳入源码的 `dist/` 中；未推送或发布远端版本。
