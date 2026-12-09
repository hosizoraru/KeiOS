# G-Update

安卓端的 GitHub Release 更新器：跟踪若干仓库，冷启动自动检测，点一下就把新 APK 下下来。
单模块、纯 Java、**没有 Gradle**：构建链是 `build.sh` 里手写的 aapt2 → javac → d8 → zipalign → apksigner。

## 目录

- `AndroidManifest.xml` — 版本号（`versionCode` / `versionName`）只在这里改
- `src/com/gupdate/app` — 全部代码
- `res` — drawable / mipmap / values
- `tools` — `bump.sh` 升版本、`scan.py` 死代码体检、`size-check.py` 行数上限、`rules.py` 结构规则
- `test` — 纯 JVM 检查，`java` 直接跑，不进 APK
- `.github/workflows/ci.yml` — 推上去时跑规则 + 行数 + 测试；本地等价的是 `tools/check.sh`

## 构建

```bash
JAVA_HOME=/home/user/build/jdk21 ANDROID_SDK_ROOT=/home/user/build/sdk ./build.sh
```

签名用 `gupdate-release.jks`，口令默认 `gupdate2026`，可用环境变量 `GUPDATE_KS_PASS` 覆盖。
产物是根目录的 `G-Update-<versionName>.apk`；脚本每次自己 `rm -rf build`，不需要先清理。

## 分层

- `MainActivity` — 列表、筛选、排序，以及底栏三页（软件更新 / Fork 跟进 / 发现）的宿主
- `ForkPane` — Fork 页，自带 `pill/card/line/gap/round` 这套私有 UI 小工具
- `DiscoverPane` — 发现页，只读网络搜索，不碰本地已装列表
- `AppDetailActivity` — 仓库详情，独立 Activity，读完就退
- `UpdateChecker` / `InstallFlow` / `DownloadHelper` — 检测、安装编排、系统下载器
- `Mirrors` — 镜像前缀的记忆与回退；`route()` 不联网，只给主路径用

## 规则

1. 用户可见文案用中文引号 `“”`，不要用 `"` 包中文句子。
2. **「打开即检测 → 点更新就下」是主路径**：不许往里面加等待、弹窗或必填步骤。
   新功能要么放在别的页，要么只在失败之后自动兜底。
3. 不加第三方依赖：没有网络库、没有图片库，图标由 `RemoteImage` 自己拉、自己圆角。
4. 单文件不超过 3500 行，超了先拆；`python3 tools/size-check.py` 只拦新增。
5. 已知问题记在 `tools/size-baseline.txt`，只减不增。
6. 改完必须 `./build.sh` 通过再交付；死代码先看 `python3 tools/scan.py`。
7. 网络请求只许在 `GhClient`（唯一的 HTTP 层）和它那几个薄壳（`UpdateChecker` / `ForkApi` /
   `DiscoverPane` / `TokenFetch` / `SelfUpdate` / `AppDetailActivity`）里；`MainActivity` 一联网就得等，
   主路径就废了。`python3 tools/rules.py` 会拦。新增网络代码前先看 `GhClient` 有没有能直接用的口子。
8. 颜色只从 `Theme` 或 `?attr/k*` 取；`res/layout` 里出现 `#rrggbb` 一律算违规。
9. 交付前跑一次 `tools/check.sh`（规则 → 行数 → 测试 → 构建），比单独 build 多花两秒。

## 冒烟清单（真机十分钟）

云主机没有安卓设备，所以每次改动只能保证编译与清单正确；下面这十条是发版前手点一遍的最小集合。

1. 冷启动：自动检测开始，header 出现「检查中」，结束后四枚胶囊数字与列表一致。
2. 点一条有更新的状态行 → 直接进下载，进度通知出现，下完弹安装（或自动装，见第 8 条）。
3. 展开/收起详情：点箭头、点软件图标与名字，都能收起；按压不出整行灰底。
4. 详情里安装包区在上、版本行一行、说明已去 HTML；「打开 Release」跳浏览器。
5. 失败重试：断网点更新 → 通知与 toast 带失败原因（HTTP/空间/被拦截之一），不要只说“下载失败”。
6. 镜像兜底：直连失败后 toast 写明原因并换镜像；两个镜像都不行时自动交给浏览器。
7. 批量：header 下方出现「有 N 个更新可用 · 全部更新」，点它按顺序一个个下，中途失败不影响后面的。
8. 设置 → 软件更新 → 打开「下载完直接装」：下完不弹确认，直接进安装器；签名不符仍会先说明。
9. 发现页：搜一个词，滚到底有「加载更多」，翻两页不重复、不串查询；空结果有提示。
10. 设置页：三块卡片、侧滑返回、底栏隐藏；Fork 页权限体检与排序仍在。四张 sheet（排序 / 显示模式 /
    通知 / 检测设置）都要点开一遍——它们已搬到 `SettingsSheets`，转发壳只剩一行。
11. 流量：断掉 Wi‑Fi 用移动网络点更新 → 弹一次「正在使用移动网络」确认；打开「仅 Wi-Fi 下载」后
    再点 → 直接拒绝，不发请求。
12. 本次检测结果：三行都点得进对应页；设置里「检查新版本」有新版本时给「打开发布页 / 复制链接」。
13. Fork 更新页：故意断网让几条失败 → 顶部出现「重试失败 N 条」，点一下会一条条重跑完。

任何一条不过，先修再发版；没跑完的条目要写进 Release 说明，不要当成已验证。
