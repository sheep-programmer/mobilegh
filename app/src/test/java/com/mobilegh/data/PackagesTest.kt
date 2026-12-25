package com.mobilegh.data

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PackagesTest {
    @Test fun pullCommandsCoverRegistries() {
        assertEquals("docker pull ghcr.io/acme/tool:v1", packagePullCommand("container", "Acme", "Tool", "v1"))
        assertEquals("npm install widget@2", packagePullCommand("npm", "acme", "widget", "2"))
        assertEquals("dotnet add package widget --version 3", packagePullCommand("nuget", "acme", "widget", "3"))
    }

    @Test fun repositoryFilterMatchesNameAndFullName() {
        val a = GitHubPackage(name = "a", repository = GitHubPackageRepository(name = "mobilegh"))
        val b = GitHubPackage(name = "b", repository = GitHubPackageRepository(name = "other", fullName = "acme/mobilegh"))
        assertTrue(a.belongsToRepository("MOBILEGH"))
        assertTrue(b.belongsToRepository("mobilegh"))
    }

    @Test fun containerTagsParseSafely() {
        val version = GitHubPackageVersion(metadata = Api.json.parseToJsonElement("{\"container\":{\"tags\":[\"latest\",\"v1\"]}}") as JsonObject)
        assertEquals(listOf("latest", "v1"), version.containerTags())
    }

    @Test fun repoPackageOwnerSegmentDistinguishesOrgsAndUsers() {
        assertEquals("orgs/acme", packageOwnerSegment(ProjectOwnerKind.Repo, "acme", isOrgOwner = true))
        assertEquals("orgs/acme", packageOwnerSegment(ProjectOwnerKind.Org, "acme"))
        assertEquals("users/octo", packageOwnerSegment(ProjectOwnerKind.Repo, "octo", isOrgOwner = false))
    }
}
