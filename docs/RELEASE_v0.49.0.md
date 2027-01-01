# MobileGH v0.49.0

## English

### Batch uploads [#48](https://github.com/sheep-programmer/mobilegh/issues/48)

- The default commit message and completion count now reflect paths that changed. Files with identical content at different destinations keep their separate paths.
- Search the upload report to see what changed, what stayed the same and why a path was skipped. If nothing changed, the app skips the empty commit.
- Before committing, MobileGH checks the final file tree against the planned paths, contents and file modes. A mismatch stops the commit and identifies the affected paths.

### Explore and reading

- Explore loads the next batch earlier, looks up covers in groups and stores small previews on your device. Tap a cover to see the original.
- README outlines follow your translation settings. MobileGH keeps your place as translations arrive and reuses recent translations for public READMEs. Save multiple translation services and discover models and reasoning options where the service provides them.
- Play supported video links inline, open the original when embedding is unavailable, and save animated GIFs with their animation intact.
- The optional floating navigation bar lets content scroll behind it. Repository shortcuts hide Wiki when it is disabled or has no home page.

### Contributors and files

- Public repositories try GitHub’s web chart first for contributor rankings. The statistics API can take over if the chart is slow or unavailable. Large repositories can show weekly history beyond 52 weeks.
- Pinch or double-tap to zoom PDFs. Search text in supported office documents, browse more archive formats and inspect SO/ELF libraries, other binaries and fonts without running repository code.

### Installation

You can install this release over v0.48.1. Choose ARM64, ARMv7 or x86-64 for your device, or use the universal APK if you’re unsure. Check the download against `SHA256SUMS.txt`.

[Compare v0.48.1 with v0.49.0](https://github.com/sheep-programmer/mobilegh/compare/v0.48.1...v0.49.0)

## 中文

### 批量上传 [#48](https://github.com/sheep-programmer/mobilegh/issues/48)

- 默认提交信息和完成提示按实际变更的路径计数。内容相同、目标路径不同的文件会分别保留。
- 上传结果可以按路径搜索，分别列出已变更、未变化和跳过的文件，并说明跳过原因。全部文件都没有变化时，不会创建空提交。
- 创建提交前会逐项核对最终文件树中的路径、内容和文件模式。发现不一致时会停止提交，并列出有问题的路径。

### 探索与阅读

- 探索页更早加载下一批项目，批量查找封面，并在手机上缓存缩略图。点开封面仍可查看原图。
- README 大纲跟随正文翻译。译文出现时保留阅读位置，短时间内重看公开仓库可以复用译文。可保存多个翻译渠道，服务提供模型和推理档位信息时会自动读取。
- 部分视频可在页面内播放，无法嵌入时可直接打开原视频。保存 GIF 后保留动画。
- 开启悬浮底栏后，内容可以从底栏后方滚过。仓库未启用 Wiki 或还没有首页时，快捷入口会隐藏。

### 贡献者与文件预览

- 公开仓库的贡献排名优先读取 GitHub 网页图表。网页响应慢或不可用时，统计接口会接手。大仓库的周趋势也能查看 52 周以前的记录。
- PDF 支持双指和双击缩放。可以搜索部分办公文档的正文、浏览更多压缩包目录，查看 SO/ELF 动态库、其他二进制文件和字体样张，无需运行仓库中的代码。

### 安装

可以直接覆盖安装 v0.48.1。请按设备选择 ARM64、ARMv7 或 x86-64 安装包，不清楚设备架构时可选通用版。下载后可用 `SHA256SUMS.txt` 核对文件。

[查看 v0.48.1 到 v0.49.0 的代码变更](https://github.com/sheep-programmer/mobilegh/compare/v0.48.1...v0.49.0)
