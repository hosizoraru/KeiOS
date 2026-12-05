# G-Update

只做一件事的 Android App：盯着 GitHub 仓库，告诉你跟的软件出了新版本。

从 KeiOS 的 GitHub 版本追踪模块独立重写，去掉系统工具、BA 内容页、Droid 源管理，保留追踪列表、StarList、检查与通知。零第三方依赖、不用 Gradle，自建 aapt2 / javac / d8 / apksigner 构建链，APK 约 175 KB。

- 包名 `com.gupdate.app`，minSdk 26 / targetSdk 35，当前 1.12.2
- 与 KeiOS 导出文件双向互通：`keios-github-tracks-yyMMdd-HHmm.json`

## 功能

- 版本追踪：GitHub 仓库 / Release 检测，稳定版与预发行分开计数，失败单列。默认已安装优先排序。
- 包名绑定：安装包文件名常与 App 名不符（`EdgeX-16-2.6.0.apk` vs `Edge`），绑定走「已安装应用 + 相似度打分」，≥55 分标 ★ 推荐。
- 版本比较：数字段逐段比、缺段视 0，`16-2.6.0` 与 `2.6.0` 判同。
- 检测：打开即静默检查一次，手动下拉才出通知；API 为主，额度耗尽自动降级 Atom 兜底，ETag/304 缓存。
- 通知：独立渠道 + 单项目通知，HyperOS 焦点通知 / 超级岛按能力开关。
- 下载：内置 DownloadManager，未授权先引导，回来自动续下，多 APK 按架构打分。
- StarList：我的 stars / 他人公开 / 分类链接，四档质量判定，已追踪不列出，筛后批量导入。
- 主题：深色 / 浅色 / 跟随系统。权限体检：逐项检测一键跳设置。

## 构建

需要 JDK 21、platform-35、build-tools 35，路径常量在 `build.sh` 顶部：

```
bash build.sh
```

输出 `G-Update-<version>.apk`。签名 keystore 不入库（发布私钥不应公开）。

## 目录

```
src/com/gupdate/app/   28 个类，无第三方依赖
res/                   布局、drawable、深浅两套颜色 token
AndroidManifest.xml
build.sh
docs/说明.md           逐版本变更与取舍理由
```

## 已知问题

- 日期后缀型 tag（`v2.6.0-20240101`）会永久报可更新，尚未修。
- Atom 兜底期间拿不到预发布标记与附件。
- 界面无真机验证，浅色模式风险最高。
