# MobileGH v0.46.0

现在可以只翻译选中的一句话，也可以打开全局翻译，换个页面继续读。把仓库加入 Star 列表后，就能直接返回浏览，保存会在后台完成。

## 翻译

- 轻点顶栏翻译图标或悬浮球，打开「全局翻译」。图标亮起表示开关已打开，长按可以直接开关。代码和已是目标语言的段落保留原文。
- 长按 README、评论或 HTML 预览中的文字，点「翻译」就能在应用内对照原文和译文。长按链接可以翻译链接文字。两种操作都不会改变全局开关。
- 自定义翻译服务新增「流式输出」和「推理强度」。服务支持时，划词和快捷翻译可以边接收边显示结果。

## Star 与探索

- 长按仓库页的 Star 按钮，点选一个 GitHub 列表后，选择面板就会收起。点「多选」可连续调整多个列表。保存失败可以重试。
- 「已 Star」默认先显示前 20 个仓库，往下滚动再继续加载。打开仓库时，有了仓库摘要就能先查找文件、搜索代码。
- 快速滚动探索页时，等卡片停稳再加载可见的 README 预览，减少无用请求和图片解码。

## Issue

- 修复了代码块被标成 `text`、字体不等宽和语法高亮丢失的问题。任务列表的复选框在大字号下也能完整显示。[浅色示例](https://github.com/sheep-programmer/mobilegh/blob/v0.46.0/docs/screenshots/zh/issue-markdown.png) · [深色大字示例](https://github.com/sheep-programmer/mobilegh/blob/v0.46.0/docs/screenshots/zh/issue-markdown-large-dark.png)
- 没有仓库写入权限时，创建 Issue 也会提交带默认标签或指派人的模板，由 GitHub 应用这些设置。手动修改仍需相应权限。
- 修复了完成网页授权后，上传 Issue 附件仍可能返回 422 的问题。若当前令牌无法上传，可按提示完成网页授权。

## 安装

从 v0.45.0 升级可以直接覆盖安装。大多数安卓手机选 `app-arm64-v8a-release.apk`，不确定设备架构时选 `app-universal-release.apk`。

[完整变更](https://github.com/sheep-programmer/mobilegh/compare/v0.45.0...v0.46.0)
