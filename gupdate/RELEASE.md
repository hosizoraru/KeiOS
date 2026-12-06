## 1.13.7

导出不再只有跟踪清单：现在可以把整个 App 的配置备份成一个文件，换手机或重装后导入即恢复。

- 新增 `Backup`，格式 `gupdate.backup/v1`。一个 JSON 里装四样东西：`settings`（预发行/资源过滤/精确版本/扫描系统/深度画像/下载器/显示模式/排序/过滤/超级岛/StarList 忽略表）、`forkPane`（清单仓库、两个排序与方向、模块类型过滤、勾选的目标）、`token`（有才写）、`tracked`（仍是 KeiOS v4 负载，所以同一个文件丢给 KeiOS 也能读）。
- 导出按钮与菜单里的「导出」改成先选类型：「完整备份」或「只导出清单」。长按导出按钮仍是直接分享跟踪清单，老路径没动。
- 导入只有一个入口，自动识别：`format` 以 `gupdate.backup/` 开头的按整机备份恢复（设置覆盖、Token 覆盖、清单合并），其余仍按跟踪清单导入，KeiOS 导出的文件照旧能读。
- 恢复后若显示模式变了、或当前正停在清单页，界面会自己重建一次，避免「设置改了但界面没变」。
- 清单是合并而不是清空：同一个仓库保留原来的检测结果，只按备份更新配置字段。

签名证书未变，可直接覆盖安装。

## 1.13.6

清单页与打包按钮改走自己的 G-Update 仓库，不再依赖 fork-hub。

- 清单镜像地址 5 处全部指向 `shinnaluo/G-Update`（`main` 分支），默认仓库也从 `shinnaluo/fork-hub` 换成 `shinnaluo/G-Update`；清单页说明改为「都写在 G-Update 仓库 main 分支的 release-targets.json 里。手机端只读。」
- 打包链随仓库搬家：`release-forks.yml` 只留手动派发（去掉每日/每周定时与 `AUTO_RELEASE` 开关），`build-android.yml` 收 `repos` 参数；两个工作流都从 G-Update 的 `main` 取 `release-targets.json` 与 `release_builder.py`。
- 放弃每日自动检查/同步：`check-forks`、`apply-forks`、`sync_targets.py` 与状态 Issue 那套不再使用，旧仓库删除后彻底停掉。
- 米家模拟模块 release 的签名口令走 `MIJIA_SIM_KS_PASS` secret，值不入库。

App 侧只换地址不改逻辑：看清单、查状态、快进、按按钮的用法和以前一样。签名证书未变，可直接覆盖安装。

## 1.12.13

添加项目搬进 StarList，输入框不再被键盘盖住，StarList 的链接自动修正。

- 「添加项目」改为 `AddLinkSheet` 共享实现，主列表与 StarList 共用；StarList 加完即标记已追踪、从待导入里摘掉，返回主列表自动刷新。写库逻辑抽成 `RepoAdd`，两处不再各写一份。
- 修输入框被输入法完全遮住：边到边之后窗口不再为键盘缩放，弹层 overlay 现在自己监听 IME inset，把卡片顶起来，并扣掉键盘后面那段导航条高度；键盘收起后复位。inset 读取失败不影响弹层。
- StarList 输入框失焦和点「读取并预览」时自动修正链接：仓库链接 → 取作者按「用户」读；`?tab=repositories` → 用户；星标列表链接 → 切「列表」并补全。修正结果写在状态行，不偷偷改。
- 链接解析用例补到 61 条（本地与 CI 均通过）。

签名证书未变，可直接覆盖安装。

## 1.12.12

修 1.12.11 添加弹层里「添加项目」标题重复出现一次（弹层头部已经显示标题，正文又加了一个小节标题）。无功能变化。

签名证书未变，可直接覆盖安装。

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
