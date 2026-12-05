## 1.12.0

StarList 导入的筛选逻辑整个重做。老规则是"不像其他平台就算 Android"，于是收藏里的 Home Assistant 集成和 Magisk 模块全被塞进「待确认」，默认视图又显示全部，一进页面几百行。

**新规则：仓库要证明自己发 Android 应用，否则不进 App 桶。**

- 硬排除并写明原因：Home Assistant 生态 topic、`magisk-module`/`zygisk`/`lsposed`/`kernel` 类 topic、Python/Shell/Dockerfile 等语言、`dotfiles`/`awesome-`/教程/壁纸/CLI 等关键词。
- 正向打分：Kotlin/Java/Dart 或 `android`/`apk` topic 各 3 分，描述提到 APK 2 分，C/C++/Rust/Go 1 分；≥3 分为 App，1–2 分为待确认，0 分为非 App。
- 保留两个例外：`Magisk` 本体是 App 不被排除（只排除 `magisk-module`），Xposed 模块项目照常识别。

**界面**

- 默认只列 App；类型 chips 带数量（App / 待确认 / 非 App / 归档），点击切换。
- 新增搜索框，支持仓库名、描述、语言、topic。
- 每行显示归类理由，规则不再黑箱。
- 桶内按 star 排序；长按任意行可忽略，动作行「恢复忽略」可一键找回。

已知限制：Star List HTML 来源没有描述/topic，只能判为「待确认」。

签名证书未变，可直接覆盖安装。
