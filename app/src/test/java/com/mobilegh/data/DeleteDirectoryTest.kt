package com.mobilegh.data

import com.mobilegh.MainDispatcherRule
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.InetAddress
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class DeleteDirectoryTest {
    @get:Rule val main = MainDispatcherRule()

    private val headSha = "1".repeat(40)
    private val rootTree = "2".repeat(40)
    private val dirTree = "3".repeat(40)
    private val subTree = "4".repeat(40)
    private val readmeBlob = "5".repeat(40)
    private val keptBlob = "6".repeat(40)
    private val newSubTree = "7".repeat(40)
    private val newRootTree = "8".repeat(40)
    private val newCommit = "9".repeat(40)

    private fun withServer(block: suspend MockWebServer.() -> Unit) = runBlocking {
        val previous = Net.apiProxy
        Api.cacheDir = Files.createTempDirectory("delete-dir-test").toFile().apply { deleteOnExit() }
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

    private fun MockWebServer.respond(body: String, code: Int = 200) {
        enqueue(MockResponse.Builder().code(code).body(body).build())
    }

    private fun MockWebServer.req() = requireNotNull(takeRequest(1, TimeUnit.SECONDS))

    @Test fun deletesTopLevelDirectoryAndKeepsSiblings() = withServer {
        respond("""{"ref":"refs/heads/main","object":{"sha":"$headSha","type":"commit"}}""")
        respond("""{"sha":"$headSha","commit":{"tree":{"sha":"$rootTree"}}}""")
        respond(
            """{"sha":"$rootTree","truncated":false,"tree":[
                {"path":"README.md","mode":"100644","type":"blob","sha":"$readmeBlob"},
                {"path":".github","mode":"040000","type":"tree","sha":"$dirTree"}
            ]}"""
        )
        respond("""{"sha":"$newRootTree"}""")
        respond("""{"sha":"$newCommit","tree":{"sha":"$newRootTree"},"parents":[{"sha":"$headSha"}]}""")
        respond("""{"ref":"refs/heads/main","object":{"sha":"$newCommit","type":"commit"}}""")

        val sha = GitHub.deleteDirectory("me", "repo", ".github", "Delete .github", "main")
        assertEquals(newCommit, sha)

        assertEquals("/repos/me/repo/git/ref/heads/main", req().target)
        assertEquals("/repos/me/repo/commits/$headSha", req().target)
        assertEquals("/repos/me/repo/git/trees/$rootTree", req().target)

        val treeReq = req()
        assertEquals("POST", treeReq.method)
        assertEquals("/repos/me/repo/git/trees", treeReq.target)
        val treeBody = Api.plain.parseToJsonElement(treeReq.body!!.utf8()).jsonObject
        assertFalse(treeBody.containsKey("base_tree"))
        val kept = treeBody["tree"]!!.jsonArray
        assertEquals(1, kept.size)
        assertEquals("README.md", kept[0].jsonObject["path"]!!.jsonPrimitive.content)
        assertEquals(readmeBlob, kept[0].jsonObject["sha"]!!.jsonPrimitive.content)

        val commitReq = req()
        assertEquals("POST", commitReq.method)
        val commitBody = Api.plain.parseToJsonElement(commitReq.body!!.utf8()).jsonObject
        assertEquals("Delete .github", commitBody["message"]!!.jsonPrimitive.content)
        assertEquals(newRootTree, commitBody["tree"]!!.jsonPrimitive.content)

        val refReq = req()
        assertEquals("PATCH", refReq.method)
        assertEquals("/repos/me/repo/git/refs/heads/main", refReq.target)
        val refBody = Api.plain.parseToJsonElement(refReq.body!!.utf8()).jsonObject
        assertEquals(newCommit, refBody["sha"]!!.jsonPrimitive.content)
    }

    @Test fun prunesEmptyParentDirectoryWhenDeletingNestedDirectory() = withServer {
        respond("""{"ref":"refs/heads/main","object":{"sha":"$headSha","type":"commit"}}""")
        respond("""{"sha":"$headSha","commit":{"tree":{"sha":"$rootTree"}}}""")
        // root -> README.md + src
        respond(
            """{"sha":"$rootTree","truncated":false,"tree":[
                {"path":"README.md","mode":"100644","type":"blob","sha":"$readmeBlob"},
                {"path":"src","mode":"040000","type":"tree","sha":"$dirTree"}
            ]}"""
        )
        // src -> only nested dir "old"
        respond(
            """{"sha":"$dirTree","truncated":false,"tree":[
                {"path":"old","mode":"040000","type":"tree","sha":"$subTree"}
            ]}"""
        )
        // Because src becomes empty, only root is rebuilt without src!
        respond("""{"sha":"$newRootTree"}""")
        respond("""{"sha":"$newCommit","tree":{"sha":"$newRootTree"},"parents":[{"sha":"$headSha"}]}""")
        respond("""{"ref":"refs/heads/main","object":{"sha":"$newCommit","type":"commit"}}""")

        val sha = GitHub.deleteDirectory("me", "repo", "src/old", "Remove old", "main")
        assertEquals(newCommit, sha)

        req() // ref
        req() // commit
        req() // root tree
        req() // src tree
        val treeReq = req()
        val treeBody = Api.plain.parseToJsonElement(treeReq.body!!.utf8()).jsonObject
        val entries = treeBody["tree"]!!.jsonArray
        assertEquals(1, entries.size)
        assertEquals("README.md", entries[0].jsonObject["path"]!!.jsonPrimitive.content)
    }

    @Test fun rebuildsParentTreeWhenNestedDirectoryHasSibling() = withServer {
        respond("""{"ref":"refs/heads/main","object":{"sha":"$headSha","type":"commit"}}""")
        respond("""{"sha":"$headSha","commit":{"tree":{"sha":"$rootTree"}}}""")
        respond(
            """{"sha":"$rootTree","truncated":false,"tree":[
                {"path":"src","mode":"040000","type":"tree","sha":"$dirTree"}
            ]}"""
        )
        respond(
            """{"sha":"$dirTree","truncated":false,"tree":[
                {"path":"keep.kt","mode":"100644","type":"blob","sha":"$keptBlob"},
                {"path":"old","mode":"040000","type":"tree","sha":"$subTree"}
            ]}"""
        )
        respond("""{"sha":"$newSubTree"}""")
        respond("""{"sha":"$newRootTree"}""")
        respond("""{"sha":"$newCommit","tree":{"sha":"$newRootTree"},"parents":[{"sha":"$headSha"}]}""")
        respond("""{"ref":"refs/heads/main","object":{"sha":"$newCommit","type":"commit"}}""")

        GitHub.deleteDirectory("me", "repo", "src/old", "Remove old", "main")

        req(); req(); req(); req()
        val subTreeReq = Api.plain.parseToJsonElement(req().body!!.utf8()).jsonObject
        assertEquals(1, subTreeReq["tree"]!!.jsonArray.size)
        assertEquals("keep.kt", subTreeReq["tree"]!!.jsonArray[0].jsonObject["path"]!!.jsonPrimitive.content)

        val rootTreeReq = Api.plain.parseToJsonElement(req().body!!.utf8()).jsonObject
        val rootEntry = rootTreeReq["tree"]!!.jsonArray.single().jsonObject
        assertEquals("src", rootEntry["path"]!!.jsonPrimitive.content)
        assertEquals(newSubTree, rootEntry["sha"]!!.jsonPrimitive.content)
    }

    @Test fun deletesOnlyDirectoryInRepoViaBaseTreeNullSha() = withServer {
        respond("""{"ref":"refs/heads/main","object":{"sha":"$headSha","type":"commit"}}""")
        respond("""{"sha":"$headSha","commit":{"tree":{"sha":"$rootTree"}}}""")
        respond(
            """{"sha":"$rootTree","truncated":false,"tree":[
                {"path":"only","mode":"040000","type":"tree","sha":"$dirTree"}
            ]}"""
        )
        // Recursive index of target directory
        respond(
            """{"sha":"$dirTree","truncated":false,"tree":[
                {"path":"a.txt","mode":"100644","type":"blob","sha":"$keptBlob"}
            ]}"""
        )
        respond("""{"sha":"$newRootTree"}""")
        respond("""{"sha":"$newCommit","tree":{"sha":"$newRootTree"},"parents":[{"sha":"$headSha"}]}""")
        respond("""{"ref":"refs/heads/main","object":{"sha":"$newCommit","type":"commit"}}""")

        val sha = GitHub.deleteDirectory("me", "repo", "only", "Delete only", "main")
        assertEquals(newCommit, sha)

        req(); req(); req()
        assertEquals("/repos/me/repo/git/trees/$dirTree?recursive=1", req().target)
        val treeBody = Api.plain.parseToJsonElement(req().body!!.utf8()).jsonObject
        assertEquals(rootTree, treeBody["base_tree"]!!.jsonPrimitive.content)
        val entry = treeBody["tree"]!!.jsonArray.single().jsonObject
        assertEquals("only/a.txt", entry["path"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, entry["sha"])
    }

    @Test fun rejectsRootPathMissingDirectoryAndTruncatedTree() = withServer {
        val rootErr = assertThrows(ApiException::class.java) {
            runBlocking { GitHub.deleteDirectory("me", "repo", "/", "Delete root", "main") }
        }
        assertEquals(400, rootErr.code)

        respond("""{"ref":"refs/heads/main","object":{"sha":"$headSha","type":"commit"}}""")
        respond("""{"sha":"$headSha","commit":{"tree":{"sha":"$rootTree"}}}""")
        respond("""{"sha":"$rootTree","truncated":true,"tree":[]}""")
        val truncErr = assertThrows(ApiException::class.java) {
            runBlocking { GitHub.deleteDirectory("me", "repo", "docs", "Delete docs", "main") }
        }
        assertEquals(409, truncErr.code)

        respond("""{"ref":"refs/heads/main","object":{"sha":"$headSha","type":"commit"}}""")
        respond("""{"sha":"$headSha","commit":{"tree":{"sha":"$rootTree"}}}""")
        respond("""{"sha":"$rootTree","truncated":false,"tree":[{"path":"README.md","mode":"100644","type":"blob","sha":"$readmeBlob"}]}""")
        val missingErr = assertThrows(ApiException::class.java) {
            runBlocking { GitHub.deleteDirectory("me", "repo", "docs", "Delete docs", "main") }
        }
        assertEquals(404, missingErr.code)
        assertTrue(missingErr.message.contains("文件夹"))
    }
}
