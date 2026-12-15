# MobileGH

MobileGH is a native GitHub client for Android built with Kotlin and Jetpack Compose. Browse repositories, read code and commit history, review pull requests, follow Actions runs, and download releases from your phone or tablet.

[简体中文](README.zh-CN.md) | [Download the latest release](https://github.com/sheep-programmer/mobilegh/releases/latest) | [Report an issue](https://github.com/sheep-programmer/mobilegh/issues)

## Screenshots

Captured with MobileGH v0.41.7 on an Android emulator using sample accounts and local test data.

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/en/01-home.png" alt="Home workspace and shortcuts" width="240"><br>Home</td>
    <td align="center"><img src="docs/screenshots/en/feed.png" alt="Activity feed with event filters" width="240"><br>Activity</td>
    <td align="center"><img src="docs/screenshots/en/commit-graph.png" alt="Commit graph showing branches, tags, and merge paths" width="240"><br>Commit graph</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/en/03-repo.png" alt="Repository details and quick actions" width="240"><br>Repository</td>
    <td align="center"><img src="docs/screenshots/en/03-star-tab.png" alt="Starred repositories and lists" width="240"><br>Stars</td>
    <td align="center"><img src="docs/screenshots/en/28-explore.png" alt="Explore recommendations and repository previews" width="240"><br>Explore</td>
  </tr>
</table>

<details>
<summary>More screenshots (commit history, reading and review, dark mode, tablet)</summary>

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/en/02-repos.png" alt="Repository list and search" width="240"><br>Repositories</td>
    <td align="center"><img src="docs/screenshots/en/commit-list.png" alt="Commit history in list view" width="240"><br>Commit list</td>
    <td align="center"><img src="docs/screenshots/en/19-file-readme.png" alt="Native README rendering" width="240"><br>Native README</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/en/04-issue.png" alt="Issue description and collaboration actions" width="240"><br>Issue discussion</td>
    <td align="center"><img src="docs/screenshots/en/05-diff-split.png" alt="Side-by-side code diff" width="240"><br>Split diff</td>
    <td align="center"><img src="docs/screenshots/en/21-job-log-dark.png" alt="Actions logs in dark mode" width="240"><br>Actions logs</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/en/dark/home.png" alt="Home shortcuts in dark mode" width="240"><br>Dark Home</td>
    <td align="center"><img src="docs/screenshots/en/dark/feed.png" alt="Activity feed in dark mode" width="240"><br>Dark activity</td>
  </tr>
</table>

<img src="docs/screenshots/en/26-tablet-settings.png" alt="Landscape tablet with left navigation and a full-width settings page" width="800">

</details>

## Download and sign in

Requires **Android 8.0 (API 26) or later**. The current version is **v0.41.9**. See the latest release for APKs and checksums. [Release notes](docs/RELEASE_v0.41.9.md)

| Device | APK |
| --- | --- |
| Most Android phones and tablets | `app-arm64-v8a-release.apk` |
| Older 32-bit ARM devices | `app-armeabi-v7a-release.apk` |
| x86-64 devices or emulators | `app-x86_64-release.apk` |
| Unsure about your architecture | `app-universal-release.apk` |

Each release includes `SHA256SUMS.txt`. Sign in with GitHub authorization or a personal access token (PAT). Repository actions depend on your account permissions, granted scopes, and organization policies. [Authentication and permissions](docs/AUTH_CAPABILITIES.md)

## Features

| Area | What you can do |
| --- | --- |
| Browse repositories | Read native READMEs with a table of contents, relative links, zoomable images and tables, video, math, and SVG diagrams. Zoom in on other Markdown files, too. Search code within a repository, navigate symbols, view blame, compare branches, and sort forks. Both the commit graph and list show branches and tags. |
| Search and filter | Tap a filter to edit the language, minimum star count, issue status, or file path. Reopen a recent search to restore its keywords and filters. |
| Collaborate and review | Work with issues, pull requests, and discussions. Use templates and YAML forms, issue types, sub-issues, dependencies, saved replies, drafts, and attachment previews. Review code with inline comments, suggestions, per-commit and split diffs, and viewed-file sync. |
| GitHub Actions | Follow job and step progress in the app and read log output as GitHub makes it available. Jump to failed steps, search and export logs, start or rerun workflows, and approve deployments. Manage permissions, secrets, variables, runners, and caches, and view Actions and storage quotas. |
| Upload and maintain | Import repositories, edit files, create branches, manage releases, and update organization profiles and avatars. Upload multiple files or folders in one commit. Git LFS handles files over GitHub’s regular limit (up to 2 GiB). |
| Organize your work | Customize Home shortcuts and favorites, manage GitHub and local star lists, group notifications by repository for bulk actions, and view contribution heatmaps and achievements. Cached repository data appears during background refresh, and discussions and comments reopen with previously loaded pages. |
| Accounts and security | Switch between accounts with separate OAuth and web sessions. Use app lock, on-device TOTP, notification schedules, and diagnostic log and crash report exports. |
| Reading, mirrors and updates | Choose English or Chinese, use dark mode and an optional floating bottom bar, or read on a tablet or foldable. Configure mirrors independently for files and downloads, filter release assets, extract APKs from Actions artifacts, and resume interrupted downloads. |

### Offline translation

Translation is off by default. Enable it under **Settings → Appearance & language → Reading**. The app prompts you to download and install the optional component, then downloads the Chinese–English model. The switch turns on after the model passes integrity checks and a translation test in both directions. Other languages can be downloaded on demand.

Use the page’s **⋯** menu to switch between the translation and the original. Translation runs on the device, with results cached in memory for the current session. The component and downloaded language models are stored separately from the main APK.

### Downloads and updates

Open download history from the top-right corner of Home. The dash in the top-right corner of a download panel minimizes it. Closing the panel leaves tasks and files accessible from download history. When GitHub supplies a SHA-256 digest, the app verifies the file before saving it.

In-app updates use a dedicated update UI distinct from regular file downloads and automatically launch the system package installer once the update APK finishes downloading. Network settings allow configuring acceleration mirrors independently for files/images and downloads/clones.

## Build and contribute

Use JDK 17 or later and Android SDK 36. The repository contains `app` (Kotlin, Compose UI, and GitHub APIs) and `translation-plugin` (the separately installable offline translation component).

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
./gradlew :app:assembleRelease :translation-plugin:assembleRelease
```

When preparing a release, attach `translation-plugin/build/outputs/apk/release/translation-plugin-release.apk` to the same GitHub Release as `mobilegh-offline-translation.apk`. Sign both APKs with the same certificate. The component asset must have a SHA-256 digest in GitHub Release metadata. Release signing reads local `keystore.properties` or the `MOBILEGH_*` signing environment variables. With no release key configured, the build uses debug signing.

Use `tools/readme_screenshots.sh` on a dedicated emulator to run the Chinese and English screenshot suite. Include the app version, Android version, reproduction steps, and screenshots when reporting a problem.

[Feature list](docs/FEATURES.md) | [Release regression checklist](docs/RELEASE_REGRESSION.md) | [Open an issue](https://github.com/sheep-programmer/mobilegh/issues/new/choose)

## License

MobileGH’s original code is licensed under the **GNU Lesser General Public License v3.0 or later (`LGPL-3.0-or-later`)**. Redistribution of a modified version carries the license’s source and notice obligations. The LGPL’s additional permissions and conditions apply when linking with other code. [LGPL text](LICENSE) | [Underlying GPL v3 terms](COPYING)

Third-party code, dependencies, and assets retain their own licenses or terms, including Google ML Kit in the optional translation component. [Bundled web assets and third-party notices](app/src/main/assets/web/THIRD_PARTY_LICENSES.txt)
