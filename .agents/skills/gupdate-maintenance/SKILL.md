# G-Update 维护手册（给 agent 用）

G-Update 是一个只做「盯 GitHub 仓库、告诉你软件出了新版本」的 Android App。仓库分两个分支，改动前先认清自己在哪一层：

- `gupdate`：App 源码与构建链（`gupdate/src`、`gupdate/res`、`gupdate/test`、`gupdate/tools`、`gupdate/build.sh`、`gupdate/AGENTS.md`）
- `main`：文档与发布控制面（`README.md`、`docs/说明.md`、`RELEASE.md`、`release-targets.json`、`release_builder.py`、`tools/pack.sh`、`.github/workflows/*`）

## 硬约束

1. 零第三方依赖、不用 Gradle。构建就是 `aapt2` → `javac` → `d8` → `apksigner`，全在 `build.sh` 里。
2. 单文件 ≤ 3500 行，`tools/size-check.py` 只拦新增行（基线在 `size-baseline.txt`）。
3. 网络请求只许在 `UpdateChecker` / `ForkApi` / `DiscoverPane` / `TokenFetch` / `AppDetailActivity` 里发；`MainActivity` 一联网界面就得等。
4. 颜色只从 `Theme` / `?attr` / `k*` 取，`res/layout` 里不许出现 `#rrggbb`。
5. 主路径不加等待、不加弹窗；一次操作只提示一次（通知或 toast 二选一）。
6. 文案用中文引号 `“”`，不用英文引号。

## 构建与自检

```bash
export JAVA_HOME=/path/to/jdk21
export ANDROID_SDK_ROOT=/path/to/sdk          # 需要 platform-35 + build-tools 35
bash build.sh                                  # 出 G-Update-<version>.apk
bash test/run.sh                               # 纯 JVM 测试，不需要 Android SDK
bash tools/check.sh                            # 规则 → 行数 → 测试 → 构建，一把跑完
bash tools/bump.sh 1.13.48                     # 改 versionName，versionCode 自增
```

签名：`gupdate-release.jks`，口令默认 `gupdate2026`，可用 `GUPDATE_KS_PASS` 覆盖；`GUPDATE_UNSIGNED=1` 只出未签名包。证书 SHA-256 各版一致，可直接覆盖安装。

## 改完必须过的守门

- `python3 tools/rules.py`：结构三条（见上）
- `python3 tools/size-check.py`：行数上限
- `python3 tools/scan.py`：死代码体检（只报告，`--strict` 才非零退出）
- `python3 tools/contrast.py`：深浅两套主题对比度
- `bash test/run.sh`：ALL PASS

## 真机冒烟（发版前十分钟）

1. 冷启动：自动检测跑一次，切后台不被冻结，结束即释放前台服务。
2. 单条更新：内置下载 → 进度通知 → 装完；中途切后台回来进度还在。
3. 失败原因：断网或改错 token，toast / 通知里出现具体原因而不是「下载失败」。
4. 镜像兜底：直连失败后自动换镜像，全挂后自动跳浏览器。
5. 批量：两条以上可升级时出横幅；外部下载模式出清单，一行一跳。
6. 自动装：打开开关后下完直接进安装器，签名异常仍先提示。
7. 发现页：首屏热门、搜索重排、底部加载更多、详情页下载／加入追踪、返回补进列表。
8. 设置页：三块卡顺序、左缘侧滑返回、开关整行可点。
9. 深浅两套主题各扫一遍，正文与图标都看得清。
10. 备份导出 → 换机导入，清单与设置都回来。

## 发版流程

1. `bash tools/bump.sh <版本>` → `bash build.sh` → 记录 APK 字节数与 MD5。
2. 更新 `main` 上的 `README.md`（当前版本号、体积、功能）、`docs/说明.md`（版本头 + 新章节，放最上面）、`RELEASE.md`（新版本段落，放最上面）。
3. 源码推 `gupdate` 分支；文档推 `main`。仓库没有 git 凭据时用 GitHub REST Git Data API（blobs → trees(base_tree) → commits → PATCH ref），只上传真正变化的 blob，避免二级限流。
4. 需要对外发版时手动触发 `release-gupdate.yml`，附件必须本地签名的包。

## 写文档的口径

- 版本头只认 `AndroidManifest.xml` 里的 `versionName` / `versionCode`，体积写真实字节数。
- 变更说明写「原来错在哪 / 为什么这么改 / 放弃了什么」，不写「优化体验」这类空话。
- 没在真机跑过的改动，必须在版本段末尾写明「仍未在真机验证」。

## 已知坑

- `DownloadManager` 加不了 `Authorization`，私有仓库资产会 404；只有自带下载器（有 Token）能下。
- 无 Token 且额度耗尽时只剩 Atom：标签日期准，附件与说明缺失，行内标「Atom 兜底」。
- `QUERY_ALL_PACKAGES` 是绑定已安装应用的依赖，上架 Google Play 会被重点审核。
- 构建机无设备，所有界面与手势改动都没有自动化验证。
