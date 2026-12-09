# G-Update

只做一件事的 Android App：盯着 GitHub 仓库，告诉你跟的软件出了新版本。

这个仓库前身 fork 自 [KeiOS](https://github.com/hosizoraru/KeiOS)，但 `gupdate` 分支上跑的**不是** KeiOS，而是从它的「GitHub 版本追踪」模块里独立重写出来的精简 App：去掉系统工具、BA 内容页、Droid 源管理、MCP 服务，只留下追踪列表、StarList 导入、检查与通知。

- 包名 `com.gupdate.app`，minSdk 26 / targetSdk 35，当前 1.12.13（versionCode 41）
- 零第三方依赖，不用 Gradle，自建 aapt2 / javac / d8 / zipalign / apksigner 构建链，APK 约 190 KB
- 与 KeiOS 的导出文件双向互通：`keios-github-tracks-yyMMdd-HHmm.json`

## 下载

[Releases](https://github.com/shinnaluo/G-Update/releases) 里 `v1.x.y` 标签下的 APK。签名证书自 1.10.0 起未变，可覆盖安装。

## 文档

- [功能、构建、目录、已知问题](gupdate/README.md)
- [逐版本变更与取舍理由](gupdate/docs/说明.md)
- [本版发布说明](gupdate/RELEASE.md)

## 代码在哪

全部在 `gupdate/` 下：`src/com/gupdate/app`（36 个类）、`res`、`test`、`AndroidManifest.xml`、`build.sh`。

## 与上游的关系

`master` 分支保持与 `hosizoraru/KeiOS` 一致（当前 23618a3，release v1.19.0），只用于比对上游改动。G-Update 自己的东西全部在 `gupdate` 分支，不进 `master`。

原项目 KeiOS 采用 Apache-2.0，本仓库保留其 `LICENSE` 与 `NOTICE`。
