package com.mobilegh.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RichFileFormatTest {
    @Test fun classifiesRichFileExtensions() {
        assertEquals(RichFileFormat.Pdf, classifyFileFormat("docs/readme.pdf"))
        assertEquals(RichFileFormat.Video, classifyFileFormat("clip.mp4"))
        assertEquals(RichFileFormat.Audio, classifyFileFormat("clip.mp3"))
        assertEquals(RichFileFormat.GeoJson, classifyFileFormat("map.geojson"))
        assertEquals(RichFileFormat.TopoJson, classifyFileFormat("map.topojson"))
        assertEquals(RichFileFormat.Stl, classifyFileFormat("model.stl"))
        assertEquals(RichFileFormat.Mermaid, classifyFileFormat("graph.mmd"))
        assertEquals(RichFileFormat.Html, classifyFileFormat("index.html"))
        assertEquals(RichFileFormat.Json, classifyFileFormat("data.json"))
        assertEquals(RichFileFormat.Diff, classifyFileFormat("change.patch"))
        assertEquals(RichFileFormat.Archive, classifyFileFormat("app.apk"))
        assertEquals(RichFileFormat.Markdown, classifyFileFormat("README.mdx"))
    }

    @Test fun prettyPrintsJsonAndBuildsTreeLines() {
        val source = "{\"name\":\"mobilegh\",\"items\":[1,true]}"
        val pretty = prettyPrintJson(source)
        assertTrue(pretty.contains("\n"))
        assertTrue(jsonTreeLines(source).any { it.contains("name") })
        assertTrue(jsonTreeLines(source).any { it.contains("[0]") })
    }

    @Test fun jsonTreeNodesRespectCollapseAndExposeTypedSummaries() {
        val source = "{\"name\":\"mobilegh\",\"items\":[1,true],\"meta\":{\"ok\":null}}"
        val expanded = flattenJsonTree(source, setOf("root", "root.items", "root.meta"))
        assertTrue(expanded.any { it.path == "root.items" && it.kind == JsonNodeKind.Array && it.childCount == 2 })
        assertTrue(expanded.any { it.path == "root.items[0]" && it.kind == JsonNodeKind.Number })
        assertTrue(expanded.any { it.path == "root.meta.ok" && it.kind == JsonNodeKind.Null })
        val collapsed = flattenJsonTree(source, setOf("root"))
        assertTrue(collapsed.none { it.path == "root.items[0]" })
    }

    @Test fun diagramWrappersIncludeTypedSectionsAndLocalAssets() {
        val mermaid = buildDiagramHtmlPreview("mermaid", "graph TD; A-->B")
        val geo = diagramHtmlWrapper("geojson", "{\"type\":\"FeatureCollection\",\"features\":[]}")
        val stl = diagramHtmlWrapper("stl", "solid model\nendsolid model")
        assertTrue(mermaid.contains("data-type=\"mermaid\""))
        assertTrue(mermaid.contains("mermaid.min.js"))
        assertTrue(geo.contains("data-type=\"geojson\"") && geo.contains("geo.min.js"))
        assertTrue(stl.contains("data-type=\"stl\"") && stl.contains("stl.min.js"))
    }

    @Test fun pdfLifecycleCleanupUsesTheCapturedHolderSnapshot() {
        val closed = mutableListOf<String>()
        var current = "old"
        val captured = current
        current = "new"
        closeCapturedSnapshot(captured) { closed += it }
        assertEquals(listOf("old"), closed)
        assertEquals("new", current)
    }

    @Test fun classifiesUnifiedDiffLines() {
        assertEquals(DiffLineKind.Add, classifyDiffLine("+added"))
        assertEquals(DiffLineKind.Remove, classifyDiffLine("-removed"))
        assertEquals(DiffLineKind.Hunk, classifyDiffLine("@@ -1 +1 @@"))
        assertEquals(DiffLineKind.Header, classifyDiffLine("diff --git a/a b/a"))
        assertEquals(DiffLineKind.Context, classifyDiffLine(" unchanged"))
    }

    @Test fun readsZipEntriesWithoutExtracting() {
        val bytes = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("readme.txt")); zip.write("hello".toByteArray()); zip.closeEntry()
                zip.putNextEntry(ZipEntry("bin/app")); zip.write(byteArrayOf(1, 2, 3)); zip.closeEntry()
            }
        }.toByteArray()
        val entries = readZipEntries(bytes)
        assertEquals(listOf("readme.txt", "bin/app"), entries.map { it.path })
        assertEquals(5, entries.first().uncompressedSize)
    }

    @Test fun mdxRemainsMarkupForFileViewRouting() {
        assertTrue(setOf("mdx", "mediawiki", "rdoc", "pod", "creole").all { ext("file.$it") == it })
    }
}
