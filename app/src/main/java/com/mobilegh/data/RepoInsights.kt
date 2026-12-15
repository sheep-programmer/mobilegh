package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.DateTimeParseException

internal object RepoInsights {
    suspend fun activity(
        owner: String,
        name: String,
        force: Boolean,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
    ): List<WeekActivity> {
        val path = "/repos/$owner/$name/stats/commit_activity"
        repeat(4) { attempt ->
            if (attempt > 0) delay(1500L * attempt)
            val response = request(path, force || attempt > 0)
            when (response.code) {
                202 -> Unit
                204 -> return emptyList()
                else -> return Api.decodeJson(path, Api.ensureOk(response).body)
            }
        }
        throw ApiException(202, tr("GitHub 正在计算统计数据，请稍后下拉刷新"))
    }

    suspend fun contributors(
        owner: String,
        name: String,
        force: Boolean,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
    ): List<User> {
        val path = "/repos/$owner/$name/contributors?per_page=10&page=1"
        val response = request(path, force)
        if (response.contributorListTooLarge()) {
            throw ApiException(response.code, tr("仓库过大，GitHub 不提供贡献者列表；点「详细统计」可按最近的提交逐页查看。"), ApiException.Kind.Notice)
        }
        return when (response.code) {
            202 -> throw ApiException(202, tr("GitHub 正在生成贡献者列表，请稍后重试"))
            204 -> emptyList()
            else -> Api.decodeJson<List<User>>(path, Api.ensureOk(response).body).take(10)
        }
    }

    fun trafficDate(timestamp: String): String = try {
        LocalDate.parse(timestamp.substringBefore('T')).toString().takeLast(5)
    } catch (_: DateTimeParseException) {
        tr("未知")
    }
}
