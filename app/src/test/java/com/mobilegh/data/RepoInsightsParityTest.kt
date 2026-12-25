package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RepoInsightsParityTest {
    @Test fun codeFrequencyParsesWeeks() {
        val rows = parseCodeFrequency(listOf(listOf(1L, 10L, -3L), listOf(2L, 4L)))
        assertEquals(1, rows.size)
        assertEquals(7, rows.first().net)
    }

    @Test fun punchCardAggregatesByDayAndHour() {
        val result = aggregatePunchCard(listOf(listOf(1, 2, 3), listOf(1, 2, 4), listOf(6, 23, 2)))
        assertEquals(9, result.commits)
        assertEquals(7, result.byDay[1])
        assertEquals(7, result.byHour[2])
    }

    @Test fun sbomDeduplicatesByPurl() {
        val a = SbomPackage("a", "1", purl = "pkg:a@1")
        assertEquals(1, sbomPackages(SbomDocument(packages = listOf(a, a))).size)
    }

    @Test fun sbomParsesGithubSpdxEnvelopeAndExternalRefPurl() {
        val body = """
            {
              "sbom": {
                "spdxVersion": "SPDX-2.3",
                "packages": [
                  {
                    "name": "github.com/cli/go-gh/v2",
                    "versionInfo": "v2.13.0",
                    "licenseConcluded": "MIT",
                    "externalRefs": [
                      {"referenceCategory": "PACKAGE-MANAGER", "referenceType": "purl", "referenceLocator": "pkg:golang/github.com/cli/go-gh/v2@v2.13.0"}
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val parsed = parseSbomResponse(body)
        assertEquals("SPDX-2.3", parsed.spdxVersion)
        assertEquals(1, parsed.packages.size)
        assertEquals("github.com/cli/go-gh/v2", parsed.packages.single().name)
        assertEquals("v2.13.0", parsed.packages.single().versionInfo)
        assertEquals("MIT", parsed.packages.single().licenseConcluded)
        assertEquals("pkg:golang/github.com/cli/go-gh/v2@v2.13.0", parsed.packages.single().purl)
    }

    @Test fun everyInsightCacheModelRoundTrips() {
        Api.plain.decodeFromString<CodeFrequencyWeek>(Api.plain.encodeToString(CodeFrequencyWeek(1, 2, -3)))
        Api.plain.decodeFromString<CodeFrequencySummary>(Api.plain.encodeToString(CodeFrequencySummary(listOf(CodeFrequencyWeek(1, 2, 3)))))
        Api.plain.decodeFromString<PunchCardSummary>(Api.plain.encodeToString(PunchCardSummary(4, listOf(1, 2), listOf(3, 4))))
        Api.plain.decodeFromString<ParticipationStats>(Api.plain.encodeToString(ParticipationStats(listOf(1, 2), listOf(3))))
        Api.plain.decodeFromString<ParticipationSummary>(Api.plain.encodeToString(ParticipationSummary(listOf(1), listOf(2))))
        Api.plain.decodeFromString<SbomPackage>(Api.plain.encodeToString(SbomPackage("a", "1", "MIT", "pkg:a@1")))
        Api.plain.decodeFromString<SbomDocument>(Api.plain.encodeToString(SbomDocument("SPDX-2.3", listOf(SbomPackage("a")))))
        Api.plain.decodeFromString<PulseSummary>(Api.plain.encodeToString(PulseSummary(1, 2, 3, 4, 30)))
    }
}
