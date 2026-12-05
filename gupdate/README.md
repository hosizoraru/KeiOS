# G-Update

只做一件事的 Android App：盯着 GitHub 仓库，告诉你跟的软件出了新版本。

从 KeiOS 的 GitHub 版本追踪模块独立重写，去掉系统工具、BA 内容页、Droid 源管理，保留追踪列表、StarList、检查与通知。零第三方依赖、不用 Gradle，自建 aapt2 / javac / d8 / apksigner 构建链，APK 约 184 KB。

- 包名 `com.gupdate.app`，minSdk 26 / targetSdk 35，当前 1.12.10
- 与 KeiOS 导出文件双向互通：`keios-github-tracks-yyMMdd-HHmm.json`

## 功能

- 版本追踪：GitHub 仓库 / Release 检测，稳定版与预发行分开计数，失败单列。默认已安装优先排序。
- 筛选：标题卡内一行分段控件——全部 / 有更新 / 失败 / 预发，点即生效，筛选中总数显示为「可见 / 总数」。
- 包名绑定：安装包文件名常与 App 名不符（`EdgeX-16-2.6.0.apk` vs `Edge`），绑定走「已安装应用 + 相似度打分」，≥55 分标 ★ 推荐。
- 版本比较：数字段逐段比、缺段视 0，`16-2.6.0` 与 `2.6.0` 判同。
- 检测：打开即自动检查一次（会发通知），手动下拉再查一次；API 为主，额度耗尽自动降级 Atom 兜底，ETag/304 缓存。
- 后台：检测期间持有 `dataSync` 前台服务，切后台不会被冻结；检测结束立即释放。
- 通知：独立渠道 + 单项目通知 + 汇总，HyperOS 焦点通知 / 超级岛按能力开关；前台服务通知走单独低优先级渠道。
- 下载：内置 DownloadManager，未授权先引导，回来自动续下，多 APK 按架构打分。
- StarList：我的 stars / 他人公开 / 分类链接，四档质量判定，已追踪不列出，筛后批量导入。
- 外观：边到边 + 透明系统栏（关系统遮罩，无黑条），弹层用 RenderEffect 实时模糊做玻璃，API 31 以下自动降级。背景光晕与底部渐隐在代码里生成，不依赖 XML 渐变解析。
- 主题：深色 / 浅色 / 跟随系统。权限体检：逐项检测一键跳设置。

## 稳定性约定

- `Edge` / `Theme.applyBars` / `Glass` 内部全部 try/catch：窗口与渲染装饰失败只写一行 `errors.log`，不影响启动。
- `MainActivity.onCreate` 整体包了异常兜底，真异常时把堆栈直接画在屏幕上，可选中复制。
- 崩溃堆栈写入 `files/crash-last.log`，并镜像到 `Download/G-Update/G-Update-crash.txt`（API 29+，MediaStore，无需权限）。

## 构建

需要 JDK 21、platform-35、build-tools 35，路径常量在 `build.sh` 顶部：

```
bash build.sh
```

输出 `G-Update-<version>.apk`。签名 keystore 不入库（发布私钥不应公开）。

## 目录

```
src/com/gupdate/app/   32 个类，无第三方依赖（Edge / Glass / Backdrop 为壳层与外观）
res/                   布局、drawable、深浅两套颜色 token
test/                  纯 JVM 测试（版本比较、StarList 分类器）
AndroidManifest.xml
build.sh
docs/说明.md           逐版本变更与取舍理由
LICENSE / NOTICE       Apache-2.0，衍生自 KeiOS
```

`build.sh` 顶部三个路径可用环境变量覆盖（`JAVA_HOME`、`ANDROID_SDK_ROOT` / `ANDROID_HOME`、签名口令 `GUPDATE_KS_PASS`），`GUPDATE_UNSIGNED=1` 只出未签名包。逻辑测试不依赖 Android SDK：

```
bash test/run.sh
```

## 已知问题

- 无 token 且 API 额度耗尽时只剩 Atom：标签和日期准，附件、变更说明、预发布标记缺失，行内会标注「Atom 兜底」。
- 私有仓库的安装包下载成问题：DownloadManager 带不了 `Authorization`，这类资产会 404。
- 绑定「已安装应用」依赖 `QUERY_ALL_PACKAGES`；上架 Google Play 会被重点审核。
- 界面与交互没有自动化验证（构建机无设备），浅色模式风险最高。
- 弹层玻璃需要 API 31+ 才有实时模糊；更早系统只有半透明色块，不做假模糊。
- 前台服务在部分系统上需允许「后台运行」才能长时间保活，被系统强制冻结时检测会中断（表现为进度停住，重进应用可继续）。
