# MobileGH v0.48.1

## English

### Explore

- Covers and avatars now appear as you scroll. Explore prepares the next row in either direction when your connection and GitHub request limits allow it. It also reuses cover downloads started on Home.
- Cover previews are sized for each column. Tap to open the original image. Supported GIF and animated WebP files can show their first frame before the download finishes.
- Explore can prepare images saved on your device even when network preloading is off. Opening large images also uses less temporary memory.

### Other performance improvements

- **Notifications** load saved read states in the background and reuse the results when you filter or mark many items at once.
- **Actions** skips collapsed lines when possible and reuses the combined view of live and published logs.
- **Recent pushes** checks the first branch, then reads up to three more branches at a time if needed. A slow branch no longer holds up every subsequent request.

### Installation

Install over v0.48.0 to keep your data. Choose the ARM64, ARMv7 or x86-64 APK for your device, or use the universal APK if you’re unsure. File checksums are in `SHA256SUMS.txt`.

[Compare v0.48.0 with v0.48.1](https://github.com/sheep-programmer/mobilegh/compare/v0.48.0...v0.48.1)

## 中文

### 探索

- 滑动时就能看到新加载的封面和头像。网络和 GitHub 请求额度允许时，向下刷或向上翻都会提前准备下一排。从首页切到探索时，正在下载的封面会继续加载。
- 封面按列宽解码，点开仍可查看原图。部分 GIF 和动态 WebP 图片可以在下载完成前先显示第一帧。
- 即使暂停了网络预加载，探索页仍会提前准备已保存在手机里的图片。打开大图时也减少了临时内存占用。

### 其他性能改进

- **通知**在后台读取本机保存的已读状态，筛选和批量标记时可以复用读取结果。
- **Actions** 查看长日志时会跳过无需显示的折叠内容，也减少了实时日志和已发布日志的重复合并。
- **最近推送**先读取第一个分支，记录不够时再分批读取其他分支，每批最多同时读取三个。遇到响应较慢的分支时，同批其他请求仍可继续。

### 安装

可以直接覆盖安装 v0.48.0，保留原有数据。请按设备选择 ARM64、ARMv7 或 x86-64 安装包，不清楚设备架构时可选通用版。文件校验值见 `SHA256SUMS.txt`。

[查看 v0.48.0 到 v0.48.1 的代码变更](https://github.com/sheep-programmer/mobilegh/compare/v0.48.0...v0.48.1)
