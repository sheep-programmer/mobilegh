# MobileGH

MobileGH is an Android client for GitHub built with Kotlin and Jetpack Compose. Explore a project, trace a change through the commit graph, review a pull request and follow its build from your phone or tablet.

[简体中文](README.zh-CN.md) · [Download v0.51.0](https://github.com/sheep-programmer/mobilegh/releases/tag/v0.51.0) · [All releases](https://github.com/sheep-programmer/mobilegh/releases) · [Report an issue](https://github.com/sheep-programmer/mobilegh/issues)

## What's new in v0.51.0

- **Faster READMEs, images and inline attachments** ([#55](https://github.com/sheep-programmer/mobilegh/issues/55), [#57](https://github.com/sheep-programmer/mobilegh/issues/57)): Remember the fastest README and image routes across launches, parallelize HTML prewarm with scroll-ahead decoding, and fix `private-user-images` and bare `user-attachments/assets` image/video playback. Comment uploads now insert GitHub-style `<!-- Uploading ... -->` placeholders in place and drop deleted links from the preview strip right away.
- **Notifications, drafts and reply quotes** ([#50](https://github.com/sheep-programmer/mobilegh/issues/50), [#54](https://github.com/sheep-programmer/mobilegh/issues/54)): Completed notifications can be undone cleanly without lingering duplicates, system alerts cover comments, replies, issues, PRs, discussions, CI, releases and bot updates, and unread items wait until the target page loads before marking read. Clearing text in an editor no longer leaves behind empty drafts. Reply quotes now stay compact above the composer without reloading embedded images, and tapping a quote jumps to the original message.
- **Emoji tabs, Releases, Contributors, pushes and translation** ([#58](https://github.com/sheep-programmer/mobilegh/issues/58)): Added category tabs, a recent section, and full Chinese search to the emoji picker. Releases gained top search, platform/version filter pills, a live version outline on the scrollbar, and top-anchored collapse. Contributors show full commit and `+`/`-` line totals with a loading skeleton, Recent Pushes now orders branches by GitHub repository activity and default branch instead of alphabetical order, lists silently refresh on return, and upper translated paragraphs no longer stall.
- **Searchable user lists and clearer scrollbars**: Added right-side scrollbars to PR reviewers and other lists, added search to Stargazers, Watchers, Followers, Following, Members, Collaborators, Teams and Blocked users, and made scrollbars slightly thicker, higher contrast and subtly visible at rest.

## Screenshots

The gallery below shows v0.45.0 on an Android 14 emulator with sample data. See the [v0.46.0 translation controls](README.zh-CN.md#界面预览) in the Chinese gallery.

<table>
  <tr>
    <td align="center" valign="top"><a href="screenshots/en/01-home.png"><img src="screenshots/en/01-home.png" alt="Favorite repositories, profile pins and shortcuts" width="240"></a><br>Home</td>
    <td align="center" valign="top"><a href="screenshots/en/28-explore.png"><img src="screenshots/en/28-explore.png" alt="A two-column feed of projects with topics, languages and bookmarks" width="240"></a><br>Explore</td>
    <td align="center" valign="top"><a href="screenshots/en/commit-graph.png"><img src="screenshots/en/commit-graph.png" alt="Branches, tags and merges in the commit history" width="240"></a><br>Commit graph</td>
  </tr>
  <tr>
    <td align="center" valign="top"><a href="screenshots/en/29-contributors.png"><img src="screenshots/en/29-contributors.png" alt="Author counts, weekly activity and date filters" width="240"></a><br>Contributors</td>
    <td align="center" valign="top"><a href="screenshots/en/30-actions.png"><img src="screenshots/en/30-actions.png" alt="Recent runs, durations and success rate" width="240"></a><br>Actions</td>
    <td align="center" valign="top"><a href="screenshots/en/31-downloads.png"><img src="screenshots/en/31-downloads.png" alt="Transfer speed, time remaining and paused or failed tasks" width="240"></a><br>Downloads</td>
  </tr>
</table>

<details>
<summary>More screenshots of repositories, reviews, dark mode and tablet layouts</summary>

<table>
  <tr>
    <td align="center" valign="top"><a href="screenshots/en/03-repo.png"><img src="screenshots/en/03-repo.png" alt="Project details, branch picker and repository actions" width="240"></a><br>Repository</td>
    <td align="center" valign="top"><a href="screenshots/en/02-repos.png"><img src="screenshots/en/02-repos.png" alt="Search and filter repositories by owner" width="240"></a><br>Repository list</td>
    <td align="center" valign="top"><a href="screenshots/en/03-star-tab.png"><img src="screenshots/en/03-star-tab.png" alt="Starred projects and lists" width="240"></a><br>Stars</td>
  </tr>
  <tr>
    <td align="center" valign="top"><a href="screenshots/en/19-file-readme.png"><img src="screenshots/en/19-file-readme.png" alt="Formatted Markdown, links and code blocks" width="240"></a><br>README</td>
    <td align="center" valign="top"><a href="screenshots/en/04-issue.png"><img src="screenshots/en/04-issue.png" alt="Issue details, labels and replies" width="240"></a><br>Issues</td>
    <td align="center" valign="top"><a href="screenshots/en/05-diff-split.png"><img src="screenshots/en/05-diff-split.png" alt="Compare a file before and after a commit" width="240"></a><br>Split diff</td>
  </tr>
  <tr>
    <td align="center" valign="top"><a href="screenshots/en/feed.png"><img src="screenshots/en/feed.png" alt="Events from repositories you follow" width="240"></a><br>Activity</td>
    <td align="center" valign="top"><a href="screenshots/en/commit-list.png"><img src="screenshots/en/commit-list.png" alt="Commit history with branch and tag labels" width="240"></a><br>Commit list</td>
    <td align="center" valign="top"><a href="screenshots/en/21-job-log-dark.png"><img src="screenshots/en/21-job-log-dark.png" alt="A failed build step and its log in dark mode" width="240"></a><br>Job log</td>
  </tr>
  <tr>
    <td align="center" valign="top"><a href="screenshots/en/dark/home.png"><img src="screenshots/en/dark/home.png" alt="Shortcuts and pinned projects in dark mode" width="240"></a><br>Home in dark mode</td>
    <td align="center" valign="top"><a href="screenshots/en/dark/feed.png"><img src="screenshots/en/dark/feed.png" alt="Activity and release events in dark mode" width="240"></a><br>Activity in dark mode</td>
  </tr>
</table>

<a href="screenshots/en/26-tablet-settings.png"><img src="screenshots/en/26-tablet-settings.png" alt="Settings with a navigation rail on a landscape tablet" width="800"></a>

</details>

## Download and sign in

Requires **Android 8.0 (API 26) or later**. Most phones use **ARM64**. Choose the universal APK if you are unsure. [All releases](https://github.com/sheep-programmer/mobilegh/releases)

| Device | Download |
| --- | --- |
| 64-bit ARM phones and tablets | [`app-arm64-v8a-release.apk`](https://github.com/sheep-programmer/mobilegh/releases/download/v0.51.0/app-arm64-v8a-release.apk) |
| 32-bit ARM devices | [`app-armeabi-v7a-release.apk`](https://github.com/sheep-programmer/mobilegh/releases/download/v0.51.0/app-armeabi-v7a-release.apk) |
| x86-64 devices and emulators | [`app-x86_64-release.apk`](https://github.com/sheep-programmer/mobilegh/releases/download/v0.51.0/app-x86_64-release.apk) |
| Universal | [`app-universal-release.apk`](https://github.com/sheep-programmer/mobilegh/releases/download/v0.51.0/app-universal-release.apk) |

Compare the SHA-256 digest of the downloaded file with [`SHA256SUMS.txt`](https://github.com/sheep-programmer/mobilegh/releases/download/v0.51.0/SHA256SUMS.txt). Sign in with GitHub authorization or a personal access token (PAT). Available actions depend on account permissions, token scopes and organization policies.

## Features

| Area | What you can do |
| --- | --- |
| Explore | Filter projects by topic, inspect the language breakdown of loaded projects and bookmark a repository for later. |
| Browse repositories | Read native READMEs with a table of contents, relative links, zoomable images and tables, video, math, and SVG diagrams. Zoom in on other Markdown files, too. Search code within a repository, navigate symbols, view blame, compare branches, and sort forks. Check which file types take up space in the current directory. The commit graph and list both show branches and tags. |
| Search and filter | Tap a filter to edit the language, minimum star count, issue status, or file path. Reopen a recent search to restore its keywords and filters. |
| Collaborate and review | Work with issues, pull requests, and discussions. Use templates and YAML forms, issue types, sub-issues, dependencies, saved replies, drafts, and attachment previews. Review code with inline comments, suggestions, per-commit and split diffs, and viewed-file sync. |
| GitHub Actions | Compare recent runs by duration and outcome, then tap a bar to open the run. Read job logs as GitHub makes them available. Jump to failed steps, search and export logs, start or rerun workflows, and approve deployments. Manage permissions, secrets, variables, runners, and caches, and view Actions and storage quotas. |
| Upload and maintain | Import repositories, edit files, create branches, manage releases, and update organization profiles and avatars. Upload multiple files or folders in one commit. Git LFS handles files over GitHub’s regular limit (up to 2 GiB). |
| Organize your work | Customize Home shortcuts and favorites, manage GitHub and local star lists, group notifications by repository for bulk actions, and view contribution heatmaps and achievements. Cached repository data appears during background refresh, and discussions and comments reopen with previously loaded pages. |
| Accounts and security | Switch between accounts with separate OAuth and web sessions. Use app lock, on-device TOTP, notification schedules, and diagnostic log and crash report exports. |
| Reading, mirrors and updates | Choose English or Chinese, use dark mode and an optional floating bottom bar, or read on a tablet or foldable. Configure mirrors independently for files and downloads, filter release assets, extract APKs from Actions artifacts, and resume interrupted downloads. |

### Contributors in large repositories

**Recent activity** counts the commits loaded so far, including merges. **Top contributors** uses GitHub's statistics, which exclude merge and empty commits. The two totals can differ. If GitHub only returns part of the author list, a count such as `500+` is a lower bound.

The app tries GitHub’s web chart first for public repositories, with the statistics API as a fallback. When a large chart exceeds the local storage budget, the app keeps recent weeks for each author and retains the cumulative totals. On a metered network, you can choose when to load the ranking.

### Translation

Tap the translation icon or floating shortcut to turn on translation across pages. Choose bilingual or translated-only text. The icon stays highlighted while the switch is on. Long-press the icon to toggle it directly. Code and text already in the target language stay as they are.

Select a phrase and tap **Translate** to see the original and the translation together without changing the global setting. Long-press a link to translate its label.

Global translation is off by default. Under **Settings → Translation**, choose a target language and provider or turn off selection translation. Online translation sends the text to the chosen service. No separate plugin is required.

### Downloads and updates

Open **Download history** from Home. Filter active or failed tasks, pause a transfer or resume it in the background. When GitHub provides a SHA-256 digest, MobileGH checks the file before saving it.

**Settings → About and updates** shows release notes and selects the APK for your device. Android asks you to confirm installation. You can also share a release asset link or open its linked discussion when available.

## Build and contribute

Use JDK 17 or later and Android SDK 36. The repository contains the Android `app` module (Kotlin, Compose UI, and GitHub APIs).

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
./gradlew :app:assembleRelease
```

Release signing reads local `keystore.properties` or the `MOBILEGH_*` signing environment variables. With no release key configured, the build uses debug signing.

Use `tools/readme_screenshots.sh` on a dedicated emulator to run the Chinese and English screenshot suite. Include the app version, Android version, reproduction steps, and screenshots when reporting a problem.

[Open an issue](https://github.com/sheep-programmer/mobilegh/issues/new/choose)

## License

MobileGH’s original code is licensed under the **GNU Lesser General Public License v3.0 or later (`LGPL-3.0-or-later`)**. Redistribution of a modified version carries the license’s source and notice obligations. The LGPL’s additional permissions and conditions apply when linking with other code. [LGPL text](LICENSE) | [Underlying GPL v3 terms](COPYING)

Third-party code, dependencies, and assets retain their own licenses or terms. [Bundled web assets and third-party notices](app/src/main/assets/web/THIRD_PARTY_LICENSES.txt)
