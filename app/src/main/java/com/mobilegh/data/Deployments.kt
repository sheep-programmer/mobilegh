package com.mobilegh.data

import kotlinx.serialization.Serializable

@Serializable
data class PagesSource(val branch: String? = null, val path: String? = null)

@Serializable
data class PagesSite(
    val htmlUrl: String? = null,
    val source: PagesSource? = null,
    val buildType: String? = null,
    val httpsEnforced: Boolean? = null,
    val status: String? = null,
)

@Serializable
data class PagesBuild(val status: String = "", val commit: String = "", val createdAt: String? = null)

@Serializable
data class Deployment(
    val id: Long,
    val environment: String = "",
    val sha: String = "",
    val ref: String = "",
    val creator: User? = null,
    val createdAt: String? = null,
    val description: String? = null,
)

@Serializable
data class DeploymentStatus(
    val state: String = "",
    val description: String? = null,
    val environmentUrl: String? = null,
    val targetUrl: String? = null,
    val logUrl: String? = null,
) {
    val destination: String? get() = listOfNotNull(environmentUrl, targetUrl, logUrl)
        .firstOrNull { it.startsWith("https://") || it.startsWith("http://") }
}
