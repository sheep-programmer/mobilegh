# MobileGH v0.48.0

## English

This release keeps the Android experience native while making account-dependent features share the same signed-in GitHub account. API authorization and the app's same-account GitHub web session are restored and refreshed together when GitHub still accepts the session.

### Highlights

- **Native account session**. App authorization and the matching GitHub web session are kept per account. App restart and account switching restore the correct session without mixing cookies between accounts. A revoked or expired GitHub session still requires the normal GitHub sign-in flow.
- **Profile pinned repositories**. The current user's pinned repositories can be arranged from a native Compose screen. Candidates are read through GitHub GraphQL, the save flow preserves pinned Gists, and the result is confirmed before the local profile cache changes.
- **Actions live output**. A native terminal-style screen follows running job output. Published logs use the GitHub API. When a running step has not published an API log yet, the app uses the authenticated GitHub session to read the same-origin live page and renders the result in the native screen.
- **Faster refresh**. Home publishes account and invitation updates without waiting for slow Star lists. Independent numbered pages can refresh in bounded parallel batches, while cursor-based lists keep their ordering and loading semantics. Existing content remains visible during secondary refreshes.
- **Images and README**. Progressive image loading, shared caching, safer animated-image handling and more predictable failure recovery reduce repeated work during scrolling and refresh.
- **Review and notification UI**. Pull request reviewers now have a full native screen with search and paging. Snackbar messages respect navigation bars, gesture areas and the keyboard instead of being covered by system controls.
- **Comments and Issue composition**. New comments, edited comments and Issue text support the searchable emoji picker. Markdown tools use grouped native controls. The GitHub status emoji rendering fix from [Issue #47](https://github.com/sheep-programmer/mobilegh/issues/47) is included.
- **Gist and repository reading**. Gist source browsing, native README rendering and related loading states have been tightened, with regression coverage for progressive images and cached content.

### Compatibility

Existing v0.47.0 users can install this version over the current app. The release provides ARM64, armeabi-v7a, x86-64 and universal APKs. Choose the universal package when the device architecture is unknown. Check `SHA256SUMS.txt` after downloading.

### Verification

The release was checked with the Debug and Release JVM suites, Release lint, Android instrumentation coverage for login, notification layout, image loading, profile pins, Actions output and reviewer navigation, plus translation and working-tree checks. Network timing measurements use local deterministic responses. They do not represent a guaranteed GitHub public-network latency.

[Compare v0.47.0...v0.48.0](https://github.com/sheep-programmer/mobilegh/compare/v0.47.0...v0.48.0)

## 中文

本版继续使用原生 Android 界面，并把依赖账号的能力统一到同一个 GitHub 账号下。应用授权和同账号的 GitHub 网站会话会一起恢复。只要 GitHub 仍接受现有会话，应用就会在后台维护它。会话被撤销、过期或需要二次验证时，仍需要按 GitHub 官方流程重新登录。

### 主要更新

- **统一账号会话**。应用授权和对应的 GitHub 网站会话按账号分开保存。重启应用或切换账号时会恢复正确会话，避免 Cookie 串号。
- **编辑主页置顶仓库**。当前用户可以从原生 Compose 页面整理主页置顶仓库。候选仓库通过 GitHub GraphQL 读取，保存时保留已经置顶的 Gist，确认成功后再更新本地资料缓存。
- **Actions 实时日志**。新增原生终端式页面跟随运行中的任务。GitHub 已发布的日志使用官方 API，运行中的步骤还没有 API 日志时，使用已经认证的同源 GitHub 会话读取动态页面，再显示到原生界面中。
- **刷新速度**。首页不再等待慢速 Star 列表才显示账号和邀请。独立编号分页会分批并发刷新，游标分页继续保持原有顺序。附加数据刷新时，已经显示的内容会继续保留。
- **图片和 README**。加入渐进式图片加载、共享缓存、更稳妥的动图处理和失败恢复，减少滚动及刷新时的重复解码和重复请求。
- **审查者和通知界面**。Pull Request 审查者改为带搜索和分页的原生全屏页面。通知撤销提示会避开系统导航栏、手势区域和键盘，不再被手机底部虚拟按键遮住。
- **评论和 Issue 输入**。新增评论、编辑评论和 Issue 正文都支持搜索表情。Markdown 工具改成分组后的原生控件。个人状态表情显示问题随 [Issue #47](https://github.com/sheep-programmer/mobilegh/issues/47) 修复。
- **Gist 和仓库阅读**。补充 Gist 源码浏览、原生 README 渲染和相关加载状态的处理，并增加渐进式图片与缓存场景的回归测试。

### 安装说明

v0.47.0 用户可以直接覆盖安装。发布页提供 ARM64、armeabi-v7a、x86-64 和通用版 APK。无法确定设备架构时选择通用版。下载后请用 `SHA256SUMS.txt` 核对文件。

### 验证情况

本版运行了 Debug 和 Release JVM 测试、Release lint、登录、通知布局、图片加载、主页置顶、Actions 日志和审查者导航等 Android 设备回归，以及翻译检查和工作树检查。网络测速使用本地确定性响应，不能代表 GitHub 公网环境中的固定延迟。

[查看 v0.47.0 到 v0.48.0 的完整变更](https://github.com/sheep-programmer/mobilegh/compare/v0.47.0...v0.48.0)
