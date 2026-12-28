package com.mobilegh.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.builtins.ListSerializer
import java.util.Locale
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

data class OrganizationDirectory(
    val orgs: List<Org>,
    val warnings: List<String>,
    val scopes: String?,
)

/** Memberships and repository owners are complementary, not proof that an app is approved. */
object OrganizationAccess {
    private data class Source(
        val orgs: Collection<Org>, val warnings: List<String>, val scopes: String?, val succeeded: Boolean,
    )

    suspend fun read(force: Boolean, includeRepositoryOwners: Boolean = true): OrganizationDirectory = coroutineScope {
        val generation = Session.generation

        suspend fun <T> readPages(
            path: String, label: String, decode: (String) -> List<T>, toOrg: (T) -> Org?,
        ): Source {
            val orgs = linkedMapOf<String, Org>()
            val warnings = mutableListOf<String>()
            var scopes: String? = null
            var succeeded = false
            try {
                for (page in 1..20) {
                    if (Session.generation != generation) throw CancellationException("Account changed")
                    val r = Api.call("GET", "$path${if ('?' in path) '&' else '?'}per_page=100&page=$page", force = force)
                    r.headers["x-oauth-scopes"]?.let { scopes = it }
                    if (r.headers["x-github-sso"] != null) warnings += trf("{0}：请检查 GitHub 的 SSO 授权", label)
                    Api.ensureOk(r)
                    val list = decode(r.body)
                    succeeded = true
                    for (item in list) {
                        val org = toOrg(item) ?: continue
                        if (org.login.isNotBlank()) orgs[org.login.lowercase(Locale.ROOT)] = org
                    }
                    if (list.size < 100) break
                    if (page == 20) warnings += trf("{0}：已读取 2,000 条，列表可能不完整", label)
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                warnings += "$label：${e.networkHint() ?: e.message ?: tr("读取失败")}"
            }
            return Source(orgs.values, warnings, scopes, succeeded)
        }

        val listed = async {
            readPages("/user/orgs", tr("组织列表"), { Api.json.decodeFromString(ListSerializer(Org.serializer()), it) }) { it }
        }
        val memberships = async {
            readPages("/user/memberships/orgs?state=active", tr("组织成员身份"), {
                Api.json.decodeFromString(ListSerializer(OrgMembership.serializer()), it)
            }) { if (it.state == "active") it.organization else null }
        }
        // Fork 的目的地只来自组织成员关系，完整权限诊断才需要遍历可访问仓库。
        val owners = if (includeRepositoryOwners) async {
            readPages("/user/repos?affiliation=owner,collaborator,organization_member&sort=pushed", tr("可访问仓库"), {
                Api.json.decodeFromString(ListSerializer(Repo.serializer()), it)
            }) { repo ->
                if (repo.isPrivate) Net.markPrivate(repo.fullName)
                if (repo.owner.type == "Organization") Org(login = repo.owner.login, avatarUrl = repo.owner.avatarUrl) else null
            }
        } else null
        val sources = listOfNotNull(listed.await(), memberships.await(), owners?.await())
        if (Session.generation != generation) throw CancellationException("Account changed")
        val warnings = sources.flatMapTo(mutableListOf()) { it.warnings }
        if (sources.none { it.succeeded }) throw ApiException(-1, warnings.joinToString("\n"))
        val orgs = sources.flatMap { it.orgs }.associateBy { it.login.lowercase(Locale.ROOT) }
        val scopes = sources.mapNotNull { it.scopes }.lastOrNull()
        val scopeSet = scopes?.split(',')?.map { it.trim() }?.toSet()
        if (scopeSet != null && scopeSet.none { it in setOf("read:org", "write:org", "admin:org", "repo") }) {
            warnings += tr("缺少 read:org 权限，可能无法列出你加入的所有组织")
        }
        OrganizationDirectory(orgs.values.sortedBy { it.login.lowercase(Locale.ROOT) }, warnings.distinct(), scopes)
    }

    data class Check(val name: String, val ok: Boolean, val message: String, val ssoUrl: String? = null)

    suspend fun check(org: String): List<Check> {
        require(org.matches(Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}"))) { tr("组织名称格式无效") }
        return listOf(tr("成员身份") to "/user/memberships/orgs/$org", tr("仓库列表") to "/orgs/$org/repos?per_page=1&type=all").map { (label, path) ->
            try {
                val r = Api.call("GET", path, force = true)
                val sso = r.headers["x-github-sso"]
                val url = sso?.substringAfter("url=", "")?.substringBefore(';')?.trim()
                    ?.takeIf { it.startsWith("https://github.com/") }
                val message = when {
                    sso?.startsWith("required") == true -> tr("请先通过组织的 SSO 验证，为当前账号授权")
                    r.code == 403 -> tr("GitHub 拒绝了访问。请检查组织是否已批准此应用，以及 Token 策略、权限和 API 配额")
                    r.code == 404 -> tr("无法确认成员身份。组织可能不存在，你可能还没加入，或当前账号无权查看")
                    r.code in 200..299 -> if (label == tr("成员身份")) {
                        val member = Api.json.decodeFromString(OrgMembership.serializer(), r.body)
                        "${if (member.state == "active") tr("已加入") else trf("状态：{0}", member.state)}  ${member.role}"
                    } else {
                        val count = Api.json.decodeFromString(ListSerializer(Repo.serializer()), r.body).size
                        if (count > 0) tr("能查看仓库，但不一定能访问组织内的全部仓库") else tr("没有查到仓库，可能是访问权限有限")
                    }
                    else -> trf("请求失败（{0}）", r.code)
                }
                Check(label, r.code in 200..299 && sso?.startsWith("required") != true, message, url)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { Check(label, false, e.networkHint() ?: e.message ?: tr("读取失败")) }
        }
    }
}
