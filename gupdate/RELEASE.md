## 1.12.11

支持粘贴/分享链接直接加入项目，链接自动识别与修正。

- 主菜单第一格新增「添加项目」；粘贴框边说边解析，按钮上直接显示识别结果（`添加 owner/repo` / `导入他的公开 stars` / `导入这个星标列表`）。
- 新增 `RepoLink` 链接解析器：`releases`、`/tree/`、`/blob/`、`.git`、`?tab=`、`#readme`、`git@github.com:`、`ssh://`、`github.com/users/…`、裸 `owner/repo`、全角标点、聊天软件夹带的零宽字符都能认；`settings`/`topics`/`gist` 之类保留字与其它域名直接判不可用。
- 仓库链接加入前先探一次 `GET /repos/{owner}/{repo}`：404/401/410 当场报原因，网络异常不算失败（交给正式检测）；加入后立刻单独检测这一项，不用等下一轮。
- 用户主页 / 星标列表链接不直接批量加，而是带着来源与链接打开 StarList 页并自动加载，由用户挑。
- 从别的应用分享文字或打开 GitHub 链接也会进同一条路径，不再被当成配置文件去解析 JSON。

签名证书未变，可直接覆盖安装。

## 1.12.10

修 1.12.9 的启动闪退。

- 背景光晕与底部渐隐不再写成带主题属性的 XML 渐变（这是最可能的崩因），改由 `Backdrop` 用已解析颜色在代码里构造；顺带修正「XML 的 -night 限定符跟系统深色模式、而本 App 深浅色是应用内开关」这个不一致。
- `Edge.install` / `Edge.fit` / `Theme.applyBars` / `Glass.blur` 全部加 try/catch，窗口装饰失败不再致命。
- `MainActivity.onCreate` 整段兜底：真异常时把堆栈画在屏幕上，可选中复制。
- 崩溃堆栈镜像到 `Download/G-Update/G-Update-crash.txt`（API 29+，无需权限），启动期崩溃也能取到日志。

签名证书未变，可直接覆盖安装。
