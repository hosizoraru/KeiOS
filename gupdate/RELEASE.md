## 1.12.10

修 1.12.9 的启动闪退。

- 背景光晕与底部渐隐不再写成带主题属性的 XML 渐变（这是最可能的崩因），改由 `Backdrop` 用已解析颜色在代码里构造；顺带修正「XML 的 -night 限定符跟系统深色模式、而本 App 深浅色是应用内开关」这个不一致。
- `Edge.install` / `Edge.fit` / `Theme.applyBars` / `Glass.blur` 全部加 try/catch，窗口装饰失败不再致命。
- `MainActivity.onCreate` 整段兜底：真异常时把堆栈画在屏幕上，可选中复制。
- 崩溃堆栈镜像到 `Download/G-Update/G-Update-crash.txt`（API 29+，无需权限），启动期崩溃也能取到日志。

签名证书未变，可直接覆盖安装。
