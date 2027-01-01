package com.mobilegh.data

import com.mobilegh.MainDispatcherRule
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.InetAddress
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class ParityApiIntegrationTest {
    @get:Rule val main = MainDispatcherRule()

    private fun withServer(block: suspend MockWebServer.() -> Unit) = runBlocking {
        val previous = Net.apiProxy
        Api.cacheDir = Files.createTempDirectory("parity-test").toFile().apply { deleteOnExit() }
        try {
            MockWebServer().use { server ->
                server.start(InetAddress.getByName("127.0.0.1"), 0)
                Net.apiProxy = server.url("/").toString().trimEnd('/')
                server.block()
            }
        } finally {
            Net.apiProxy = previous
        }
    }

    private fun MockWebServer.request() = requireNotNull(takeRequest(1, TimeUnit.SECONDS))
    private fun MockWebServer.respond(body: String, code: Int = 200) {
        enqueue(MockResponse.Builder().code(code).body(body).build())
    }

    private class UploadFixture(val paths: List<String> = listOf("src/A.kt", "src/B.kt", "module.prop")) : PackTransport {
        val base = "a".repeat(40)
        val oldTree = "b".repeat(40)
        val newTree = "c".repeat(40)
        val commit = "d".repeat(40)
        val blob = GitUpload.blobSha("same".toByteArray())
        var created: String? = null
        var packs = 0

        override suspend fun advertise(owner: String, name: String) = listOf(GitPack.Ref(base, "refs/heads/main"))

        override suspend fun push(
            owner: String, name: String, command: String, objects: List<Pair<String, PackObject>>,
            onObject: suspend (Int, String) -> Unit,
        ): GitPack.Receipt {
            assertEquals(listOf(blob), objects.map { it.first })
            val sink = okio.Buffer()
            GitPack.ReceiveBody(command, objects, onObject).writeTo(sink)
            assertTrue(sink.size > 0)
            packs++
            return GitPack.Receipt(200, listOf("unpack ok", "ok refs/heads/main"))
        }

        fun tree(id: String, files: List<String>): String {
            val entries = files.joinToString { """{"path":"$it","type":"blob","mode":"100644","sha":"$blob"}""" }
            return """{"tree":[$entries],"sha":"$id","truncated":false}"""
        }

        fun prepare(server: MockWebServer, existing: List<String>, actual: List<String> = paths, batches: Int = 1) = with(server) {
            fun enqueueBody(text: String) = enqueue(MockResponse.Builder().body(text).build())
            enqueueBody(base)
            enqueueBody("""{"sha":"$base","commit":{"tree":{"sha":"$oldTree"}}}""")
            enqueueBody(tree(oldTree, existing))
            repeat(batches - 1) { index -> enqueueBody("""{"sha":"${intermediateTree(index)}"}""") }
            enqueueBody("""{"sha":"$newTree"}""")
            enqueueBody(tree(newTree, actual))
        }

        fun intermediateTree(index: Int) = index.toString(16).padStart(40, '1')

        fun commitResponse(tree: String = newTree) =
            """{"sha":"$commit","tree":{"sha":"$tree"},"parents":[{"sha":"$base"}]}"""

        fun ref(branch: String, sha: String = commit) =
            """{"ref":"refs/heads/$branch","object":{"type":"commit","sha":"$sha"}}"""

        suspend fun upload(newBranch: Boolean = false) = GitUpload.run(
            "o", "n", if (newBranch) "work/fix" else "main", "main", paths.map { UploadItem(it, it, it) },
            "", newBranch, { "same".byteInputStream() }, onCommit = { created = it }, transport = this,
        )
    }

    @Test fun threeSelectedWithTwoUnchangedSendOneTreeEntryAndOneCommit() = withServer {
        val f = UploadFixture()
        f.prepare(this, f.paths.take(2))
        respond(f.commitResponse())
        respond(f.ref("main"))
        val result = f.upload()
        assertEquals(1, f.packs)
        assertEquals(f.paths.take(2), result.unchangedPaths)
        assertEquals(listOf("module.prop"), result.writtenPaths)
        assertEquals(f.commit, result.sha)
        assertEquals(7, requestCount)
        repeat(3) { assertEquals("GET", request().method) }
        val entries = Api.plain.parseToJsonElement(request().body!!.utf8()).jsonObject["tree"]!!.jsonArray
        assertEquals("module.prop", entries.single().jsonObject["path"]!!.jsonPrimitive.content)
        assertEquals("/repos/o/n/git/trees/${f.newTree}?recursive=1", request().target)
        assertEquals("Add module.prop", Api.plain.parseToJsonElement(request().body!!.utf8()).jsonObject["message"]!!.jsonPrimitive.content)
        assertEquals("PATCH", request().method)
    }

    @Test fun largeFolderKeepsEveryPathIncludingTheWorkflowAcrossFiveBatches() = withServer {
        val files = List(2400) { if (it == 500) ".github/workflows/ci.yml" else "src/$it.kt" }
        val f = UploadFixture(files)
        f.prepare(this, emptyList(), batches = 5)
        respond(f.commitResponse())
        respond(f.ref("main"))
        val result = f.upload()
        assertEquals("Add 2400 files", result.title)
        assertEquals(files, result.writtenPaths)
        assertEquals(1, f.packs)
        repeat(3) { request() }
        val sent = mutableListOf<String>()
        repeat(5) { index ->
            val write = request()
            assertEquals("/repos/o/n/git/trees", write.target)
            val body = Api.plain.parseToJsonElement(write.body!!.utf8()).jsonObject
            assertEquals(if (index == 0) f.oldTree else f.intermediateTree(index - 1), body["base_tree"]!!.jsonPrimitive.content)
            sent += body["tree"]!!.jsonArray.map { it.jsonObject["path"]!!.jsonPrimitive.content }
        }
        assertEquals(files, sent)
        assertEquals("/repos/o/n/git/trees/${f.newTree}?recursive=1", request().target)
        assertEquals("/repos/o/n/git/commits", request().target)
        assertEquals("/repos/o/n/git/refs/heads/main", request().target)
        assertEquals(11, requestCount)
    }

    @Test fun explicitWorkflowDenialExplainsThePermissionAndNeverRetriesTheWrite() = withServer {
        val f = UploadFixture(listOf(".github/workflows/ci.yml"))
        f.prepare(this, emptyList())
        respond(f.commitResponse())
        respond("""{"message":"refusing to allow a Personal Access Token to create or update workflow without workflow scope"}""", 403)
        val failure = runCatching { f.upload() }.exceptionOrNull()
        val reason = GitUpload.explain(requireNotNull(failure), f.created)
        assertTrue(reason.contains("工作流写入权限"))
        assertTrue(reason.contains(f.commit.take(7)))
        assertEquals(7, requestCount)
    }

    @Test fun missingFileOrDifferentCommitTreeStopsBeforeRefUpdate() = withServer {
        val lost = UploadFixture()
        lost.prepare(this, emptyList(), listOf("module.prop"))
        val error = runCatching { lost.upload() }.exceptionOrNull()
        assertTrue(error is ApiException && error.message.contains("src/A.kt"))
        assertNull(lost.created)
        assertEquals(5, requestCount)
        val wrong = UploadFixture()
        wrong.prepare(this, emptyList())
        respond(wrong.commitResponse(wrong.oldTree))
        assertTrue(runCatching { wrong.upload() }.exceptionOrNull() is ApiException)
        assertNull(wrong.created)
        assertEquals(11, requestCount)
    }

    @Test fun wrongRefResponseRequiresReadbackOfExactBranchWithoutReplayingWrite() = withServer {
        for (matches in listOf(true, false)) {
            val f = UploadFixture()
            f.prepare(this, emptyList())
            respond(f.commitResponse())
            respond(f.ref("main"))
            respond(f.ref("work/fix", if (matches) f.commit else f.base))
            val result = runCatching { f.upload(newBranch = true) }
            assertEquals(f.commit, f.created)
            if (matches) {
                assertEquals(f.paths, result.getOrThrow().writtenPaths)
                assertEquals("Add 3 files", result.getOrThrow().title)
            } else {
                val message = GitUpload.explain(requireNotNull(result.exceptionOrNull()), f.created)
                assertTrue(message.contains("不能确认分支"))
                assertTrue(message.contains(f.commit.take(7)))
            }
            repeat(3) { request() }
            val entries = Api.plain.parseToJsonElement(request().body!!.utf8()).jsonObject["tree"]!!.jsonArray
            assertEquals(f.paths, entries.map { it.jsonObject["path"]!!.jsonPrimitive.content })
            repeat(2) { request() }
            assertEquals("POST", request().method)
            val read = request()
            assertEquals("GET", read.method)
            assertEquals("/repos/o/n/git/ref/heads/work/fix", read.target)
        }
        assertEquals(16, requestCount)
    }

    @Test fun unchangedUploadReturnsAllPathsWithoutCreatingACommit() = withServer {
        val sha = "b".repeat(40)
        val tree = "a".repeat(40)
        val blob = GitUpload.blobSha("same".toByteArray())
        val paths = listOf("src/A.kt", ".github/workflows/ci.yml")
        val entries = paths.joinToString { """{"path":"$it","type":"blob","mode":"100644","sha":"$blob"}""" }
        respond(sha)
        respond("""{"sha":"$sha","commit":{"tree":{"sha":"$tree"}}}""")
        respond("""{"sha":"$tree","tree":[$entries],"truncated":false}""")
        val result = GitUpload.run("o", "n", "dev", "main", paths.map { UploadItem(it, it, it) },
            "", true, { "same".byteInputStream() })
        assertNull(result.sha)
        assertEquals(paths, result.unchangedPaths)
        assertTrue(result.writtenPaths.isEmpty())
        assertEquals("main", result.branch)
        assertEquals(3, requestCount)
        repeat(3) { assertEquals("GET", request().method) }
    }

    @Test fun uploadRequiresTheRequestedTreeAndPreservesGitlinks() = withServer {
        val tree = "c".repeat(40)
        val sub = "b".repeat(40)
        val entry = """{"path":"vendor/lib","mode":"160000","type":"commit","sha":"$sub"}"""
        respond("""{"sha":"$tree","tree":[$entry],"truncated":false}""")
        assertEquals(RepoBlob(sub, "160000"), GitHub.treeIndex("o", "n", tree).blobs["vendor/lib"])
        for (bad in listOf(
            """{}""",
            """{"sha":"$tree","truncated":false}""",
            """{"sha":"$sub","tree":[],"truncated":false}""",
            """{"sha":"$tree","tree":[$entry,$entry],"truncated":false}""",
        )) {
            respond(bad)
            assertTrue(runCatching { GitHub.treeIndex("o", "n", tree) }.exceptionOrNull() is ApiException)
        }
    }

    @Test fun commitDiffReadsRemainingFilesByImmutableSha() = withServer {
        val entries = (1..300).joinToString { """{"filename":"src/$it.kt"}""" }
        enqueue(MockResponse.Builder().setHeader("Link", "<https://api.github.com/repos/o/n/commits/main?page=2>; rel=\"next\"")
            .body("""{"sha":"abc1234","files":[$entries]}""").build())
        respond("""{"sha":"abc1234","files":[{"filename":".github/workflows/ci.yml"}]}""")
        val result = GitHub.commit("o", "n", "main", true)
        assertEquals("/repos/o/n/commits/main", request().target)
        assertEquals("/repos/o/n/commits/abc1234?page=2", request().target)
        assertEquals(301, result.files!!.size)
        assertEquals(".github/workflows/ci.yml", result.files.last().filename)
    }

    @Test fun aRepeatedCommitPageCannotInflateTheChangedFileCount() = withServer {
        val page = """{"sha":"abc1234","files":[{"filename":"x"}]}"""
        enqueue(MockResponse.Builder().setHeader("Link", "<https://example.org/?page=2>; rel=\"next\"").body(page).build())
        respond(page)
        val error = runCatching { GitHub.commit("o", "n", "abc1234", true) }.exceptionOrNull()
        assertTrue(error is ApiException && error.code == 409)
        assertEquals(2, requestCount)
    }

    @Test fun releaseRevalidationUsesTheServerValidatorAndHandlesMissingReleases() = withServer {
        val etag = "W/\"release-1\""
        enqueue(MockResponse.Builder().body("""{"tag_name":"v0.42.1"}""").setHeader("ETag", etag).build())
        enqueue(MockResponse.Builder().code(304).build())
        respond("{}", 404)
        val fresh = GitHub.latestReleaseConditional("o", "n", null, true) as ReleaseResult.Modified
        assertEquals("v0.42.1", fresh.release.tagName)
        assertEquals(etag, fresh.etag)
        assertEquals(ReleaseResult.NotModified, GitHub.latestReleaseConditional("o", "n", fresh.etag, true))
        assertEquals(ReleaseResult.NotFound, GitHub.latestReleaseConditional("o", "n", null, true))
        assertNull(request().headers["If-None-Match"])
        val conditional = request()
        assertEquals("/repos/o/n/releases/latest", conditional.target)
        assertEquals(etag, conditional.headers["If-None-Match"])
        assertNull(request().headers["If-None-Match"])
    }

    @Test fun suggestionWritesTheUpdatedFileToTheHeadForkWithItsCurrentBlobSha() = withServer {
        respond("""{"state":"open","head":{"ref":"fix/a","sha":"revision","repo":{"owner":{"login":"fork"},"name":"copy"}}}""")
        respond("""{"sha":"blob","type":"file","encoding":"base64","content":"${RepoWrite.encode("one\ntwo\n")}"}""")
        respond("""{"commit":{"sha":"new"}}""", 200)
        val suggestion = SuggestionCommit("fork", "copy", "fix/a", "revision", "src/a b", "blob", 2..2, listOf("two"), "three")
        suggestion.commit("base", "repo", 17, "Update a b")
        assertEquals("/repos/base/repo/pulls/17", request().target)
        assertEquals("/repos/fork/copy/contents/src/a%20b?ref=fix%2Fa", request().target)
        val write = request()
        assertEquals("PUT", write.method)
        assertEquals("/repos/fork/copy/contents/src/a%20b", write.target)
        val body = Api.plain.parseToJsonElement(requireNotNull(write.body).utf8()).jsonObject
        assertEquals("fix/a", body.str("branch"))
        assertEquals("blob", body.str("sha"))
        assertEquals("one\nthree\n", RepoWrite.decode(body.str("content")!!))
    }

    @Test fun changedHeadStopsBeforeAnyFileWrite() = withServer {
        respond("""{"state":"open","head":{"ref":"main","sha":"new","repo":{"owner":{"login":"o"},"name":"n"}}}""")
        val proposal = SuggestionCommit("o", "n", "main", "old", "README", "blob", 1..1, listOf("before"), "after")
        val error = runCatching { proposal.commit("o", "n", 1, "Edit") }.exceptionOrNull()
        assertEquals(409, (error as ApiException).code)
        assertEquals(1, requestCount)
    }

    @Test fun inlineReactionsAreRemovedUsingTheExistingReactionId() = withServer {
        respond("""{"id":1}""", 201)
        respond("""{"id":1}""")
        enqueue(MockResponse.Builder().code(204).build())
        assertTrue(GitHub.toggleReviewReaction("o", "n", 88, "heart"))
        assertFalse(GitHub.toggleReviewReaction("o", "n", 88, "heart"))
        assertEquals("/repos/o/n/pulls/comments/88/reactions", request().target)
        assertEquals("POST", request().method)
        val removal = request()
        assertEquals("DELETE", removal.method)
        assertEquals("/repos/o/n/pulls/comments/88/reactions/1", removal.target)
    }

    @Test fun keyScopesAndAccessFailuresStaySpecificToTheirCategory() = withServer {
        enqueue(MockResponse.Builder().body("[]").setHeader("X-OAuth-Scopes", "read:public_key").build())
        respond("{}", 404)
        respond("{}", 401)
        val keys = GitHub.developerKeys(KeyCategory.Authentication)
        assertFalse(keys.canAdd)
        assertFalse(keys.canDelete)
        val missing = runCatching { GitHub.developerKeys(KeyCategory.Signing) }.exceptionOrNull()
        assertTrue(missing!!.message.orEmpty().contains("read:ssh_signing_key"))
        val expired = runCatching { GitHub.developerKeys(KeyCategory.Gpg) }.exceptionOrNull()
        assertEquals(401, (expired as ApiException).code)
        assertEquals("/user/keys?per_page=100&page=1", request().target)
        assertEquals("/user/ssh_signing_keys?per_page=100&page=1", request().target)
        assertEquals("/user/gpg_keys?per_page=100&page=1", request().target)
    }

    @Test fun linkedBranchesSubscriptionAndCommentModerationSendTypedGraphqlInputs() = withServer {
        respond("""{"data":{"node":{"linkedBranches":{"nodes":[{"ref":{"name":"work","repository":{"name":"app","owner":{"login":"octo"}}}},{"ref":null}]}}}}""")
        assertEquals(listOf(LinkedBranch("octo", "app", "work")), GitHub.linkedBranches("I_1"))
        assertEquals("/graphql", request().target)
        respond("""{"data":{"node":{"viewerCanSubscribe":true,"viewerSubscription":"UNSUBSCRIBED"}}}""")
        assertEquals(false, GitHub.threadSubscription("I_1"))
        request()
        respond("""{"data":{"updateSubscription":{"subscribable":{"viewerSubscription":"SUBSCRIBED"}}}}""")
        assertTrue(GitHub.updateSubscription("I_1", true))
        val subscription = Api.plain.parseToJsonElement(requireNotNull(request().body).utf8())
        assertEquals("SUBSCRIBED", subscription.obj("variables").str("state"))
        respond("""{"data":{"minimizeComment":{"minimizedComment":{"isMinimized":true,"minimizedReason":"spam","viewerCanUnminimize":true}}}}""")
        val hidden = GitHub.setCommentMinimized("C_1", CommentClassifier.SPAM)
        assertTrue(hidden.minimized && hidden.canChange)
        val mutation = Api.plain.parseToJsonElement(requireNotNull(request().body).utf8())
        assertEquals("C_1", mutation.obj("variables").obj("input").str("subjectId"))
        assertEquals("SPAM", mutation.obj("variables").obj("input").str("classifier"))
        respond("""{"data":{"unminimizeComment":{"unminimizedComment":{"isMinimized":false,"viewerCanMinimize":true}}}}""")
        assertFalse(GitHub.setCommentMinimized("C_1", null).minimized)
        val restore = Api.plain.parseToJsonElement(requireNotNull(request().body).utf8())
        assertNull(restore.obj("variables").obj("input").str("classifier"))
    }

    @Test fun inaccessiblePagesCanStillHaveUsefulDeployments() = withServer {
        respond("{}", 404)
        respond("""[{"id":8}]""")
        assertTrue(GitHub.hasDeployments("o", "r", true, true))
        assertEquals("/repos/o/r/pages", request().target)
        assertEquals("/repos/o/r/deployments?per_page=1", request().target)
        respond("""[{"id":8,"ref":"main"}]""")
        assertEquals("main", GitHub.deployments("o", "r", true).single().ref)
        assertEquals("/repos/o/r/deployments?per_page=50&page=1", request().target)
        respond("""[{"state":"success"}]""")
        assertEquals("success", GitHub.deploymentStatus("o", "r", 8, true)?.state)
        assertEquals("/repos/o/r/deployments/8/statuses?per_page=1", request().target)
    }

    @Test fun collaboratorInviteOmitsPermissionForPersonalReposAndIncludesItForOrgs() = withServer {
        respond("", 201)
        GitHub.addCollaborator("alice", "repo", "bob", permission = null)
        val personalReq = request()
        assertEquals("PUT", personalReq.method)
        assertEquals("/repos/alice/repo/collaborators/bob", personalReq.target)
        assertEquals("", personalReq.body?.utf8().orEmpty())

        respond("", 201)
        GitHub.addCollaborator("acme", "repo", "bob", permission = "pull")
        val orgReq = request()
        assertEquals("PUT", orgReq.method)
        assertEquals("/repos/acme/repo/collaborators/bob", orgReq.target)
        assertEquals("pull", Api.plain.parseToJsonElement(orgReq.body!!.utf8()).jsonObject["permission"]!!.jsonPrimitive.content)
    }

    @Test fun accountExtrasEndpointsSendSpecCompliantVerbsPathsAndBodies() = withServer {
        respond("", 204)
        AccountExtras.deleteEmail("dev@example.com")
        val delEmail = request()
        assertEquals("DELETE", delEmail.method)
        assertEquals("/user/emails", delEmail.target)
        assertEquals(listOf("dev@example.com"), Api.plain.parseToJsonElement(delEmail.body!!.utf8()).jsonObject["emails"]!!.jsonArray.map { it.jsonPrimitive.content })

        respond("[]", 200)
        AccountExtras.setEmailVisibility("private")
        val vis = request()
        assertEquals("PATCH", vis.method)
        assertEquals("/user/email/visibility", vis.target)
        val visBody = Api.plain.parseToJsonElement(vis.body!!.utf8()).jsonObject
        assertEquals("private", visBody["visibility"]!!.jsonPrimitive.content)
        assertFalse(visBody.containsKey("email"))

        respond("""[{"provider":"generic","url":"https://example.com/@dev"}]""", 201)
        val added = AccountExtras.addSocialAccount("https://example.com/@dev")
        assertEquals("https://example.com/@dev", added.single().url)
        val addSocial = request()
        assertEquals("POST", addSocial.method)
        assertEquals("/user/social_accounts", addSocial.target)
        assertEquals(listOf("https://example.com/@dev"), Api.plain.parseToJsonElement(addSocial.body!!.utf8()).jsonObject["account_urls"]!!.jsonArray.map { it.jsonPrimitive.content })

        respond("", 204)
        AccountExtras.removeSocialAccount("https://example.com/@dev")
        val delSocial = request()
        assertEquals("DELETE", delSocial.method)
        assertEquals("/user/social_accounts", delSocial.target)
        assertEquals(listOf("https://example.com/@dev"), Api.plain.parseToJsonElement(delSocial.body!!.utf8()).jsonObject["account_urls"]!!.jsonArray.map { it.jsonPrimitive.content })

        respond("""{"id":777,"login":"bob"}""", 200)
        respond("""{"id":99,"login":"bob","role":"direct_member"}""", 201)
        val invited = AccountExtras.inviteToOrg("acme", "bob", null, "direct_member")
        assertEquals(99L, invited.id)
        assertEquals("/users/bob", request().target)
        val inviteReq = request()
        assertEquals("POST", inviteReq.method)
        assertEquals("/orgs/acme/invitations", inviteReq.target)
        assertEquals(777L, Api.plain.parseToJsonElement(inviteReq.body!!.utf8()).jsonObject["invitee_id"]!!.jsonPrimitive.long)
    }

    @Test fun updatePagesAccepts204AndSbomHandles204AndSpdxEnvelope() = withServer {
        respond("", 204)
        GitHub.updatePages("o", "r", buildJsonObject { put("source", buildJsonObject { put("branch", "main"); put("path", "/") }) })
        val pagesReq = request()
        assertEquals("PUT", pagesReq.method)
        assertEquals("/repos/o/r/pages", pagesReq.target)

        respond("", 204)
        assertTrue(RepoInsights.sbom("o", "r", force = true).packages.isEmpty())
        assertEquals("/repos/o/r/dependency-graph/sbom", request().target)

        respond("", 204)
        assertTrue(RepoInsights.participation("o", "r", force = true).all.isEmpty())
        assertEquals("/repos/o/r/stats/participation", request().target)
    }

    @Test fun repoOpsAndReleasesEncodeSlashesInSingleSegments() = withServer {
        respond("{}", 200)
        RepoOps.updateBranchProtection("o", "r", "release/1.0", branchProtectionPayload())
        assertEquals("/repos/o/r/branches/release%2F1.0/protection", request().target)

        respond("""{"name":"prod/us"}""", 200)
        RepoOps.environment("o", "r", "prod/us", force = true)
        assertEquals("/repos/o/r/environments/prod%2Fus", request().target)

        respond("""{"id":1,"tag_name":"v1.0 beta"}""", 200)
        assertEquals("v1.0 beta", GitHub.releaseByTag("o", "r", "v1.0 beta", force = true)?.tagName)
        assertEquals("/repos/o/r/releases/tags/v1.0%20beta", request().target)
    }
}
