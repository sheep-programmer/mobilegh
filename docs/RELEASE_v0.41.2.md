# MobileGH v0.41.2

- 长 README 按滚动位置逐段渲染，减少打开长文和滚动时的卡顿。[Issue #39](https://github.com/sheep-programmer/mobilegh/issues/39)
- 仓库首页下拉刷新会重新请求 README 图片和页底贡献者的累计提交次数。图片地址没变时也会重新取图。[Issue #40](https://github.com/sheep-programmer/mobilegh/issues/40)
- 内嵌视频点一下即可看到暂停、进度条、已播放时间、总时长和全屏按钮。
- 仓库、探索和 Star 列表调整了加载时机。回到列表时先显示已有内容，页面前进和返回加入横向滑动过渡。
- 加速节点从仓库的 `Mirror/nodes.txt` 读取并远程更新。可在网络设置中逐个禁用，禁用项排在列表底部，刷新节点或重启应用后仍保持禁用。已移除 `ghproxy.imciel.com`。

大多数安卓手机和平板下载 `app-arm64-v8a-release.apk`。发布页也提供其他架构的安装包、可选的离线翻译组件和 `SHA256SUMS.txt`。
