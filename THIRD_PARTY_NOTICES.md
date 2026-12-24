# 第三方组件与来源

## Xposed API 82

`libs/xposed-api-82.jar` 是 Xposed API 的编译期依赖，不把 Xposed / LSPosed 框架实现打包进 APK。

- 上游：[rovo89/XposedBridge](https://github.com/rovo89/XposedBridge)
- API 文档：[api.xposed.info](https://api.xposed.info/)
- 许可：Apache License 2.0；随附完整许可与上游 NOTICE，见 `libs/licenses/`。
- 本仓库 JAR 的 SHA-256：`f48c635f1c7469fdec0e00ad2ea0b7a6b2f5b55065784a35b7ca3a84615e8e25`。

## Android 与构建工具

Android SDK、Build Tools、NDK、JDK 和 LSPosed 由使用者另行准备，保留其上游许可，不包含在本源码仓库中。ARM64 库使用 NDK 提供的 C++ 运行库，相关许可见随附 Android NDK libc++ / libc++abi 文本。

构建脚本同时将项目完整许可、本说明和 `libs/licenses/` 内的全部上游许可/NOTICE 原文放入 APK 的 `assets/mistep/licenses/`，使单独取得 APK 的接收者也能获取相关声明。该目录内 `SOURCE.txt` 标明项目源码位置；源码 ZIP 另附同样的许可与依赖资料。

本项目包含对系统接口和行为的适配，未上传小米、锤子等厂商 ROM、APK、反编译类或研究采集材料。产品名、服务名与商标属于各自权利人。

## OneStepLite 传送门适配

小米 ContentCatcher、传送门、原生拖动输入交接和 AICR 识字协议的适配依据
OneStepLite `v1.1.4`（`ca1082c7544e7ec256a2b6d496381a9200cf91b5`）。
另核对 `11f3d91d85620c66c1e79419c38edb2f44690ac4` 的临时媒体清理改动。
原作版权归 JIUSIS 及相关贡献者。Mi Step 使用自己的工作区、分词面板与
拖放投递，新增澎湃 OS 2 `InputChannel` 入口及原触摸和任务身份校验。
涉及 OneStepLite 的移植部分保留
`LicenseRef-OneStepLite-NC-SA-1.0`，[上游源码与许可](https://github.com/ZeroHomers0/OneStepLite/tree/ca1082c7544e7ec256a2b6d496381a9200cf91b5)。

## Mi Step 自有内容

Mi Step 原创部分采用 [Mi Step 非商用共享源码许可 1.0](LICENSE)，
详见 [许可说明](docs/许可说明.md)。该许可不重新授权上述第三方组件，
不限制第三方许可已授予的权利，也不改变其著作权和商标归属。
