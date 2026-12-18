# Watch progress sync through Google Drive: plan

Date: 2026-12-18
Status: Plan only. Nothing implemented.
Branch: `plan/drive-progress-sync` (cut from `UI-prs` at `57cb1b167`)
Line references were taken at `57cb1b167` and will drift; search for the named symbol if a line moved.

## 1. Goal

Stop a movie or an episode on one device, open StreamVault on another device signed in to the
same Google account, and it resumes at the same point. Continue Watching, the watched marks and
the Android TV "Watch Next" row match on both devices.

It runs on its own once the user is signed in to Google Drive. There is no button to press and
no import preview. The manual Drive backup (providers, favourites, settings) does not change and
stays manual.

**In scope (v1):** movies and series episodes from Xtream, Stalker, M3U and Jellyfin providers,
that is, rows of `playback_history` with a `remote_content_id`.

**Out of scope (v1):** live TV (resuming a live channel has no meaning), Stremio progress
(section 10), Trakt playback positions (section 10), a "resume from another device" prompt in
the player, and devices without Google Play Services (Fire TV and many cheap boxes, where Drive
sign-in already does not work).

## 2. What exists today (findings)

| Need | Today |
|---|---|
| Drive access | `GoogleDriveBackupSyncManager` (`data/.../manager/GoogleDriveBackupSyncManager.kt`) holds the `drive.appdata` sign-in, silent token refresh with retry (`withAuthRetry`, `:697`), and private helpers to find (`findRemoteFileId`, `:724`), upload (`uploadAppDataFile`, `:747`), list (`listRemoteBackups`, `:792`), download (`downloadAppDataFile`, `:889`) and delete (`deleteRemoteFile`, `:854`) files in `appDataFolder`. All operations share one `operationMutex` (`:165`). Sign-in is restored silently on a cold start (`init`, `:167`). |
| Only manual use | `pushBackup` is only called from Settings (`SettingsDriveBackupActions.kt:198`); `pullBackup` only from Settings and provider setup (`ProviderSetupViewModel.kt:313`). Nothing runs in the background. |
| Backup retention | `trimRemoteBackups` (`:837`) only touches names starting with `streamvault_backup_bundle_`, and `listRemoteBackups` only lists the backup names. A new file name outside those patterns is never listed or deleted by the backup code. |
| Identity across devices | Local ids differ per device. The backup already solves this: `PlaybackHistory.toPortableContentReference` (`BackupManagerImpl.kt:7647`) builds a `PortableContentReference` (provider reference + content type + remote id + parent remote id), and `resolvePortableHistoryIdentity` (`BackupManagerImpl.kt:7239`) maps one back to local ids. Both are `private` inside the 8,000-line `BackupManagerImpl`. |
| Provider reference | `BackupProviderReference` (`BackupManager.kt:200`) is server URL + username + Stalker MAC + provider type. |
| Writing history | `PlaybackHistoryRepositoryImpl` (`data/.../repository/PlaybackHistoryRepositoryImpl.kt`) keeps resume updates in memory (`pendingResumeUpdates`, `:51`) under `pendingProgressMutex` (`:53`) and writes them on `flushPendingProgress` (`:378`). Incognito mode skips every write. |
| Merging foreign history in | `importTraktHistory` (`:215`) already merges history from another source correctly: it takes the mutex, prefers a pending in-memory update over the stored row, writes in a transaction, sanitises the stream URL, updates the denormalised progress columns and clears the pending entry. The Drive merge follows the same shape. |
| When the player saves | Every 30 s while playing (`startProgressTracking`, `PlayerLifecycleActions.kt:174`, `delay(30_000)` at `:181`), and at every lifecycle boundary: pause to background, leaving the player, switching content (`queueForcedProgressFlush`, `:137`). |
| Removing history | `removeFromHistory` (Continue Watching "Remove", `RemoveContinueWatchingItem.kt:39`; recent channels), `clearAllHistory` (Settings, `SettingsViewModel.kt:1468`), `clearHistoryForProvider` (provider deletion, `ProviderDeletionCleanupWorker.kt:42`). None leave a trace, so a removal cannot be passed on to another device today. |
| Background work pattern | `TraktHistoryAutoSyncWorker` + `TraktHistoryAutoSyncTrigger` (`app/.../trakt/`) are a ready template: a `CoroutineWorker` with Hilt `@EntryPoint`, unique work, network constraint, a trigger that watches account state. They are registered in `StartupWorkRegistry.register()` (`app/.../StartupWorkRegistry.kt`). |
| App comes to the front | `StreamVaultApp` already observes `ProcessLifecycleOwner` (`StreamVaultApp.kt:97`). |
| Settings UI | The Drive section is drawn in `SettingsBackupAboutSections.kt`; its strings are `settings_drive_*` in `feature/settings/src/main/res/values/strings.xml` (`:754-769`). `locales_config.xml` lists 38 locales. |
| Watch Next row | `PlaybackSurfaceRefreshPort.refreshWatchNext()` refreshes the Android TV row (used by `PlayerHistoryCoordinator.refreshPlaybackSurfaces`). |

## 3. Design

### 3.1 One file per device

Each device writes only its own file in `appDataFolder`:

```
streamvault_progress_<deviceId>.json
```

and reads every other `streamvault_progress_*.json`. Two devices never write the same file, so
there is no read-modify-write race on Drive and no lost update when two TVs upload at the same
moment. The merge happens locally on the reading device.

`deviceId` is a random UUID created on first use and stored in device-local preferences. It is
**never** included in the configuration backup: restoring a backup on a second TV must not make
it write the first TV's file. `PreferenceBackupRegistry` is an allow-list, so the new keys simply
stay out of `portableStorageKeys`; classify them `DEVICE_BOUND` and add a test that they are not exported.

### 3.2 File contents

```json
{
  "format": "streamvault-progress-v1",
  "deviceId": "6f1c…",
  "deviceName": "Living room TV",
  "writtenAt": 1766050000000,
  "entries": [
    {
      "provider": "sha256:9b2e…",
      "type": "SERIES_EPISODE",
      "remoteId": "88123",
      "parentRemoteId": "4410",
      "season": 2, "episode": 5,
      "positionMs": 1834000, "durationMs": 2700000,
      "status": "IN_PROGRESS",
      "watchCount": 1,
      "lastWatchedAt": 1766049000000,
      "title": "…", "posterUrl": "…"
    }
  ],
  "removed": [
    { "provider": "sha256:9b2e…", "type": "MOVIE", "remoteId": "5531", "removedAt": 1766040000000 }
  ]
}
```

- **Provider as a hash.** `provider` is SHA-256 of the normalised provider reference
  (type, server URL, username, Stalker MAC). Each device computes the same hash for its own
  providers, so matching works, and the file holds no server addresses or usernames.
- **No stream URLs.** Xtream stream URLs carry the account password. The reading device builds
  the URL from its own catalogue row. `title` and `posterUrl` are kept only so a row can be shown
  before the catalogue has the item (see 3.5); the poster URL is checked for embedded credentials
  with the same sanitiser used for stream URLs.
- **Size cap.** The newest 500 entries and the tombstones of the last 90 days. That is roughly
  150 KB uncompressed at worst, well under one Drive request.

### 3.3 Merge rule (pure function, unit-tested)

For each entry from another device, keyed by `(providerHash, type, remoteId, parentRemoteId)`:

1. Resolve it to a local row with the extracted resolver (3.4). Skip it when the provider is not
   configured on this device. Adding or restoring a provider clears the per-file "applied"
   markers, so the next pull reads every file again and picks up progress for that provider.
2. **Newest wins.** If the remote `lastWatchedAt` is later than the local one (or there is no
   local row), take the remote position, duration, status and `lastWatchedAt`; `watchCount` is the
   larger of the two.
3. **Ties:** completed beats in progress; then the larger position.
4. **Removals:** a tombstone later than the local `lastWatchedAt` deletes the local row. A local
   row watched after the removal stays (the user started it again).
5. Never touch live TV rows, and never write while incognito mode is on.
6. **Never touch the title playing on this device.** A pull that arrives during playback skips the
   entry for the current content; the running player is never moved, and its own saves (every
   30 s and on exit) stay the newest record.

**Both devices watching at once.** Different titles: no conflict, each title keeps its own newest
position. The same title in two rooms: neither player jumps; afterwards the device that stopped
*last* sets the resume point for both, even if the other one got further. This matches what
streaming services do within one profile. Two people following the same series separately can
turn the switch off on one device.

The function lives in `domain` next to `TraktHistoryMergePolicy` and has no Android dependencies.

**Clock skew.** `lastWatchedAt` comes from each device's clock. Android TV and phones use network
time, so skew is normally seconds. Accepted for v1; noted in section 9.

### 3.4 Shared pieces extracted first (no behaviour change)

- **`DriveAppDataClient`** (data): token handling, `withAuthRetry`, find, upload, list, download,
  delete, moved out of `GoogleDriveBackupSyncManager`. The backup manager keeps its public API and
  its tests; the progress sync uses the same client and the same mutex so a backup push and a
  progress push never interleave on the auth state.
- **`PortableContentResolver`** (data): `toPortableContentReference` and
  `resolvePortableHistoryIdentity` moved out of `BackupManagerImpl` so the progress sync and the
  backup import use one implementation. Existing backup tests must pass unchanged.

### 3.5 Applying remote progress

New repository method, modelled on `importTraktHistory`:

```kotlin
suspend fun applyRemoteProgress(changes: List<RemoteProgressChange>): Result<Int>
```

- Takes `pendingProgressMutex`; compares against a pending in-memory update first, then the row.
- Writes in one transaction, calls `syncDenormalizedProgress`, clears the matching pending entry.
- Remote rows that resolve to content not yet in the local catalogue (provider not synced yet)
  are counted as **unresolved**. The file's `modifiedTime` is then *not* recorded as applied, so
  the next pull tries those entries again.
- After any change: `refreshWatchNext()` and `refreshRecommendations()`.

### 3.6 Removals need tombstones

New Room table `playback_history_tombstones` (provider hash, type, remote id, parent remote id,
removed at). This needs a schema version bump and a migration that follows
`docs/DATABASE_MIGRATION_INVARIANTS.md`.

| Action | Recorded as a tombstone? |
|---|---|
| Continue Watching "Remove" (`RemoveContinueWatchingItem`) | Yes |
| Settings "Clear watch history" (`clearAllHistory`) | Yes, one per removed row, so it clears every device (D4, decided 2026-12-18) |
| Provider deleted (`clearHistoryForProvider`) | No: the other device may still use that provider |
| Live TV recent channels | No: live rows are out of scope |

Tombstones older than 90 days are pruned by the existing daily maintenance worker.

### 3.7 When it runs

| Trigger | What | How |
|---|---|---|
| Any history write (30 s tick, flush, mark watched, remove) | Upload, delayed | The repository emits a change signal. A unique one-time `DriveProgressPushWorker` is enqueued with `ExistingWorkPolicy.KEEP` and a **3-minute** initial delay, so a whole viewing produces one upload every ~3 min, not one per tick. |
| Leaving the player, or the app going to the background (`queueForcedProgressFlush`) | Upload now | Same worker enqueued with `REPLACE` and no delay, after the flush completes. This is the upload that matters for "stop here, continue there". |
| App comes to the front (`ProcessLifecycleOwner` ON_START) | Download | Throttled to once per 60 s. |
| Sign-in to Drive, or the switch turned on | Download, then upload | Through a trigger like `TraktHistoryAutoSyncTrigger`, watching `authState` and the preference. |
| Background catch-up | Download | Periodic work every 6 h with a network constraint, so the Watch Next row is fresh even if the app is not opened. |

All work needs a network connection. A pull lists `streamvault_progress_*` once (1 request),
then downloads only files whose `modifiedTime` changed since the last applied pull
(stored per file id). With two devices that is about 2 requests per app start and 20 uploads per
hour of viewing, far inside Drive's free per-user limits.

**Stale devices.** A device may delete another device's progress file that has not changed for
180 days (a TV that was reset or thrown away).

### 3.8 Auth failures

`withAuthRetry` already turns a revoked or expired grant into `DriveAuthState.NeedsConsent`. The
background workers then stop quietly (`Result.success()`, no retry loop) and the Settings section
shows the existing "sign in again" state. No notification.

### 3.9 Settings

In the existing Google Drive section (`SettingsBackupAboutSections.kt`), visible only when signed in:

- Switch **"Sync watch progress"**, subtitle "Continue on another device signed in to the same Google account." On by default (decision D2).
- Line **"Last synced: %1$s"**, or the existing "Never synced yet".

That is 3 new strings in `feature/settings/src/main/res/values/strings.xml`, translated into all
38 locales from `locales_config.xml`. The preference is device-local and is not part of the
configuration backup.

This touches the Settings screen, so per AGENTS.md rule 19 every CTA and input in that section is
checked against rules 12 to 15 in the same PR, with screenshots in `classic_blue`, `light` and
`amoled_black` (rule 22). The switch reuses the existing settings toggle component, so no new
colour pairs are expected; if any appear, their ratios are reported (rule 23).

## 4. Where the code goes

| Module | New or changed |
|---|---|
| `domain` | `WatchProgressSync` interface; `SyncedProgressEntry`, `ProgressTombstone`, `RemoteProgressChange`; `WatchProgressMergePolicy` (pure); `PlaybackHistoryRepository.applyRemoteProgress` and a change signal. |
| `data` | `DriveAppDataClient` (extracted); `PortableContentResolver` (extracted); `DriveWatchProgressSync` (codec, push, pull, stale-file cleanup); tombstone entity, DAO and migration; `PlaybackHistoryRepositoryImpl` changes; `DriveProgressPushWorker` and `DriveProgressPullWorker`; preferences for the switch, device id and per-file applied `modifiedTime`. |
| `app` | Trigger registered in `StartupWorkRegistry`; ON_START observer in `StreamVaultApp`; Hilt bindings in `RepositoryModule`. |
| `feature/playback` | After `queueForcedProgressFlush` completes, request the immediate push (through `PlayerHistoryCoordinator`, not a direct worker dependency). |
| `feature/settings` | Switch and last-synced line; strings in 38 locales. |
| `docs` | `GOOGLE_DRIVE_SETUP.md` (what the progress file is, privacy), `CHANGELOG.md` under the current version. |

## 5. Implementation order (one commit each)

1. Extract `DriveAppDataClient` from `GoogleDriveBackupSyncManager`. No behaviour change; all
   `GoogleDriveBackupSyncManagerTest` cases pass unchanged.
2. Extract `PortableContentResolver` from `BackupManagerImpl`. No behaviour change; backup tests
   pass unchanged.
3. Domain models and `WatchProgressMergePolicy` with unit tests.
4. Tombstone table, migration, and tombstone recording in `removeFromHistory` and `clearAllHistory`.
5. `applyRemoteProgress` in the repository, with tests for the pending-update and incognito cases.
6. `DriveWatchProgressSync`: file codec, push, pull, unresolved retry, stale-file cleanup.
7. Workers, change signal, foreground observer, startup registration, the player's immediate push.
8. Settings switch and last-synced line, strings in all locales.
9. Docs and changelog.
10. Emulator validation (section 7).

Steps 1 to 3 are independent of each other; everything after step 3 builds on the previous step.

## 6. Unit tests

- **Merge policy:** newer remote wins; older remote ignored; tie rules; watch count is the maximum;
  tombstone newer than local deletes; local watched after the tombstone survives; live rows ignored.
- **Codec:** round trip; unknown `format` rejected; oversize file rejected; no stream URL or
  plaintext provider credentials in the written JSON.
- **Pull:** own file skipped; unchanged `modifiedTime` skipped; unresolved entries leave the file
  unapplied and are retried; unknown provider hash skipped, then applied after that provider is added; 180-day stale file deleted.
- **Repository:** a pending in-memory update newer than the remote one is kept; a pull during playback leaves the playing title alone; incognito blocks
  writes; denormalised progress updated; Watch Next refresh requested.
- **Auth:** `NeedsConsent` stops the worker without retrying; a 401 gets one token refresh.
- **Coexistence:** a backup push and a progress push in parallel do not interleave (shared mutex);
  `listBackups` never shows a progress file; `trimRemoteBackups` never deletes one.
- **Backup:** the device id and the switch are not exported or imported.

Drive calls are tested against MockWebServer with `fixedAccessToken`, the same way
`GoogleDriveBackupSyncManagerTest` does.

## 7. Emulator validation

Two separate AVDs with a Google Play image, booted read-only (never an already-running emulator),
both with the same test playlist provider.

**Needs from the user:** sign one test Google account in to the Play Store on both AVDs, and
add that account as a test user on the OAuth consent screen if the project is still in Testing.
Claude does not enter passwords.

Scenarios, each with screenshots and the `DriveSync` log lines:

1. Play a movie on A for 2 minutes, leave the player. Bring B to the front: Continue Watching shows
   the movie, and resuming starts within a few seconds of A's position.
2. Same with a series episode; the series card and the unwatched count match.
3. Finish the episode on B; A marks it watched after coming to the front.
4. Remove an item from Continue Watching on A; it disappears on B.
5. A offline while watching; reconnect; B receives the position.
6. Turn the switch off on B; B stops uploading and downloading, and A's progress no longer appears on B.
7. Sign out of Drive on A; the workers stop without errors in a loop.
8. Settings Drive section screenshots in `classic_blue`, `light`, `amoled_black`, default and with
   focus on each control (AGENTS.md rule 22).

## 8. Decisions (defaults proposed, confirm or change)

| # | Question | Proposed default |
|---|---|---|
| D1 | What syncs | Movies and series episodes only. Not live TV. |
| D2 | On by default? | Yes, once signed in to Drive, with a switch to turn it off. |
| D3 | Conflict rule | The most recent viewing wins; watch count is the maximum. |
| D4 | Does "Clear watch history" clear the other devices too? | **Decided 2026-12-18:** yes, it clears every device, through tombstones. |
| D5 | Upload frequency | When leaving the player or the app, plus every 3 minutes during playback. |
| D6 | Provider identity in the file | SHA-256 hash, no plaintext URL or username. |
| D7 | Download frequency | When the app comes to the front (max once a minute), on sign-in, and every 6 h in the background. |

## 9. Risks and limits

- **Not instant.** The other device sees new progress when it comes to the front or on its next
  background pull. Drive cannot push changes to a TV.
- **Same provider needed.** Matching uses the provider's own ids, so both devices must have the
  same playlist (same server and username). A different account or a different source for the
  same film does not match. Xtream providers with several server addresses only match if both
  devices use the same address; the hash normalises scheme, case and trailing slashes but cannot
  know that two hostnames are the same service. Getting the playlist onto the second device is a
  one-time step: add it by hand, scan the QR code, or restore the Drive backup.
- **No Google Play Services, no sync.** Fire TV and many boxes cannot sign in to Drive.
- **Clock skew** between devices can make an older viewing look newer by the amount of the skew.
- **Consent screen in Testing** limits sign-in to listed test users and can expire grants after
  about 7 days; switch it to In production before release.
- **Restoring an old full backup** writes its history rows with their old timestamps; the next
  pull brings newer remote progress back, so nothing is lost, but the restoring device may show
  older positions for a minute.

## 10. Later (not in this branch)

- **Stremio progress.** `StremioPlaybackHistory` already has a stable `contentKey` and a
  `dismissedAtMs` tombstone, so it needs no resolver; it can be added as a second list in the same
  file.
- **Trakt playback positions.** The player already scrobbles pause and stop positions to Trakt,
  but `TraktHistorySyncService` only imports watched history. Reading Trakt's `sync/playback`
  would give cross-device resume to Trakt users, including on Fire TV, for titles with TMDB or
  IMDb ids.
