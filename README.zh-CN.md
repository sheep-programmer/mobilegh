# MobileGH

MobileGH 是一款使用 Kotlin 和 Jetpack Compose 开发的原生 Android GitHub 客户端。你可以在手机或平板上浏览仓库、阅读代码和提交历史、审查 Pull Request、查看 Actions 日志和下载 Release。

[English](README.md) | [下载最新版](https://github.com/sheep-programmer/mobilegh/releases/latest) | [反馈问题](https://github.com/sheep-programmer/mobilegh/issues)

## 界面预览

截图采集自运行 MobileGH v0.41.7 的 Android 模拟器，使用虚构账号和本地测试数据。

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/zh/01-home.png" alt="首页工作台与快捷入口" width="240"><br>首页工作台</td>
    <td align="center"><img src="docs/screenshots/zh/feed.png" alt="动态列表和分类筛选" width="240"><br>动态</td>
    <td align="center"><img src="docs/screenshots/zh/commit-graph.png" alt="带分支、标签和合并连线的提交树图" width="240"><br>提交树图</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/zh/03-repo.png" alt="仓库详情与快捷操作" width="240"><br>仓库详情</td>
    <td align="center"><img src="docs/screenshots/zh/03-star-tab.png" alt="已 Star 的仓库与列表入口" width="240"><br>Star</td>
    <td align="center"><img src="docs/screenshots/zh/28-explore.png" alt="探索热门推荐与仓库预览" width="240"><br>探索</td>
  </tr>
</table>

<details>
<summary>更多截图（提交历史、阅读与审查、深色模式和平板）</summary>

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/zh/02-repos.png" alt="仓库列表和搜索" width="240"><br>仓库列表</td>
    <td align="center"><img src="docs/screenshots/zh/commit-list.png" alt="提交历史的列表视图" width="240"><br>提交列表</td>
    <td align="center"><img src="docs/screenshots/zh/19-file-readme.png" alt="原生 README 渲染" width="240"><br>原生 README</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/zh/04-issue.png" alt="Issue 正文与协作操作" width="240"><br>Issue 讨论</td>
    <td align="center"><img src="docs/screenshots/zh/05-diff-split.png" alt="左右分栏代码对比" width="240"><br>分栏 Diff</td>
    <td align="center"><img src="docs/screenshots/zh/21-job-log-dark.png" alt="深色模式 Actions 日志" width="240"><br>Actions 日志</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/zh/dark/home.png" alt="深色模式首页" width="240"><br>深色首页</td>
    <td align="center"><img src="docs/screenshots/zh/dark/feed.png" alt="深色模式动态页" width="240"><br>深色动态</td>
  </tr>
</table>

<img src="docs/screenshots/zh/26-tablet-settings.png" alt="平板横屏左侧导航与全宽设置页" width="800">

</details>

## 下载与登录

支持 **Android 8.0（API 26）及以上**。当前版本为 **v0.43.0**，各架构的安装包和校验值见最新 Release。 [Release 说明](docs/RELEASE_v0.43.0.md)

| 设备 | 安装包 |
| --- | --- |
| 大多数安卓手机和平板 | `app-arm64-v8a-release.apk` |
| 旧款 32 位 ARM 设备 | `app-armeabi-v7a-release.apk` |
| x86-64 设备或模拟器 | `app-x86_64-release.apk` |
| 不确定架构 | `app-universal-release.apk` |

每个 Release 附有 `SHA256SUMS.txt`。安装后可用 GitHub 授权登录，也可以使用个人访问令牌（PAT）。仓库操作取决于账号权限、授权范围和组织策略。 [认证与权限说明](docs/AUTH_CAPABILITIES.md)

## 主要功能

| 场景 | 在 MobileGH 中可以做什么 |
| --- | --- |
| 浏览仓库 | 原生阅读 README，支持目录跳转、相对链接、图片与表格缩放、视频、公式和 SVG 图表。其他 Markdown 文件也可以缩放。可在仓库内搜索代码、浏览符号大纲、查看 Blame、比较分支和排列 Fork。提交树图和列表都显示分支与标签。 |
| 搜索与筛选 | 点选标签即可修改语言、最少 Star 数、Issue 状态或文件路径等条件。重新打开历史搜索时会恢复关键词和筛选条件。 |
| 协作与审查 | 阅读和编辑 Issue、PR 与 Discussions，支持模板和 YAML 表单、Issue Type、父子 Issue、依赖关系、Saved Replies、草稿与附件预览。审查时可写行内评论和代码建议，按提交或分栏查看 Diff，并同步已阅状态。 |
| GitHub Actions | 在应用内跟踪任务和每一步的进度，GitHub 提供日志后即可查看。可跳到失败步骤、搜索并导出日志，按权限触发、重跑或审批部署。管理权限、Secrets、Variables、Runners 和 Caches，查看 Actions 和存储配额。 |
| 上传与仓库维护 | 导入仓库、编辑文件、创建分支、管理 Release，修改组织资料和头像。可多选文件或文件夹一次提交，超出 GitHub 普通文件限制时使用 Git LFS（最高 2 GiB）。 |
| 日常工作台 | 自定义首页快捷入口和收藏夹，管理 GitHub 和本机 Star 列表，按仓库批量处理通知，查看贡献热力图和成就。重新打开仓库时先显示缓存再后台更新，讨论和评论会恢复已加载的分页。 |
| 账号与安全 | 多账号各自使用独立的 OAuth 和网页会话，支持应用锁、本机 TOTP 验证器、通知时段设置，以及导出诊断日志和崩溃记录。 |
| 阅读、加速与更新 | 支持中英文、深色模式、悬浮底栏和平板、折叠屏布局。可分别配置文件和下载加速镜像，筛选 Release 附件，从 Actions 产物中提取 APK，并继续中断的下载。 |

### 离线翻译

默认关闭。在「设置 → 外观与语言 → 阅读」开启后，按提示下载并安装独立组件，再下载中英互译模型。模型通过完整性校验和双向试译后，开关才会开启。其他语言可按需下载。

开启后，页面右上角的「⋯」可在译文和原文之间切换。正文在设备上翻译，译文只在本次会话内存中缓存。独立组件及下载的语言模型保留在设备上，主安装包无需携带翻译引擎。

### 下载与更新

从首页右上角可随时打开下载记录。下载详情和记录面板可用右上角横线图标最小化，也可彻底关闭面板，任务和文件仍可从下载记录找回。GitHub 提供 SHA-256 的附件会在保存前校验。

应用内在线更新使用独立于普通下载的更新提示与进度界面，更新安装包下载完成后会自动拉起系统安装器。网络设置支持分别配置「文件与图片」和「下载与克隆」加速镜像。

## 构建与贡献

需要 JDK 17 或更高版本和 Android SDK 36。仓库包含 `app`（Kotlin、Compose UI 与 GitHub API）及 `translation-plugin`（可单独安装的离线翻译组件）。

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
./gradlew :app:assembleRelease :translation-plugin:assembleRelease
```

维护 Release 时，将 `translation-plugin/build/outputs/apk/release/translation-plugin-release.apk` 以 `mobilegh-offline-translation.apk` 的名称加入同一 Release。主包与组件须使用同一签名证书，GitHub Release 资产须提供 SHA-256 摘要。构建读取本地 `keystore.properties` 或 `MOBILEGH_*` 签名环境变量，缺少发布密钥时回退到调试签名。

可用 `tools/readme_screenshots.sh` 在专用模拟器上运行中英文截图测试。提交问题时请附版本号、Android 版本、复现步骤和截图。

[功能清单](docs/FEATURES.md) | [发布回归清单](docs/RELEASE_REGRESSION.md) | [提交 Issue](https://github.com/sheep-programmer/mobilegh/issues/new/choose)

## 许可证

MobileGH 项目自有代码采用 **GNU Lesser General Public License v3.0 或更高版本（`LGPL-3.0-or-later`）**。分发修改版本时须遵守许可证的源代码和通知要求。与其他代码链接使用时，适用 LGPL 的附加许可及其条件。 [LGPL 正文](LICENSE) | [GPL v3 基础条款](COPYING)

第三方代码、依赖和资源沿用各自的许可证或使用条款，包括可选翻译组件使用的 Google ML Kit。 [内置网页资源的第三方声明](app/src/main/assets/web/THIRD_PARTY_LICENSES.txt)
