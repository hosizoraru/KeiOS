# G-Update

把 KeiOS 的「版本追踪」单独拿出来做的一个小 App：**只保留 GitHub 版本检测**，去掉 StarList 之外的平台源、后台服务、账号体系与 Miuix 依赖。

零第三方依赖、不用 Gradle，自建 aapt2 / javac / d8 / apksigner 构建链，APK 约 180 KB。

- 包名 `com.gupdate.app`，应用名 G-Update
- minSdk 26 / targetSdk 35
- 可直接导入 KeiOS 导出的 `keios-github-tracks-*.json`（format v4）
- 当前 1.12.6

## 它能做什么

- 跟踪任意 GitHub 仓库的 Release，比对本机已安装版本，告诉你谁该更新
- 检测优先走 `releases.atom`（免费），只有真出现新 tag 时才花一次 API 额度
- 支持预发布版本、忽略某个版本、多 APK 自动挑选（架构、包名、大小综合打分）
- 内置下载（DownloadManager）+ 安装前体检：minSdk、签名、包名不一致都会先说清楚
- HyperOS 焦点通知（超级岛）三档行为，可用「通知测试」验证机型是否支持
- 深色 / 浅色 / 跟随系统；整页自绘弹层，不依赖系统 AlertDialog 的白底

## 构建

需要 JDK 21 与 Android SDK（platform 35 + build-tools 35）：

```
bash build.sh                 # 产出已签名的 G-Update-<version>.apk
GUPDATE_UNSIGNED=1 bash build.sh   # 只出未签名包，给 CI 用
```

`build.sh` 顶部三个路径可用环境变量覆盖（`JAVA_HOME`、`ANDROID_SDK_ROOT` / `ANDROID_HOME`、签名口令 `GUPDATE_KS_PASS`）。

`gupdate` 分支每次 push 都会跑 `.github/workflows/build-gupdate.yml`：先跑逻辑测试，再用 `GUPDATE_UNSIGNED=1` 编一遍未签名包，完整记录写到 `ci/build-log.txt`（不需要进 Actions 页面就能看）。

## 目录

```
src/com/gupdate/app/   28 个类，无第三方依赖
res/                   布局、drawable、深浅两套颜色 token
test/                  纯 JVM 测试（版本比较、StarList 分类器）
AndroidManifest.xml
build.sh
docs/说明.md           逐版本变更与取舍理由
LICENSE / NOTICE       Apache-2.0，衍生自 KeiOS
```

逻辑测试不依赖 Android SDK：

```
bash test/run.sh
```

## 已知问题

- 无 token 且 API 额度耗尽时只剩 Atom：标签和日期准，附件、变更说明、预发布标记缺失，行内会标注「Atom 兜底」。
- 私有仓库的安装包下载成问题：DownloadManager 带不了 `Authorization`，这类资产会 404。
- 绑定「已安装应用」依赖 `QUERY_ALL_PACKAGES`；上架 Google Play 会被重点审核。
- 界面与交互没有自动化验证（构建机无设备），浅色模式风险最高。
