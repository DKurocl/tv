# TV

TV is a personal video library for Pixel 10 Pro running Android 17. The repository contains the development source. Stable releases require the owner's signing certificate and evidence from the target phone.

## Architecture and delivery order

1. Index owner-selected folders into a local SQLite catalog. Keep source identity, episode ordering, per-series languages and playback progress independent of the UI. Preserve the last complete index when a source is unavailable.
2. Play a catalog entry or incoming content URI in one Media3 session. Keep the video on a SurfaceView. Persist progress on playback events and sample position for visible controls only.
3. Connect read-only SMB, WebDAV and optional Jellyfin sources to the same library. Keep credentials in Android Keystore-backed storage. Fetch optional artwork with the owner's credentials and cache it.
4. Add styled ASS subtitles, chapter navigation, Cast, external displays and continue-watching shortcuts. Keep one playback owner as output routes change.
5. Review actual light and dark renders. Generate the startup and library-scroll baseline profile. Measure a cold launch, 24p refresh, decoder drops, battery and temperature on Pixel 10 Pro using 1080p HEVC and 4K AV1.
6. Run the checks in CI, sign the release with the existing owner key and verify the downloaded APK certificate and version. Obtainium tracks releases whose title starts with tv-.

The list describes the intended sequence. A source commit alone does not establish device performance or release readiness.

## Source behavior

Star a movie or a series to keep it in Watchlist. Unfinished includes titles with at least one unwatched file. Search matches titles and filenames, including episode tags. The full series stays together in search results.

Continue watching shows one entry per title. After an episode ends, the next available unwatched episode replaces it. The same order applies to the home widget, Quick Settings and the five-second countdown. The player moon button sets a session timer or stops autoplay at the end of this video.

The app indexes folders explicitly selected through Android's document picker. Locally indexed files can include matching ASS, SSA, SRT and WebVTT sidecars. When the sending app supplies a temporary content grant, a file can be reopened through that app if the grant expires.
Open video picks one document. Adding a source indexes that source. Pull down in the library or choose Refresh library in Settings to check all configured locations. When returning from playback, TV reuses the indexed entries and reloads watch history only if progress changed. Catalog edits invalidate that snapshot.

## Playback

Double tap either side to skip ten seconds, drag sideways to seek on release, or hold for temporary 2× playback. Swipe vertically on the left for brightness or on the right for volume. Pinch to fit or fill. Lock hides the transport controls until you unlock or press Back.

Each video starts in Original with no app video effect. For local SDR playback, Picture offers Cinema, Anime, Clarity, Shadows and Night. Each remembers its strength. Before and After compare the filter in the same shader. Crossing between Original and a filter reopens the decoder at the current position, which can briefly interrupt playback. Returning to Original removes the effect graph. Battery Saver, moderate thermal pressure, picture in picture and external displays also return to Original. Playback info shows a snapshot of the decoder, display rate and frame counters.

Cached video previews use a platform hardware decoder with a bounded decode window. They are generated only for local SDR frames up to 1080p that the decoder can expose to the preview pipeline. Timeline previews require paused playback.

Settings > Playback > Save power keeps the original video, disables frame extraction and reduces motion even when system Battery Saver is off. Skip intros is opt-in. TV schedules a one-time seek on the local player's media clock only for a named opening with a known end. Replay goes back to the opening without skipping it again.

SMB uses signed SMB2/3 with NTLM authentication. WebDAV and Jellyfin use HTTPS with platform certificate validation. HTTP-based videos require byte-range support. Jellyfin uses direct streaming. Cast uses the default receiver and therefore depends on the receiver's supported codecs and containers. The phone does not transcode video for a receiver.

The [device verification guide](docs/DEVICE-VERIFICATION.md) records profile, performance, signing and Obtainium requirements. Robolectric renders and loopback protocol tests exercise deterministic app behavior. Device acceptance is tracked separately.
