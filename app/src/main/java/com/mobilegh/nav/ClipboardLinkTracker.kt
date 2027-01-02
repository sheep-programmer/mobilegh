package com.mobilegh.nav

/**
 * 剪贴板里的 GitHub 链接提示。
 * - 只认完整链接、无协议地址、owner/repo 或克隆地址，普通文字不提示；
 * - 同一次前台会话内（比如弹窗拿走焦点又回来）不重复提示；
 * - 未开启重复提示时，同一条已提示过或应用内复制过的链接切回前台不会再次弹出，直到剪贴板内容改变；
 * - 开启重复提示时，每次从其他应用切回本应用都会再提示一次。
 */
class ClipboardLinkTracker {
    data class Update(val link: Links.RepositoryLink?)

    /** 本次前台会话是否已经处理过：提示过，或是应用内复制 */
    private var handled = false

    /** 上次已提示或应用内复制的链接目标；未开启重复提示时用于去重 */
    private var lastHandledTarget: Screen? = null

    fun inspect(texts: List<String>, repeatSameLink: Boolean = false): Update? {
        if (handled) return null
        val link = texts.firstNotNullOfOrNull(Links::clipboardLink)
        if (link == null) {
            lastHandledTarget = null
            return null
        }
        if (!repeatSameLink && link.target == lastHandledTarget) {
            handled = true
            return null
        }
        handled = true
        lastHandledTarget = link.target
        return Update(link)
    }

    /** 应用内自己复制的内容：本次前台会话不提示；未开启重复提示时，切回前台也不再提示。 */
    fun note(texts: List<String>) {
        handled = true
        lastHandledTarget = texts.firstNotNullOfOrNull(Links::clipboardLink)?.target
    }

    /** 应用退到后台：新的前台会话开始，下次回来可重新检查剪贴板。 */
    fun onBackground() {
        handled = false
    }

    /** 关闭剪贴板提示时清空状态，重新开启后从当前剪贴板重新判断。 */
    fun reset() {
        handled = false
        lastHandledTarget = null
    }
}
