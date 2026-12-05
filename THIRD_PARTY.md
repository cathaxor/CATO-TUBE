# Third-party components

Original CATO-TUBE code and assets are offered under [Apache 2.0](LICENSE). Third-party components retain their own licenses. The Gradle dependency versions are pinned in [app/build.gradle.kts](app/build.gradle.kts) and [the Gradle wrapper configuration](gradle/wrapper/gradle-wrapper.properties).

| Component | License and upstream source |
| --- | --- |
| NewPipe Extractor 0.27.1, Full | GNU GPL v3 or later according to the published metadata. [Versioned source](https://github.com/TeamNewPipe/NewPipeExtractor/tree/v0.27.1) |
| youtubedl-android 0.18.1, Full | GNU GPL v3 according to the published metadata. [Upstream repository](https://github.com/JunkFood02/youtubedl-android) · [Versioned Maven source artifact](https://repo.maven.apache.org/maven2/io/github/junkfood02/youtubedl-android/library/0.18.1/library-0.18.1-sources.jar) |
| yt-dlp 2026.11.23 zipimport asset, Full | Unlicense for yt-dlp with bundled components under other terms. [Versioned release and source](https://github.com/yt-dlp/yt-dlp/releases/tag/2026.11.23) · [Upstream license](third-party/yt-dlp-LICENSE.txt) · [Upstream component notices](third-party/yt-dlp-NOTICES.txt) |
| libtorrent4j 2.1.0-38 and its native artifacts, Full | MIT for libtorrent4j. Its upstream license file includes native component notices. [Upstream repository](https://github.com/aldenml/libtorrent4j) · [Upstream license](third-party/libtorrent4j-LICENSE.md) |
| AndroidX Media3 1.11.1, Full | Apache 2.0. [Upstream repository](https://github.com/androidx/media) |
| OkHttp 5.5.1, Full and Lite | Apache 2.0. [Upstream repository](https://github.com/square/okhttp) |
| Gradle wrapper 9.9.2 | Apache 2.0. [Upstream repository](https://github.com/gradle/gradle) |

The Full build packages and links GPL-licensed dependencies. Distribute the combined Full APK under the applicable GNU GPL v3 terms, retain the licenses and notices, and make the corresponding source available alongside the binary. The original CATO-TUBE files remain available separately under Apache 2.0. [GNU GPL v3 text](third-party/GPL-3.0.txt) · [GNU license compatibility guidance](https://www.gnu.org/licenses/license-compatibility.html)

The file `app/src/full/res/raw/cato_ytdlp.zip` is the upstream platform-independent `yt-dlp` release asset, stored with a resource-compatible name. Its SHA-256 is `e8665ed64d6b9172773e812f891fb707a0cb1ee8d9ef4fc1acb00cabee4c5256`. Refer to the upstream release for the corresponding source and checksums.
