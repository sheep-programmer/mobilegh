package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun validTagName(name: String) = RepoWrite.validBranch(name) &&
    name.split('/').none { it.startsWith('.') || it.endsWith(".lock") }

internal fun tagRefPath(tag: String): String {
    require(validTagName(tag)) { tr("标签名无效") }
    return "tags/${Api.encodePath(tag)}"
}

internal fun tagRefBody(tag: String, sha: String) = buildJsonObject {
    require(validTagName(tag)) { tr("标签名无效") }
    require(sha.matches(Regex("[0-9a-fA-F]{40}"))) { tr("提交 SHA 无效") }
    put("ref", "refs/tags/$tag")
    put("sha", sha)
}
