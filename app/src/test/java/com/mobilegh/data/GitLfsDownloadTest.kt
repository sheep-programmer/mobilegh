package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class GitLfsDownloadTest {
    @Test fun parsesStrictPointer() {
        val p = GitLfs.parsePointer("version https://git-lfs.github.com/spec/v1\noid sha256:${"a".repeat(64)}\nsize 42\n")!!
        assertEquals("a".repeat(64), p.oid)
        assertEquals(42, p.size)
        assertNull(GitLfs.parsePointer("version https://git-lfs.github.com/spec/v1\noid sha256:nope\nsize 42\n"))
    }

    @Test fun downloadBodyUsesDownloadOperation() {
        val body = GitLfs.downloadBatchBody(LfsPointer("b".repeat(64), 9))
        val json = Api.json.parseToJsonElement(body).jsonObject
        assertEquals("download", json["operation"]?.jsonPrimitive?.content)
        assertEquals("9", json["objects"]?.jsonArray?.first()?.jsonObject?.get("size")?.jsonPrimitive?.content)
    }
}
