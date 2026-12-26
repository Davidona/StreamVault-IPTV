# Cast audio conversion (design)

Status: **approved and built** (phone-side bridge, Cast wiring, setting). Real-Chromecast validation is still needed; see "Tests and validation".

## Problem

The Default Media Receiver on Chromecast plays AAC, MP3 and Opus. It cannot decode MPEG audio
layer II (`audio/mpeg-L2`, common on European DVB-sourced IPTV), MP1, DTS, TrueHD or AC-4. It
plays AC-3/E-AC-3 only by passing the bitstream over HDMI, so a TV or soundbar with no Dolby
decoder gets silence. In all these cases the TV shows video with no sound. The phone plays the
same stream with sound because it bundles the Media3 FFmpeg decoder
(`player/libs/media3-decoder-ffmpeg-1.11.0.aar`: `ac3`, `eac3`, `dca`, `mp2`, `mp3`, `truehd`).

Today the phone only warns (`cast_audio_codec_warning`). This design makes the phone convert the
audio and serve the TV a stream it can play.

## Approach: a phone-side "Cast audio bridge"

When the audio is not castable, the phone becomes the only client of the provider and serves
the TV a local HLS stream over the LAN:

```
provider ──HTTP──▶ phone: headless ExoPlayer (app's data-source stack)
                     ├─ video samples ──(no decode, passthrough)──────────┐
                     └─ audio ─▶ FFmpeg/MediaCodec decoder ─▶ PCM         │
                                  ─▶ downmix to stereo ─▶ MediaCodec AAC ─┤
                                                                           ▼
                    init.mp4: FragmentedMp4Muxer (media3-muxer) │ fragments: own moof/mdat writer
                                                   ▼
                    segmenter: live 2 s keyframe cuts │ VOD 6 s grid
                                                   ▼
            TV ◀──HTTP (LAN)── CastMediaServer: /cast-media/<token>/index.m3u8, init*.mp4, live-N.m4s / vod-N.m4s
```

### Pipeline (`:player`, new package `com.streamvault.player.castbridge`)

1. **Source: a second, headless ExoPlayer.** It is built from the same
   `PlayerDataSourceFactoryProvider` / `PlayerMediaSourceFactory` as `Media3PlayerEngine`, so
   headers, User-Agent, proxy, TLS policy, DNS policy, HLS quirks (`LenientHlsPlaylistParserFactory`,
   `HlsFormatSniffFallback`), raw MPEG-TS live handling and retry rules all apply unchanged. This is
   the main reason to build on ExoPlayer rather than raw extractors.
2. **Video: `PassthroughVideoRenderer`**, a `BaseRenderer` that reads encoded samples from its
   `SampleStream` and hands them to the muxer without decoding (this is how Transformer's own
   asset loader works). H.264 and H.265 only. Annex-B samples (from TS) and AVCC samples
   (from MP4/MKV) are both accepted, because the muxer converts Annex-B. The phone does no video
   decoding, so CPU and heat stay low.
3. **Audio: the normal audio renderers** (`FfmpegAudioRenderer` first for MP2/DTS/AC-3, then
   `MediaCodecAudioRenderer`) with a custom **`AacEncodingAudioSink`** instead of the
   `AudioTrack` sink. It is modelled on the existing `LiveAudioTapAudioSink`. It takes 16-bit PCM,
   downmixes to stereo with Media3's `ChannelMixingAudioProcessor`, and encodes AAC-LC
   48 kHz / 192 kb/s with `MediaCodec` (`c2.android.aac.encoder` exists on every device). Input at
   88.2 to 192 kHz is first brought down to 44.1 or 48 kHz by a whole factor. The sink
   reports its position from the PCM it consumed, so it acts as the player clock.
4. **Muxer.** *As built:* Media3 `FragmentedMp4Muxer` (new dependency
   `androidx.media3:media3-muxer:1.11.0`, same version as the rest of Media3) writes only the init
   segment (`ftyp`+`moov`, with the real avcC/hvcC and AAC config). The `moof`+`mdat` fragments
   come from our own small writer (`Fmp4Fragments.kt`: `tfdt` v1, `trun` v1 with signed
   composition offsets, default-base-is-moof), so every segment starts exactly where the
   segmenter cut, which VOD needs for its fixed grid. Media3 gives only presentation times, so
   `VideoDtsAssigner` derives decode times from a reorder buffer of 8 samples.
5. **Segment store and playlist.** Segments live in RAM.
   - Live: a sliding window of up to 90 segments (about 3 minutes), capped at 96 MB, with `#EXT-X-MEDIA-SEQUENCE`. A source
     restart (retry, provider reconnect) adds `#EXT-X-DISCONTINUITY` and a new init segment.
   - VOD: see [VOD](#vod).

**Why fMP4 and not TS segments:** Android has no MPEG-TS muxer (`MediaMuxer` and media3-muxer
write MP4/WebM/Ogg only), and the Cast SDK has a declared `HlsSegmentFormat.FMP4` path, which
`CastManager` already sends. If real-device tests show fMP4 HLS failing on older Chromecasts,
the fallback is a small TS muxer of our own (PAT/PMT, PES, ADTS AAC, PCR) behind the same
segmenter interface.

### Server (`:feature:playback`, no Media3)

`CastSubtitleServer` becomes a general **`CastMediaServer`** with routes. It keeps the same rules:
it binds to the Wi-Fi/Ethernet address only, uses a random 128-bit token per cast session in the
path, serves read-only GETs with CORS, and stops when the session ends. New behaviour:
- It streams segment bodies (up to ~4 MB) instead of building the whole response in memory.
- It allows 8 concurrent clients, because the receiver fetches the playlist and segments in
  parallel.
- A request for the next segment that is not ready yet waits up to one segment duration before
  returning 404, so the receiver does not back off.
- Subtitles keep their current `/cast-subtitles/` route.

`:feature:playback` calls the bridge only through a Media3-free interface exported by `:player`
(`CastAudioBridge` → `CastBridgeSession { playlist(), segment(name), state: StateFlow }`), so the
Gradle boundary that bans `androidx.media3` in `:feature:playback` holds.

### Cast flow changes (`CastManager`, `PlayerViewModelActions`)

1. `castCurrentMedia` decides whether to use the bridge (see [Detection](#detection)).
2. If it does, it **stops** the phone's local player. Today the player is only paused, which can
   leave its provider connection open.
3. It starts the foreground service and the bridge with the phone's selected audio track. It
   waits until `init.mp4` and two segments exist (about 4–6 s for live), then loads
   `http://<lan-ip>:<port>/<token>/live.m3u8` with `application/x-mpegURL`, `HlsSegmentFormat.FMP4`
   and `HlsVideoSegmentFormat.FMP4`.
4. The output has a single audio track (the converted one), so the receiver-side audio language
   switch does nothing. The track is chosen on the phone, in the player's audio menu, see
   [Changing the audio track](#changing-the-audio-track).
5. When the Cast session ends, the bridge, server and service stop, and the phone resumes local
   playback as it does today.

The "Casting" notice becomes "Casting with converted audio". If the bridge fails (no LAN address,
encoder error, source not reachable), the app falls back to today's direct cast plus the
existing warning.

### Changing the audio track

- The bridge lists the audio tracks it can decode once it has opened the stream
  (`CastBridgeSession.audioTracks`), with the converted one marked. Until then the list the phone's
  player had before it was stopped stands in. `CastManager.audioTracks` publishes it, and the player
  of the cast shows it in its usual audio menu. Tracks of one language are told apart by codec and
  channels, or a number.
- A choice names the track (container id, language, label, codec, channels), not only its language.
  `CastBridgeTrackSelector` selects it before any audio is converted; if the reopened stream has no
  such track, the language decides.
- Choosing restarts the bridge as a new load: a VOD from the receiver's position, live from the
  live edge. The old conversion ends before the new one opens the provider. A later choice replaces
  a restart that is still running and keeps its start position.
- A restart that fails is handled like a failed first conversion: direct cast with the notice, or
  "load failed" and playback on the phone when the receiver cannot fetch the stream.
- For movies and episodes the choice is saved like a track choice on the phone. For live it lasts
  for the cast session.
- A direct (not converted) cast has no such list, and its audio menu is unchanged.

## Scope

| Source | Handling |
|---|---|
| Live raw MPEG-TS | Bridged (headless ExoPlayer reads TS as the phone does). As a side effect it becomes castable with no URL-rewriter plugin, which `resolveCastRequest` currently rejects. |
| Live HLS (TS or fMP4 segments) | Bridged; the phone follows the provider playlist and re-segments. |
| VOD (MP4, MKV, TS, HLS VOD) | Bridged, with seeking, below. |
| DASH / Smooth / DRM / RTSP | Out of scope (DRM: cannot be repackaged; RTSP: not castable today). |
| MPEG-2 / VC-1 video | Out of scope: the receiver cannot decode the video either, and video transcoding is far heavier. Detected, and the app keeps today's message. |

### VOD

The playlist is a full `#EXT-X-PLAYLIST-TYPE:VOD` list of nominal 6 s segments covering the known
duration, so the TV shows a normal seek bar. Segments are produced on demand: a request for a
segment outside the produced window (beyond about 30 s ahead) restarts the pipeline with a seek to
that segment's start. Because video is passed through, a real segment starts on the keyframe at or
before the nominal start. `tfdt` carries the true timestamps, so the receiver can place the
samples. Production runs at up to 2× real time and stays at most 60 s ahead, to bound memory. The
VOD resume position (`startPositionMs`) is the first segment requested. The risk is that the
receiver may stall on `EXTINF` versus actual duration mismatches; this is the first thing to check
on a real Chromecast, and the reason VOD ships second.

## Detection

Decided on the phone when the user casts, in `castCurrentMedia`. A new pure function in
`CastTracks.kt`, `castAudioBridgeDecision(...)`, makes the decision and is unit tested:

*As built* (`shouldConvertCastAudio` in `CastTracks.kt`):

1. If `playerStats.audioCodec` is known (`PlaybackState.READY`), use the bridge when
   `castUnsupportedAudioFormatName(codec)` is non-null and the setting allows that codec.
2. Otherwise (cast before the first frame, or zapping while casting) convert only when the cast
   it replaces was converted: channels of one provider usually share an audio format.
   `AudioCompatibilityMemoryStore` was not used: its keys are engine-internal media ids.
3. Video must be H.264/H.265 when known; a VOD item needs a known duration.
4. When the bridge fails to start, the stream is sent as it is (with a notice), if the receiver
   can fetch it.

**AC-3/E-AC-3:** the phone cannot ask the Default Media Receiver whether the TV has Dolby
passthrough. Setting, *Settings › Playback › Audio › Cast audio conversion*:
- **Convert unsupported audio** (default): MP2, MP1, DTS, TrueHD, AC-4, AC-3 and E-AC-3 are all
  converted.
- **Keep Dolby audio**: AC-3/E-AC-3 are sent as-is, for TVs or soundbars that decode Dolby.
- **Off**: never convert (today's behaviour, with the warning).

Converting AC-3 costs 5.1 output on Dolby-capable setups, which is why the setting exists.

## Costs

**CPU and heat.** There is no video decode or encode. The work is audio decoding (FFmpeg MP2/AC-3
is a few percent of one core), AAC encoding (a few percent), muxing and socket I/O. Expect heat
well below local video playback. To be measured on a real phone with `dumpsys batterystats` and
`dumpsys thermalservice`.

**Battery and network.** The dominant cost is Wi-Fi: the phone downloads the stream once and
uploads it once to the TV, so radio traffic is twice the stream bitrate (for example 2 × 6 Mb/s
for an HD channel). Both legs share the access point, so 4K on a busy 2.4 GHz network may
rebuffer. The screen can be off.

**Phone sleep and app in background.** A new foreground service, `CastBridgeService`, runs while
the bridge runs. It is modelled on `TorrentPlaybackService`:
- `foregroundServiceType="mediaPlayback"` (already declared and permitted by the app). Producing
  media for playback on a Cast device is media playback. `mediaProcessing` is not used because
  Android 15 limits it to 6 h a day.
- An ongoing notification, "Converting audio for <TV name>", with a Stop action.
- A partial wake lock and a Wi-Fi lock (`WIFI_MODE_FULL_LOW_LATENCY` on API 29+, `HIGH_PERF`
  below), so the CPU and radio keep running with the screen off.
- A process in the foreground-service state keeps network access in Doze and App Standby.
  Aggressive OEM battery managers can still kill it; the receiver then shows a playback error and
  the Cast session stays connected. This is documented, not solved.
- The service starts while the user is in the app (they just tapped Cast), so Android 12+
  background-start limits do not apply. It stops on session end, on Stop, on direct-cast media
  replacing bridged media, and on app process death.

**Providers that allow one connection.** With the bridge, the TV never contacts the provider:
only the phone does, through one connection. That is better than today, where the paused local
player may keep its connection while the TV opens a second. The order matters: the local player
is stopped first, then the bridge connects. Some providers release a connection a few seconds
late, so the bridge's first connect uses the existing live retry policy (backoff) instead of
failing at once. Provider credentials in the URL also no longer leave the phone.

**Latency and memory.** Live delay grows by about 3 segments (6–10 s), plus about 5 s at startup.
RAM is capped at 96 MB of segments.

## Feasibility: Media3 Transformer vs a custom pipeline

Transformer is not a fit, for four reasons:
- It is a file-export API: one output file, done at end of input, progress measured against
  duration. Live sources never end, and the docs describe remote *progressive* input only.
- Its decoders come from a `Codec.DecoderFactory` over `MediaCodec`. Phones have no MP2 or DTS
  decoder, and the FFmpeg decoder class in the AAR is package-private, so wiring FFmpeg into
  Transformer means wrapping internals.
- Its internal ExoPlayer does not use our data-source stack (headers, proxy, TLS, DNS, retries),
  which IPTV sources depend on.
- It cannot yield segments while it runs.

The custom pipeline uses the same public building blocks Transformer uses internally: ExoPlayer
with custom renderers and an `AudioSink`, `MediaCodec` for AAC, and media3-muxer. All are
available in Media3 1.11.0 and marked `@UnstableApi`, which this module already opts into.

**FFmpeg ABIs:** the AAR ships `arm64-v8a` and `armeabi-v7a` only. On the x86_64 emulators,
FFmpeg works only through the image's ARM translation (Android 11+). The first implementation step
confirms that `FfmpegLibrary.isAvailable()` is true on the validation AVD. If it is not, MP2 cannot
be exercised on the emulator, and validation uses the debug "force bridge" mode with AAC input
(below).

## Strings (37 locales each, `feature/playback` and settings module)

- Setting title, three option labels, one-line description.
- Notice: "Casting with converted audio".
- Notice: "Couldn't convert the audio; casting without it" (fallback).
- Service notification title "Converting audio for %1$s", text, Stop action, channel name.

## Tests and validation

**Unit tests (JVM/Robolectric):** `Fmp4Segmenter` box splitting (fragments split across writes,
large `mdat`, 64-bit sizes); live playlist window, media sequence and discontinuity; VOD playlist
and the on-demand restart decision; segment store byte cap; `CastMediaServer` routes, tokens,
CORS, waiting for the next segment, 404 after stop; `castAudioBridgeDecision` for every codec,
setting and READY/not-READY case; AAC frame timestamp continuity across PCM buffers of odd
sizes; the service lifecycle state machine.

**Emulator** (own read-only AVD, per `AGENTS.md`):
- A host test source made with `ffmpeg`: H.264 + MP2 live TS, and H.264 + AC-3, served on
  `10.0.2.2`.
- A debug-only option that starts the bridge without a Cast device, plus a "force bridge" option
  for AAC sources.
- Over `adb forward`, use `ffprobe` on `live.m3u8` (expect h264 + aac) and fetch it for 2+
  minutes (media sequence advances, `tfdt` continuous).
- The app's own player plays the bridge URL in loopback, checked with the `AGENTS.md`
  live-validation protocol: 61 screenshots at 2 s, unique-hash count, media session `PLAYING`
  with `error=null`, and the log `rg` checks. Run on two channels (MP2 and AC-3).
- Screenshots of the setting and notices in `classic_blue`, `light` and `amoled_black`.

**As built (emulator results, `Claude_PhoneAudit`, API 36 x86_64, read-only):**
- `libffmpegJNI.so` loads through ARM translation, so MP2 and AC-3 decode on the emulator.
- Neither adb's host redirect nor a host-side client was reliable over a two-minute run (the guest
  dropped adb twice). Instead, the debug receiver (`DebugCastBridgeReceiver`, debug build only)
  has a `probe` action. It acts as the receiver over loopback inside the app: it polls the
  playlist every 2 s, fetches each new segment once, and writes init + segments to one file,
  which is then pulled and checked with `ffprobe`/`ffmpeg` on the host. The source is a file in
  app storage, played as live.
- **Live, H.264 + MP2 TS:** 130 s probe; 68 segments, 0 request failures, media sequence +1 every
  2 s with no stall. Output is h264 High 1280x720 + AAC-LC 48 kHz stereo, with no decode errors,
  constant 40 ms video DTS steps, and no audio gap over 50 ms. 68 frames sampled at 2 s give 68
  unique hashes.
- **VOD, H.264 + AC-3 5.1 mkv, starting at 60 s:** all 34 segments (200 s) were served at about
  2x real time, with no decode errors and a downmix to stereo AAC.
- **A/V sync** (a flash and a 1 kHz beep every 2 s): audio leads video by a median of 27 ms (live)
  and 21 ms (VOD) in the output, while the sources measure +21 ms and +11 ms. So the bridge moves
  audio about 32–47 ms earlier, near the edge of the usual tolerance (audio lead up to about
  40–45 ms). Check this on a Chromecast.
- The first emulator run produced unplayable fragments: Media3's TS reader hands out an
  access-unit-delimiter-only sample for each frame. These units are now dropped
  (`containsVideoSlice`) with a unit test.
- Without the foreground service, Android froze the cached app process within about 20 s and
  segment production stopped. The debug receiver now starts `CastBridgeService` as a real cast
  does, and production kept pace with it running.
- **Not run:** the in-app player playing the bridge URL with the full `AGENTS.md`
  live-validation protocol (media session, `rg` log checks), and a cast from the player screen
  (no Cast device on an emulator).
- Settings › Playback › Audio › Cast audio conversion: row and dialog captured in
  `classic_blue`, `light` and `amoled_black`, at rest and with D-pad focus on the row and on each
  option. The row and dialog reuse existing components (the dialog subtitle uses the existing
  description slot), so they add no new colour pairs.

**Still needed on real hardware (cannot be done here):** an emulator cannot discover a
Chromecast. Required before release:
- Chromecast with Google TV and an older Chromecast (fMP4 HLS acceptance).
- A TV with no Dolby decoder (AC-3 path).
- An MP2 channel and an AC-3 channel; VOD seeking.
- 30 minutes with the phone screen off.
- A one-connection provider.
- Battery drain and temperature over one hour.

## Delivery plan

1. `media3-muxer` dependency; `Fmp4Segmenter`, segment store, playlists, `CastMediaServer`, with
   unit tests.
2. Pipeline: headless ExoPlayer, `PassthroughVideoRenderer`, `AacEncodingAudioSink`; debug start
   path; emulator validation over `adb forward`.
3. `CastBridgeService`, wake/Wi-Fi locks, Cast flow wiring, detection, setting, strings in 37
   locales; live loopback validation.
4. VOD playlists and on-demand seek.
5. `docs/CHANGELOG.md` line under 1.3.0.
