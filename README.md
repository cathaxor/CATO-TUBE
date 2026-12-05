# CATO-TUBE

CATO-TUBE is a native Kotlin app for discovering, downloading, and playing video and audio on Android 10 or newer. Paste a link, choose a format, and play the saved file from the app's offline library.

**Version** · `v1.3.0` · **Android** · API 29+ · **Developer** · Abdur Rahaman Abdulla (CatHaxor)

[GitHub profile](https://github.com/cathaxor) · [Instagram](https://www.instagram.com/abdulla_trzz/)

## Install and use

Download `CATO-TUBE-1.3.0-release.apk` from the repository's **Releases** tab. If Android prompts for it, grant your browser or file manager permission to install the APK. An in-place update requires the same application ID and signing certificate as the installed app.

1. Open **Home** and paste a link or enter a YouTube search. Android's **Share** menu can also send a link to CATO-TUBE.
2. Open **Choose format** and pick **Video** or **Audio**. Available choices show the resolution or audio bitrate, plus the video codec when known.
3. Tap **Download** and watch the transfer on **Downloads**. For sources that expose separate video and audio tracks, CATO-TUBE downloads both and combines them into one file.
4. Tap **Play** on a saved transfer or open **Music** or **Videos** from Home. Both libraries also let you pick a local media file.
5. Use **Settings** for the download folder, theme, notifications, and the default setting for Browser Shields.

| Edition | Application ID | Features |
| --- | --- | --- |
| **Full** | `com.cathaxor.catotube` | YouTube search and metadata, supported website extraction, the Media3 player, background playback, picture-in-picture, and torrents on ARM devices |
| **Lite** | `com.cathaxor.catotube.lite` | Direct HTTP(S) media, HTML media discovery, the in-app browser, the download queue, and playback through Android's `VideoView` |

## How it works

```mermaid
flowchart TD
    input["Pasted or shared link, search, or browser discovery"]
    resolve["Resolve a direct link or extract available formats"]
    choose["Choose an audio or video format"]
    preview["Play a compatible source"]
    queue["Queue a downloadable source"]
    fetch["Fetch one file or fetch video and audio concurrently"]
    merge["Remux separate tracks when needed"]
    save["Publish the finished file and store its content URI"]
    library["Open from Downloads, Music, or Videos"]
    input --> resolve --> choose
    choose --> preview
    choose --> queue --> fetch --> merge --> save --> library
```

### 1. Link resolution and format selection

1. **Route the input.** Home trims the input and looks for an HTTP or HTTPS URL. Full runs a native YouTube search for plain text. It tries NewPipe first and uses yt-dlp search as a fallback. Lite and unsuccessful Full searches can open the YouTube results page in Browse.
2. **Recognize direct media.** A supported extension such as `.mp4`, `.m4a`, or `.m3u8` produces a format immediately. URLs with embedded credentials are rejected.
3. **Use site extractors in Full.** The TikTok parser checks eligible public video pages for structured format data. For YouTube, NewPipe resolves streams, playlists, or channel results. Playlist and channel results show links to individual items. For video results, Full also queries the bundled yt-dlp extractor, uses its formats when NewPipe is unavailable, and combines distinct choices when both succeed. yt-dlp uses `--dump-single-json` and `--skip-download` to retrieve format and metadata JSON.
4. **Inspect the HTML when necessary.** OkHttp follows the link and checks the final URL and response MIME type. If the response is a web page, the parser inspects up to 512 KiB for media tags and Open Graph audio or video URLs. Relative URLs are resolved against the final page URL. Browse can also collect recognized media URLs requested by the WebView.
5. **Prepare usable choices.** A `Variant` carries the media URL, container, MIME type, request headers, optional audio URL, resolution, and codec. Video-only MP4 can pair with AAC audio. Video-only VP8 or VP9 WebM can pair with Opus or Vorbis audio. Extracted choices are deduplicated and sorted with downloadable formats ahead of streams, higher resolution first, and H.264 ahead of other codecs at the same resolution. The picker defaults to the first downloadable format in the selected tab. HLS and DASH manifests in the picker are playback choices.

[Shared URL and HTML resolver](app/src/main/java/com/cathaxor/catotube/MediaSource.kt) · [Full extractor](app/src/full/java/com/cathaxor/catotube/SiteExtractor.kt) · [NewPipe integration](app/src/full/java/com/cathaxor/catotube/NewPipeExtractor.kt) · [Format picker](app/src/main/java/com/cathaxor/catotube/FormatSheet.kt)

### 2. Download, progress, and resume

`TransferService` is an Android foreground service. It executes jobs one at a time. Each job stores its format and destination in a local record. For a format with separate tracks, two workers fetch video and audio concurrently. If one fails, the service cancels the other worker's active HTTP calls and retains partial data for retry.

| Server response | Transfer strategy |
| --- | --- |
| Valid one-byte `206` response with a strong validator and total length of at least 4 MiB | Four parallel ranges per track |
| Same conditions with a total length of at least 1 MiB and below 4 MiB | Two parallel ranges per track |
| No valid range support, no qualifying validator, or a smaller file | Sequential download |

The engine checks range support using `Range: bytes=0-0` and requests identity encoding so byte offsets refer to the stored bytes. It accepts a strong ETag or, when the server supplies no ETag, a qualifying `Last-Modified` date at least 60 seconds older than the response's `Date`.

```text
for each track in the selected format:
    if a completion marker matches the local track length:
        reuse the finished track
    else if the range probe confirms that parallel transfer is usable:
        reuse segment files only when the saved total and validator match
        for each segment in parallel:
            offset = segment start + bytes already saved for that segment
            request the remaining bytes with Range and If-Range
            verify the returned byte interval, total length, and validator
            append the response to the segment file
        if the server rejects the ranges:
            clear the segments and transfer sequentially
        otherwise:
            join the segments in order and verify the resulting length
    else:
        transfer sequentially
        resume a validated partial with Range and If-Range when possible
        restart from byte zero if the server returns the full file

combine tracks if needed, publish the file, record its URI, and clear temporary files
```

The UI reports queued, downloading, combining, saving, paused, failed, and saved states. **Pause** cancels active requests. **Resume** or **Retry** runs the saved job again. If a site's temporary URL expires, open the original link again to obtain a fresh format. Download speed depends on network conditions, host limits, and range support.

[Transfer service and local records](app/src/main/java/com/cathaxor/catotube/Downloads.kt) · [Parallel range implementation](app/src/main/java/com/cathaxor/catotube/RangeDownload.kt)

### 3. Remux and save

1. **Remux when necessary.** Android's `MediaExtractor` reads the video and audio tracks. The muxer copies compressed samples, choosing the sample with the earlier presentation timestamp on each iteration. Full uses Media3's MP4 muxer for compatible H.264, HEVC, VP9, or AV1 with AAC. The platform muxer handles compatible WebM combinations and Lite's MP4 path. Remuxing avoids re-encoding.
2. **Publish to storage.** The default location is `Downloads/CATO-TUBE`. Android creates it when the first file is saved. The app copies into a pending MediaStore entry and marks it visible after the copy succeeds. A custom folder uses Android's system folder picker and a persisted read/write grant. When publishing fails, CATO-TUBE attempts to delete the incomplete output.
3. **Keep the content URI.** The app stores the saved file's `content://` URI and uses it for Play, Share, and **Remove from storage**. Removal asks for confirmation and uses Android's additional consent dialog when required. The download record is removed after the file is deleted. A partial download can be cleared separately.

The app uses Android's scoped storage. MediaStore handles files created by the app, and Android's file or folder picker grants access to items the user selects.

[Sample copy and platform muxing](app/src/main/java/com/cathaxor/catotube/MediaMerger.kt) · [Full MP4 muxer](app/src/full/java/com/cathaxor/catotube/Mp4Tracks.kt) · [Storage publishing](app/src/main/java/com/cathaxor/catotube/MediaStorage.kt)

### 4. Playback

Full playback runs through a Media3 `MediaSessionService`. The app sends the content URI or a compatible HTTP(S) source, MIME type, and request headers to the session. ExoPlayer reads local media and supported progressive, HLS, and DASH streams. The session supports Android media controls and background audio when enabled. Android picture-in-picture is available for video on supported devices. Lite plays compatible sources using Android's `VideoView`.

Video and music have separate layouts. Long titles scroll on one line, and tapping the title opens the full caption. Actual playback depends on the container, codec, and device decoder support.

[Full player UI](app/src/full/java/com/cathaxor/catotube/PlayerPane.kt) · [Media session](app/src/full/java/com/cathaxor/catotube/PlaybackService.kt) · [Media3 supported formats](https://developer.android.com/media/media3/exoplayer/supported-formats)

### 5. Browser and Shields

The browser uses Android WebView. On navigation, it resets the discovered-media list and looks up the Shields setting for the new site's registrable domain. With Shields enabled, the request interceptor checks third-party subrequests against known ad and tracker domains and selected URL path rules. Blocked requests receive an empty HTTP `204` response and increment the counter. Third-party cookies are disabled for that page. A per-site toggle persists the exception and reloads the page.

**Find media** can inspect the current page or pass a detected media URL to the same format resolver used by Home. The browser's interception rules cover a defined set of requests and sites may serve other ads.

[Browser integration](app/src/main/java/com/cathaxor/catotube/BrowserPane.kt) · [Shields rules](app/src/main/java/com/cathaxor/catotube/BrowserShields.kt)

### 6. Torrents in Full

On supported ARM devices, libtorrent4j handles peer discovery and transfer. CATO-TUBE accepts a magnet link or a local `.torrent` file, keys the job by its info hash, and stores its metadata and payload in app-private storage. **Pause** and **Resume** control the native session. After an app restart, Resume can reopen a stored torrent and reuse the existing payload. **Save files** checks that each completed file is inside the expected payload directory and matches the expected size before publishing it under the selected folder's `Torrents` subfolder.

[Torrent UI, session, and export](app/src/full/java/com/cathaxor/catotube/TorrentPane.kt)

## Project layout and dependencies

| Path | Responsibility |
| --- | --- |
| `app/src/main` | Shared Kotlin and Android Views UI, format chooser, browser, queue, HTTP transfer, storage, app resources |
| `app/src/full` | NewPipe, yt-dlp, TikTok page parsing, Media3, libtorrent4j, Full-only resources and manifest |
| `app/src/lite` | Lite replacements for site extraction, platform playback, MP4 muxing, and torrent entry points |
| `app/build.gradle.kts` | Flavor configuration, Android SDK versions, and dependency versions |

| Component | Version | Purpose |
| --- | --- | --- |
| OkHttp | 5.5.1 | HTTP requests and downloads |
| NewPipe Extractor | 0.27.1 | YouTube search, streams, playlists, channel results, and comments |
| youtubedl-android | 0.18.1 | Runs the bundled yt-dlp extractor |
| yt-dlp | 2026.11.23 | Extracts site metadata and stream URLs |
| AndroidX Media3 | 1.11.1 | Full playback, Android media sessions, and MP4 muxing |
| libtorrent4j | 2.1.0-38 | ARM and ARM64 torrent transfers |

Download records, settings, browser exceptions, and the torrent catalog are stored in `SharedPreferences`. Temporary payloads stay in app-private files until export. NewPipe comes from JitPack, and the Android and JVM dependencies resolve through Google Maven and Maven Central. [Build configuration](app/build.gradle.kts) · [Repository configuration](settings.gradle.kts)

## Build and verify

Open the root project in Android Studio. Install Android SDK Platform API 37 and Build Tools 36.0.0. The project uses AGP 9.3.1 and the included Gradle 9.9.2 wrapper. JDK 21 is the verified Gradle runtime, and compilation targets Java 17. [AGP compatibility](https://developer.android.com/build/releases/agp-9-3-0-release-notes)

```powershell
# Windows. On macOS or Linux, use ./gradlew with the same tasks.
.\gradlew.bat :app:assembleFullDebug :app:assembleLiteDebug
.\gradlew.bat :app:lintFullDebug :app:lintLiteDebug
.\gradlew.bat :app:assembleFullRelease
```

Debug APKs are written under `app/build/outputs/apk/full/debug/` and `app/build/outputs/apk/lite/debug/`. The Full release task writes an unsigned APK under `app/build/outputs/apk/full/release/`.

### Sign and publish a release

1. Use Android Studio's **Generate Signed App Bundle or APK** flow or align the unsigned APK with `zipalign` and sign it with `apksigner`. Use the same release key for future updates.
2. Run `apksigner verify --verbose --print-certs CATO-TUBE-1.3.0-release.apk`. Generate a SHA-256 checksum for the signed file.
3. Create the GitHub release with tag `v1.3.0` on the commit containing the source used to build the APK. Publish the signed APK, the checksum, and the corresponding source and notices. Keep signing credentials private.

[Android app signing](https://developer.android.com/studio/publish/app-signing) · [GitHub Releases](https://docs.github.com/en/repositories/releasing-projects-on-github/managing-releases-in-a-repository)

### Smoke tests for v1.3.0

- Download the chosen format and play the saved file. The phone QA build was exercised with YouTube 1080p, Facebook 1436p, TikTok 720p, and Instagram 1080 × 1920. The QA build uses the same Full source under a separate application ID.
- Pause and resume a parallel transfer. Check that the next requests resume from the saved offsets. Test a server that ignores Range and compare the saved file's SHA-256 with the original in both cases.
- Check the notification prompt, default and custom folders, remove-from-storage flow, long captions, and the browser's Shields counter.

Site-specific formats vary with the source and can change when a website changes. Extractors may be unable to resolve private, expired, or region-restricted content. Use media you have permission to download.

## License

The original CATO-TUBE source and assets are available under [Apache 2.0](LICENSE). See [third-party licenses and Full APK distribution terms](THIRD_PARTY.md).
