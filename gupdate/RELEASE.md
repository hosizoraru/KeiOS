## 1.12.5

审查后的一轮清理，界面不动。

- 单项目通知 id 改为持久分配（原 `39000 + hash % 400` 在 50 个项目时约 95% 会碰撞、互相覆盖）。
- 下载完成广播改回 `RECEIVER_NOT_EXPORTED`，避免任意应用伪造广播触发安装流程。
- `HttpCache` / `TrackStore` / `Settings` 里五处被吞掉的异常写入 `errors.log`，调试页可见。
- 删除 `StarListActivity.action()` / `actionParams()`、三个未引用 drawable、三条未引用字符串。
- `build.sh` 支持 `JAVA_HOME` / `ANDROID_SDK_ROOT` / `GUPDATE_KS_PASS` 环境变量与 `GUPDATE_UNSIGNED=1`，产物名从 manifest 读版本号。
- 新增 `test/`（24 条断言：版本等价 + StarList 分类器）与 `build-gupdate.yml` CI。

签名证书未变，可直接覆盖安装。
