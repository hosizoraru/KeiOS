# G-Update

只做一件事的 Android App：盯着 GitHub 仓库，告诉你跟的软件出了新版本。

从 KeiOS 的 GitHub 版本追踪模块独立重写，去掉系统工具、BA 内容页、Droid 源管理，保留追踪列表、StarList、检查与通知。零第三方依赖、不用 Gradle，自建 aapt2 / javac / d8 / apksigner 构建链，APK 约 231 KB。

- 包名 `com.gupdate.app`，minSdk 26 / targetSdk 35，当前 1.13.13
- 导出清单：`gupdate-tracks-yyMMdd-HHmm.json`（`gupdate.github.tracked/v4`，字段与 KeiOS v4 相同，双向可读）

## 功能

- 版本追踪：GitHub 仓库 / Release 检测，稳定版与预发行分开计数，失败单列。默认已安装优先排序。
- 添加项目：主列表菜单与 StarList 标题栏共用一个粘贴框，仓库 / 用户主页 / 星标列表链接都能认，边输边显示识别结果；加仓库前先探一次存在性，加完立刻单独检测。从别的应用分享链接过来走同一条路。
- 筛选：标题卡内一行分段控件——全部 / 稳定 / 有更新 / 失败 / 预发，点即生效；上面四个数字胶囊也是入口，点一下筛过去、再点一下回全部，筛选中总数显示为「可见 / 总数」。
- 包名绑定：安装包文件名常与 App 名不符（`EdgeX-16-2.6.0.apk` vs `Edge`），绑定走「已安装应用 + 相似度打分」，≥55 分标 ★ 推荐。
- 版本比较：数字段逐段比、缺段视 0，`16-2.6.0` 与 `2.6.0` 判同。
- 检测：打开即自动检查一次（会发通知），手动下拉再查一次；API 为主，额度耗尽自动降级 Atom 兜底，ETag/304 缓存。
- 后台：检测期间持有 `dataSync` 前台服务，切后台不会被冻结；检测结束立即释放。
- 通知：独立渠道 + 单项目通知 + 汇总，HyperOS 焦点通知 / 超级岛按能力开关；前台服务通知走单独低优先级渠道。
- 下载：内置 DownloadManager，未授权先引导，回来自动续下，多 APK 按架构打分。
- StarList：我的 stars / 他人公开 / 分类链接，四档质量判定，已追踪不列出，筛后批量导入；同一套「添加项目」也在这一页，粘仓库链接可直接加进追踪列表，粘其它链接自动修正来源。
- 外观：边到边 + 透明系统栏（关系统遮罩，无黑条），弹层用 RenderEffect 实时模糊做玻璃，API 31 以下自动降级。
- 主题：深色 / 浅色 / 跟随系统。权限体检：逐项检测一键跳设置。
- 备份与恢复：整个 App 的配置（设置、清单、清单页偏好、Token）导成一个 JSON，导入即恢复。导入前会列出与本地定义不同的条目，可以选「只新增」或「覆盖 N 条」，检测结果不会被覆盖掉。

## 构建

需要 JDK 21、platform-35、build-tools 35，路径常量在 `build.sh` 顶部：

```
bash build.sh
```

输出 `G-Update-<version>.apk`。签名 keystore 不入库（发布私钥不应公开）。

## 目录

```
src/com/gupdate/app/   41 个类，无第三方依赖
res/                   布局、drawable、深浅两套颜色 token
test/                  纯 JVM 测试（版本比较、StarList 分类器、链接解析、导入合并）
.github/workflows/     build-gupdate.yml：推到 gupdate 就编一遍并跑测试，产物放 artifact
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
- 前台服务在部分系统上需允许「后台运行」才能长时间保活，被系统强制冻结时检测会中断（表现为进度停住，重进应用可继续）。
