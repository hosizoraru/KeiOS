## 1.12.4

修 StarList 列表点不动的问题。

- 行点击除了行自身的监听，再挂 `OnItemClickListener` / `OnItemLongClickListener`（按表头数量换算下标），两条路都能触发。
- 加 120ms 去重，同一次点击只翻转一次。
- 长按忽略同样补到列表层。

签名证书未变，可直接覆盖安装。
