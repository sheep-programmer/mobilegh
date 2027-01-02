# MobileGH

MobileGH 是用 Kotlin 和 Jetpack Compose 开发的 Android GitHub 客户端。在手机或平板上发现项目、沿提交树图追踪改动、审查 Pull Request，还能接着看这次改动的构建结果。

[English](README.md) · [下载 v0.51.0](https://github.com/sheep-programmer/mobilegh/releases/tag/v0.51.0) · [全部版本](https://github.com/sheep-programmer/mobilegh/releases) · [反馈问题](https://github.com/sheep-programmer/mobilegh/issues)

## v0.51.0 新变化

- **README、图片加速与附件渲染**（[#55](https://github.com/sheep-programmer/mobilegh/issues/55)、[#57](https://github.com/sheep-programmer/mobilegh/issues/57)）：持久化记住最快的 README 与图片线路，并行预热首屏与后续段落图片；修复 Issue 内图片与裸 `user-attachments/assets` 视频/图片链接渲染及播放。上传附件改为网页版同款占位符，不影响继续打字，删掉文本中的附件链接后预览同步消失。
- **通知、草稿与消息引用**（[#50](https://github.com/sheep-programmer/mobilegh/issues/50)、[#54](https://github.com/sheep-programmer/mobilegh/issues/54)）：修复「已完成」通知撤销不掉和机器人消息漏提醒的问题，系统提醒补齐评论、回复、Issue、PR、讨论、CI 与 Release，未读消息改为内容加载后再标已读。输入后清空不再残留空草稿。回复引用收在输入栏上方展示，正文引用不再重复加载图片并支持点击跳转原文。
- **表情分类、Release、贡献者、最近推送与翻译**（[#58](https://github.com/sheep-programmer/mobilegh/issues/58)）：表情选择器新增分类标签、最近使用与完整中文搜索。Release 新增顶部搜索框、胶囊筛选条、随分页扩展的版本目录滚动条，并修复收起说明时跳到下方版本的问题。贡献者页面展示累计提交与代码增删行数并补齐加载骨架屏；修复「最近推送」按分支字母序误读旧分支的问题，改为结合仓库活动与默认分支优先展示真正最新的推送；主要列表返回时静默自动刷新，修复页面下方译完而上方段落卡住的问题。
- **用户列表搜索与滚动条**：补齐 PR 审查者等页面右侧滚动条，为 Star、订阅、关注者、关注中、成员、协作者、团队和屏蔽名单新增顶部搜索框，并将全局滚动条略微加粗加深、静止时也保持可见。

## 界面预览

截图来自 Android 14 模拟器，使用示例账号和本地数据。第一行展示 v0.46.0 的翻译功能，其余截图来自 v0.45.0。点击截图可查看原图。

<table>
  <tr>
    <td align="center" valign="top"><a href="screenshots/zh/translation-switch.png"><img src="screenshots/zh/translation-switch.png" alt="全局开关、译文模式和目标语言" width="240"></a><br>全局翻译</td>
    <td align="center" valign="top"><a href="screenshots/zh/selection-menu.png"><img src="screenshots/zh/selection-menu.png" alt="长按 README 选中文字，点翻译" width="240"></a><br>划词菜单</td>
    <td align="center" valign="top"><a href="screenshots/zh/selection-translation.png"><img src="screenshots/zh/selection-translation.png" alt="在原页面对照选中的文字和译文" width="240"></a><br>翻译对照</td>
  </tr>
  <tr>
    <td align="center" valign="top"><a href="screenshots/zh/01-home.png"><img src="screenshots/zh/01-home.png" alt="收藏仓库、主页置顶和工作快捷入口" width="240"></a><br>首页</td>
    <td align="center" valign="top"><a href="screenshots/zh/28-explore.png"><img src="screenshots/zh/28-explore.png" alt="双列仓库卡片、语言、话题和稍后阅读入口" width="240"></a><br>图文探索</td>
    <td align="center" valign="top"><a href="screenshots/zh/commit-graph.png"><img src="screenshots/zh/commit-graph.png" alt="分支、标签和合并路径" width="240"></a><br>提交树图</td>
  </tr>
  <tr>
    <td align="center" valign="top"><a href="screenshots/zh/29-contributors.png"><img src="screenshots/zh/29-contributors.png" alt="作者人数、每周提交量和日期筛选" width="240"></a><br>贡献统计</td>
    <td align="center" valign="top"><a href="screenshots/zh/30-actions.png"><img src="screenshots/zh/30-actions.png" alt="近期工作流的运行结果、耗时和成功率" width="240"></a><br>Actions 运行趋势</td>
    <td align="center" valign="top"><a href="screenshots/zh/31-downloads.png"><img src="screenshots/zh/31-downloads.png" alt="传输速度、预计剩余时间、暂停和失败状态" width="240"></a><br>下载记录</td>
  </tr>
</table>

<details>
<summary>展开查看仓库浏览、代码审查、深色模式和平板布局</summary>

<table>
  <tr>
    <td align="center" valign="top"><a href="screenshots/zh/03-repo.png"><img src="screenshots/zh/03-repo.png" alt="分支切换和仓库操作" width="240"></a><br>仓库详情</td>
    <td align="center" valign="top"><a href="screenshots/zh/02-repos.png"><img src="screenshots/zh/02-repos.png" alt="按所有者筛选和搜索仓库" width="240"></a><br>仓库列表</td>
    <td align="center" valign="top"><a href="screenshots/zh/03-star-tab.png"><img src="screenshots/zh/03-star-tab.png" alt="已加星的仓库和列表" width="240"></a><br>Star</td>
  </tr>
  <tr>
    <td align="center" valign="top"><a href="screenshots/zh/19-file-readme.png"><img src="screenshots/zh/19-file-readme.png" alt="原生 Markdown 排版、链接和代码块" width="240"></a><br>阅读 README</td>
    <td align="center" valign="top"><a href="screenshots/zh/04-issue.png"><img src="screenshots/zh/04-issue.png" alt="议题、标签和回复框" width="240"></a><br>Issue 讨论</td>
    <td align="center" valign="top"><a href="screenshots/zh/05-diff-split.png"><img src="screenshots/zh/05-diff-split.png" alt="并排查看同一文件修改前后的代码" width="240"></a><br>分栏 Diff</td>
  </tr>
  <tr>
    <td align="center" valign="top"><a href="screenshots/zh/feed.png"><img src="screenshots/zh/feed.png" alt="关注仓库的近期事件" width="240"></a><br>动态</td>
    <td align="center" valign="top"><a href="screenshots/zh/commit-list.png"><img src="screenshots/zh/commit-list.png" alt="按时间排列的提交及分支标签" width="240"></a><br>提交列表</td>
    <td align="center" valign="top"><a href="screenshots/zh/21-job-log-dark.png"><img src="screenshots/zh/21-job-log-dark.png" alt="深色模式下的失败步骤与日志" width="240"></a><br>任务日志</td>
  </tr>
  <tr>
    <td align="center" valign="top"><a href="screenshots/zh/dark/home.png"><img src="screenshots/zh/dark/home.png" alt="深色模式下的快捷入口与置顶仓库" width="240"></a><br>深色首页</td>
    <td align="center" valign="top"><a href="screenshots/zh/dark/feed.png"><img src="screenshots/zh/dark/feed.png" alt="深色模式下的动态列表" width="240"></a><br>深色动态</td>
  </tr>
</table>

<a href="screenshots/zh/26-tablet-settings.png"><img src="screenshots/zh/26-tablet-settings.png" alt="横屏平板上的侧栏导航与设置页面" width="800"></a>

</details>

## 下载与登录

支持 **Android 8.0（API 26）及以上**。大多数手机选 **ARM64**，不确定设备架构时选通用版。[全部版本](https://github.com/sheep-programmer/mobilegh/releases)

| 设备 | 下载 |
| --- | --- |
| 64 位 ARM 手机和平板 | [`app-arm64-v8a-release.apk`](https://github.com/sheep-programmer/mobilegh/releases/download/v0.51.0/app-arm64-v8a-release.apk) |
| 32 位 ARM 设备 | [`app-armeabi-v7a-release.apk`](https://github.com/sheep-programmer/mobilegh/releases/download/v0.51.0/app-armeabi-v7a-release.apk) |
| x86-64 设备和模拟器 | [`app-x86_64-release.apk`](https://github.com/sheep-programmer/mobilegh/releases/download/v0.51.0/app-x86_64-release.apk) |
| 通用版 | [`app-universal-release.apk`](https://github.com/sheep-programmer/mobilegh/releases/download/v0.51.0/app-universal-release.apk) |

下载后可用 [`SHA256SUMS.txt`](https://github.com/sheep-programmer/mobilegh/releases/download/v0.51.0/SHA256SUMS.txt) 核对安装包的 SHA-256。支持 GitHub 授权和个人访问令牌（PAT）登录。可用操作取决于账号权限、令牌授权范围和组织策略。

## 主要功能

| 场景 | 在 MobileGH 中可以做什么 |
| --- | --- |
| 发现项目 | 按主题浏览项目，查看已加载仓库的主语言分布，把感兴趣的项目加入稍后阅读。 |
| 浏览仓库 | 原生阅读 README，支持目录跳转、相对链接、图片与表格缩放、视频、公式和 SVG 图表。其他 Markdown 文件也可以缩放。可在仓库内搜索代码、浏览符号大纲、查看 Blame、比较分支和对 Fork 排序。目录空间图按文件类型显示本层文件的大小。提交树图和列表都显示分支与标签。 |
| 搜索与筛选 | 点选标签即可修改语言、最少 Star 数、Issue 状态或文件路径等条件。重新打开历史搜索时会恢复关键词和筛选条件。 |
| 协作与审查 | 阅读和编辑 Issue、PR 与 Discussions，支持模板和 YAML 表单、Issue Type、父子 Issue、依赖关系、Saved Replies、草稿与附件预览。审查时可写行内评论和代码建议，按提交或分栏查看 Diff，并同步已阅状态。 |
| GitHub Actions | 按耗时和结果对比最近的运行，点柱状图即可进入对应详情。GitHub 提供日志后即可查看。可跳到失败步骤、搜索并导出日志，按权限触发、重跑或审批部署。管理权限、Secrets、Variables、Runners 和 Caches，查看 Actions 和存储配额。 |
| 上传与仓库维护 | 导入仓库、编辑文件、创建分支、管理 Release，修改组织资料和头像。可多选文件或文件夹一次提交，超出 GitHub 普通文件限制时使用 Git LFS（最高 2 GiB）。 |
| 日常工作台 | 自定义首页快捷入口和收藏夹，管理 GitHub 和本机 Star 列表，按仓库批量处理通知，查看贡献热力图和成就。重新打开仓库时先显示缓存再后台更新，讨论和评论会恢复已加载的分页。 |
| 账号与安全 | 多账号各自使用独立的 OAuth 和网页会话，支持应用锁、本机 TOTP 验证器、通知时段设置，以及导出诊断日志和崩溃记录。 |
| 阅读、加速与更新 | 支持中英文、深色模式、悬浮底栏和平板、折叠屏布局。可分别配置文件和下载加速镜像，筛选 Release 附件，从 Actions 产物中提取 APK，并继续中断的下载。 |

### 大型仓库的贡献统计

「最近活跃」只统计已加载的提交，包含合并提交。「贡献排名」使用 GitHub 返回的统计数据，其中排除了合并提交和空提交。两处数值可能不同。若 GitHub 只返回部分作者，`500+` 表示已确认至少有 500 人参与贡献。

公开仓库优先使用 GitHub 网页图表，必要时改用统计接口。图表数据超出本地缓存预算时，应用保留每位作者最近的周记录和全期累计数。使用计费网络时，可以手动选择何时加载排名。

### 翻译

点顶栏的翻译图标或悬浮球，打开「全局翻译」，再选双语对照或仅译文。图标亮起表示开关已打开，切换页面后仍然生效。长按图标可以直接开关。代码和已是目标语言的段落会保留原文。

只想翻译几个词时，长按选中文字，点「翻译」。这次操作不会改变全局开关。长按链接还可以单独翻译它显示的文字。

全局翻译默认关闭。可在「设置 → 翻译」中选择目标语言、翻译服务，也可以关闭划词翻译。在线翻译会把待翻译的文本发送给所选服务，无需另装插件。

### 下载与更新

从首页右上角打开「下载记录」，可筛选进行中或失败的任务，暂停、继续或转到后台下载。GitHub 提供 SHA-256 时，应用会在保存前校验文件。

在「设置 → 关于与更新」里可以查看更新说明，应用会匹配设备架构选择安装包，安装前由 Android 提示确认。仓库 Release 页面支持分享附件链接，有关联讨论时可以直接进入。

## 构建与贡献

需要 JDK 17 或更高版本和 Android SDK 36。仓库包含 Android `app` 模块（Kotlin、Compose UI 与 GitHub API）。

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
./gradlew :app:assembleRelease
```

构建读取本地 `keystore.properties` 或 `MOBILEGH_*` 签名环境变量，缺少发布密钥时回退到调试签名。

可用 `tools/readme_screenshots.sh` 在专用模拟器上运行中英文截图测试。提交问题时请附版本号、Android 版本、复现步骤和截图。

[提交 Issue](https://github.com/sheep-programmer/mobilegh/issues/new/choose)

## 许可证

MobileGH 项目自有代码采用 **GNU Lesser General Public License v3.0 或更高版本（`LGPL-3.0-or-later`）**。分发修改版本时须遵守许可证的源代码和通知要求。与其他代码链接使用时，适用 LGPL 的附加许可及其条件。 [LGPL 正文](LICENSE) | [GPL v3 基础条款](COPYING)

第三方代码、依赖和资源沿用各自的许可证或使用条款。 [内置网页资源的第三方声明](app/src/main/assets/web/THIRD_PARTY_LICENSES.txt)
