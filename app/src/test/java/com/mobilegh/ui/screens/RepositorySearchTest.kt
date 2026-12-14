package com.mobilegh.ui.screens

import com.mobilegh.data.CodeSearchHit
import com.mobilegh.data.Repo
import com.mobilegh.data.SearchFilterCodec
import com.mobilegh.data.SearchFilters
import com.mobilegh.data.SearchQuery
import com.mobilegh.data.SearchType
import com.mobilegh.data.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositorySearchTest {
    private val filters = SearchFilters(
        codeRepo = "other/app", codeOwner = "other", codeLanguage = "Kotlin", path = "app/src", filename = "Main.kt",
    )

    @Test fun structuredFiltersAndHistoryAlwaysUseTheCurrentRepository() {
        val search = requireNotNull(repositoryCodeSearch("mona", "repo", "  fun main  ", filters))
        assertEquals("fun main repo:mona/repo language:\"Kotlin\" path:\"app/src\" filename:\"Main.kt\"", search.query)
        assertEquals("fun main", search.keyword)
        assertEquals("fun main", search.highlight)
        val restored = requireNotNull(SearchFilterCodec.decode(SearchFilterCodec.encode(search.filters)))
        assertEquals(filters.copy(codeRepo = "mona/repo", codeOwner = ""), restored)
        assertEquals(search.query, SearchQuery.build(SearchType.CODE, search.keyword, restored))
        assertEquals("find user:other", SearchQuery.build(SearchType.CODE, "find", SearchFilters(codeOwner = "other")))
    }

    @Test fun blankAndQualifierOnlyQueriesCannotStartCodeSearch() {
        listOf(
            "", "  ", "\"\"", "\" \"", "path:src", "filename:App.kt extension:kt", "language:\"Jupyter Notebook\"",
            "size:>20 in:file -path:test", "repo:mona/repo", "\"unfinished", "main path:\"open",
        ).forEach { input -> assertNull(input, repositoryCodeSearch("mona", "repo", input, filters)) }
    }

    @Test fun inlineFiltersAndQuotedPhrasesSurviveWithoutHighlightingQualifiers() {
        val input = "\"fun main\" helper language:\"Jupyter Notebook\" path:src"
        val search = requireNotNull(repositoryCodeSearch("mona", "repo", input, SearchFilters()))
        assertEquals("$input repo:mona/repo", search.query)
        assertEquals("\"fun main\" helper", search.highlight)
        assertEquals("std::vector", repositoryCodeSearch("mona", "repo", "std::vector", filters)?.highlight)
    }

    @Test fun cannotAddAnotherOwnerOrSplitTheQueryIntoAlternativeScopes() {
        listOf(
            "hello repo:other/else", "hello -REPO:mona/repo", "owner:other hello", "hello\tUsEr:\"other\"",
            "hello org:other", "hello OR world", "(hello OR world)", "hello OR (repo:x/y)",
            "hello repo :other/else", "\"hello\"repo:other/else", "hello \"repo:other/else",
        ).forEach { input -> assertNull(input, repositoryCodeSearch("mona", "repo", input, filters)) }
        assertNull(repositoryCodeSearch("mona", "repo user:other", "hello", filters))
    }

    @Test fun fileFallbackRejectsMalformedAndScopeChangingInput() {
        listOf(" ", "/", ".", "..", "src/..", "src OR code", "src/OR", "repo:x/y", "README user:other", "\"file").forEach { input ->
            assertNull(input, fileSearchQuery("mona", "repo", input))
        }
        assertNull(fileSearchQuery("mona", "repo org:other", "README"))
    }

    @Test fun fileFallbackCombinesPathTermsWithoutRequiringTwoFileNames() {
        assertEquals("src Main.kt in:path filename:Main.kt repo:mona/repo", fileSearchQuery("mona", "repo", "src Main.kt"))
        assertEquals("test kt in:path extension:kt repo:mona/repo", fileSearchQuery("mona", "repo", "test .kt"))
    }

    @Test fun repositoryResultsNeedASafePathAndConsistentIdentity() {
        val repository = Repo(name = "Repo", owner = User(login = "Mona"), fullName = "Mona/Repo")
        val hit = CodeSearchHit(path = "src/App.kt", repository = repository)
        assertTrue(hit.belongsTo("mona", "repo"))
        assertTrue(hit.copy(repository = repository.copy(fullName = "")).belongsTo("mona", "repo"))
        assertTrue(hit.copy(repository = Repo(fullName = "Mona/Repo")).belongsTo("mona", "repo"))
        assertFalse(hit.copy(repository = Repo()).belongsTo("mona", "repo"))
        assertFalse(hit.copy(repository = repository.copy(fullName = "other/repo")).belongsTo("mona", "repo"))
        assertFalse(hit.copy(repository = repository.copy(name = "another")).belongsTo("mona", "repo"))
        assertFalse(hit.copy(repository = repository.copy(owner = User(login = "other"))).belongsTo("mona", "repo"))
        assertFalse(hit.copy(path = "../other").belongsTo("mona", "repo"))
    }
}
