package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.UploadProgress
import com.mobilegh.data.UploadItem
import com.mobilegh.data.UploadResult
import com.mobilegh.data.UploadStage
import com.mobilegh.data.UploadSource
import com.mobilegh.ui.screens.UploadFolderDialog
import com.mobilegh.ui.screens.matchingUploadRows
import com.mobilegh.ui.screens.UploadProgressCard
import com.mobilegh.ui.screens.UploadResultDialog
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UploadProgressUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun render(progress: UploadProgress) {
        compose.setContent { MobileGhTheme { UploadProgressCard(progress) } }
    }

    private fun range(): ProgressBarRangeInfo = compose.onNodeWithTag("upload-progress")
        .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]

    @Test fun readingShowsActualByteProgress() {
        render(UploadProgress(1, 4, 250, 1000, "a.txt"))
        assertEquals(0.25f, range().current)
        compose.onNodeWithText("1/4 个文件  250 B / 1000 B", substring = true).assertExists()
    }

    @Test fun sendingDoesNotReuseReadingPercentage() {
        render(UploadProgress(4, 4, 1000, 1000, "打包上传", UploadStage.Sending))
        assertSame(ProgressBarRangeInfo.Indeterminate, range())
        compose.onNodeWithText("1000 B / 1000 B", substring = true).assertDoesNotExist()
    }

    @Test fun uploadReportShowsSkippedPathsAndLinksTheActualCommit() {
        val workflow = ".github/workflows/ci.yml"
        val result = UploadResult("12345678", "main", "Add ci.yml", listOf(workflow), List(2400) { "src/$it.kt" })
        val skipped = UploadItem("local", "other.kt", "other.kt", skip = "重复的文件")
        var opened = ""
        compose.setContent {
            MobileGhTheme { UploadResultDialog(result, listOf(skipped), {}, { opened = it }) }
        }
        compose.onNodeWithText("1 个文件已提交到 main（1234567）").assertIsDisplayed()
        compose.onNodeWithText("other.kt").assertIsDisplayed()
        compose.onNodeWithText("重复的文件").assertIsDisplayed()
        compose.onNodeWithText("内容和权限未变（2400）").assertIsDisplayed()
        compose.onNodeWithTag("upload-report").performScrollToIndex(result.unchangedPaths.size + 5)
        compose.onNodeWithText("src/2399.kt").assertIsDisplayed()
        compose.onNodeWithText(workflow).assertIsDisplayed()
        compose.onNodeWithText("查看提交").performClick()
        compose.runOnIdle { assertEquals(result.sha, opened) }
    }

    @Test fun unchangedReportNeverOffersAnEmptyCommit() {
        val result = UploadResult(null, "main", "", emptyList(), listOf("src/A.kt", "src/B.kt"))
        compose.setContent {
            MobileGhTheme { UploadResultDialog(result, emptyList(), {}, { error("No commit") }) }
        }
        compose.onNodeWithText("没有改动可提交").assertIsDisplayed()
        compose.onNodeWithText("查看提交").assertDoesNotExist()
        compose.onNodeWithText("src/A.kt").assertIsDisplayed()
        compose.onNodeWithText("src/B.kt").assertIsDisplayed()
    }

    @Test fun folderChoiceShowsBothRealWorkflowPathsAndKeepsTheOuterFolderByDefault() {
        val group = UploadSource.Group().apply {
            add(UploadSource.Entry("1", "project/build.gradle", 4))
            add(UploadSource.Entry("2", "project/.github/workflows/ci.yml", 5))
        }
        val choices = mutableListOf<Boolean>()
        compose.setContent {
            MobileGhTheme { UploadFolderDialog(group, "", {}, { choices.add(it) }) }
        }
        compose.onNodeWithText("扫描到 2 个文件，其中 .github/ 下有 1 个").assertIsDisplayed()
        compose.onNodeWithText("project/.github/workflows/ci.yml").assertIsDisplayed()
        compose.onNodeWithText(".github/workflows/ci.yml").assertIsDisplayed()
        compose.onNodeWithText("添加到清单").performClick()
        compose.onNodeWithText("只上传文件夹内的内容").performClick()
        compose.onNodeWithText("添加到清单").performClick()
        compose.runOnIdle { assertEquals(listOf(false, true), choices) }
    }

    @Test fun searchingLongReportsFindsUnchangedCommittedAndSkippedPathsAfterScrolling() {
        val workflow = ".github/workflows/ci.yml"
        val result = UploadResult("abc12345", "main", "Add ci.yml", listOf(workflow), List(2400) { "src/$it.kt" })
        val skipped = UploadItem("local", "lost.kt", "lost.kt", skip = "重复的文件")
        val rows = listOf(UploadItem("1", "a.kt", "src/a.kt"), skipped, UploadItem("3", "ci.yml", workflow))
        assertEquals(listOf(1), matchingUploadRows(rows, "重复"))
        assertEquals(listOf(2), matchingUploadRows(rows, ".GITHUB"))
        compose.setContent { MobileGhTheme { UploadResultDialog(result, listOf(skipped), {}, {}) } }
        compose.onNodeWithTag("upload-report").performScrollToIndex(1200)
        val search = compose.onNodeWithContentDescription("搜索路径或跳过原因")
        search.performTextReplacement("2399.kt")
        compose.onNodeWithText("src/2399.kt").assertIsDisplayed()
        compose.onNodeWithText("内容和权限未变（1）").assertIsDisplayed()
        search.performTextReplacement(".GITHUB")
        compose.onNodeWithText(workflow).assertIsDisplayed()
        compose.onNodeWithText("已提交（1）").assertIsDisplayed()
        search.performTextReplacement("重复")
        compose.onNodeWithText("lost.kt").assertIsDisplayed()
        compose.onNodeWithText("未上传（1）").assertIsDisplayed()
        search.performTextReplacement("nothing here")
        compose.onNodeWithText("没有匹配的项目").assertIsDisplayed()
        compose.onNodeWithText("1 个文件已提交到 main（abc1234）").assertIsDisplayed()
    }
}
