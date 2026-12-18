# Device sync through Google Drive: watch progress (phase 1) and provider offers (phase 2): plan

Date: 2026-12-18
Status: Phase 1 in progress on `feat/drive-progress-sync` (started 2026-12-18). Phase 2 not started.
Branch: `plan/drive-progress-sync` (cut from `UI-prs` at `57cb1b167`)
Line references were taken at `57cb1b167` and will drift; search for the named symbol if a line moved.

## 1. Goal

Stop a movie or an episode on one device, open StreamVault on another device signed in to the
same Google account, and it resumes at the same point. Continue Watching, the watched marks and
the Android TV "Watch Next" row match on both devices.

It runs on its own once the user is signed in to Google Drive. There is no button to press and
no import preview. The manual Drive backup (providers, favourites, settings) does not change and
stays manual.

**Phase 2** (section 10) adds provider offers: a device that is missing a provider another device
has is offered to add it, and never gets it without asking. Sections 2 to 9 describe phase 1.

**In scope (v1):** movies and series episodes from Xtream, Stalker, M3U and Jellyfin providers,
that is, rows of `playback_history` with a `remote_content_id`.

**Out of scope (v1):** live TV (resuming a live channel has no meaning), Stremio progress
(section 11), Trakt playback positions (section 11), a "resume from another device" prompt in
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
   30 s and on exit) stay the newest record. *As built:* a local row saved in the last 90 s
   (`WatchProgressMergePolicy.ACTIVE_PLAYBACK_WINDOW_MS`) counts as playing here, which needs no
   link from the merge to the player.

**Both devices watching at once.** Different titles: no conflict, each title keeps its own newest
position. The same title in two rooms: neither player jumps; afterwards the device that stopped
*last* sets the resume point for both, even if the other one got further. This matches what
streaming services do within one profile. Two people following the same series separately can
turn the switch off on one device.

The function lives in `domain` next to `TraktHistoryMergePolicy` and has no Android dependencies.

**Clock skew.** `lastWatchedAt` comes from each device's clock. Android TV and phones use network
time, so skew is normally seconds. Accepted for v1; noted in section 9.

*As built (review fix):* a device whose clock runs far ahead would otherwise win every merge. Drive
stamps each file's `modifiedTime` with Google's clock and nothing in a file can really be later than
its upload, so the reading device corrects such times (`WatchProgressMergePolicy.correctedRemoteTime`):
a time after the upload is moved back by how far the file's own `writtenAt` is ahead of the upload
time, and never past the upload time. Times at or before the upload are left alone, because a file
also carries times that came from other devices' clocks. Stale files are aged against the newest file
in the folder, not the local clock, so a wrong date cannot delete the other devices' files.

### 3.4 Shared pieces extracted first (no behaviour change)

- **Drive access** (data). *As built:* instead of moving the token and retry code out,
  `GoogleDriveBackupSyncManager` also implements a small `DriveAppDataAccess` interface
  (`DriveAppData.kt`): `withSession { list / download / upload / delete }` under the same mutex and
  auth retry as backups. The block can run twice after a token refresh, so it does Drive I/O only.
  `listRemoteBackups` now also filters by name on the client, so a progress file can never appear
  as a backup or be trimmed.
- **`PortableHistoryResolver`** (data). *As built:* the remote-id branch of
  `resolvePortableHistoryIdentity` moved out of `BackupManagerImpl`, which now delegates to it; the
  legacy row-id branch stays. `providerSyncKey` (`ProviderSyncKey.kt`) hashes the same fields as
  the backup's provider reference.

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
- *As built (review fix):* Xtream, Stalker and Jellyfin store a series' episodes only once the series
  was opened on the device, so an episode watched elsewhere matched nothing. The pull now applies
  everything that matched first, then loads the episode lists of the unmatched series through
  `SeriesRepository.getSeriesDetails` (newest progress first, at most 10 series per pull, 15 s each,
  each series at most once per 6 h) and resolves those entries again.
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

*As built (review fix):* a removal received from another device never replaces a newer record of the
same title, and a removal of a title that is not in this device's catalog is still recorded (there is
no row to delete). Both cases could otherwise let an older copy from a third device bring the title back.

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

*As built (review fix):* nothing is queued while signed out of Drive or with the switch off, and the
6-hour catch-up is scheduled only while sync is in use, so installs that never use Drive run no sync
jobs. The marker of an applied file also includes the providers' local ids, so a provider that was
deleted and added again (new id, empty history) makes the next pull read every file again.

### 3.8 Auth failures

`withAuthRetry` already turns a revoked or expired grant into `DriveAuthState.NeedsConsent`. The
background workers then stop quietly (`Result.success()`, no retry loop) and the Settings section
shows the existing "sign in again" state. No notification.

### 3.9 Settings

In the existing Google Drive section (`SettingsBackupAboutSections.kt`), visible only when signed in:

- Switch **"Sync watch progress"**, subtitle "Continue on another device signed in to the same Google account." On by default (decision D2).
- Line **"Last synced: %1$s"**, or the existing "Never synced yet".
- A **Beta** badge after the switch title (user request, 2026-12-18): the existing `KindPill`, given a 14sp text style for TV (AGENTS.md rule 20; its default label style is 11sp).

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
  A clock that runs ahead is corrected on the reading devices (section 3.3); the device with the
  wrong clock itself still prefers its own rows until its clock is fixed.
- **Titles that left the provider.** An entry that matches nothing locally keeps its file unread, so
  that file is downloaded again on each pull (a few kilobytes) until the other device's history drops it.
- **Consent screen in Testing** limits sign-in to listed test users and can expire grants after
  about 7 days; switch it to In production before release.
- **Restoring an old full backup** writes its history rows with their old timestamps; the next
  pull brings newer remote progress back, so nothing is lost, but the restoring device may show
  older positions for a minute.

## 10. Phase 2: provider offers

Added 2026-12-18 at the user's request. Built after phase 1 is merged; it reuses phase 1's device
id, Drive client, provider hash, triggers and Settings section.

### 10.1 Goal

When a device is missing a provider that another device on the same Google account has, it is
**offered**, never added silently:

- **Prompt.** After a pull finds providers this device has not been asked about yet, a dialog
  lists them with checkboxes; "Add selected" adds the chosen ones through the normal add-provider
  path (login check, first catalogue sync). "Not now" closes it, and those providers are not
  prompted for again.
- **Page.** Settings > Google Drive > **Providers on other devices** always lists every provider
  that another device has and this one does not, including ones skipped in the prompt, so they can
  be added at any time. New providers appear there as other devices add them.
- **Login changes.** If a provider exists on both devices but its login was changed on another
  device, the page (and the prompt) offers **Update login**.
- **Deletion stays local** (decided 2026-12-18, section 10.7).

### 10.2 What exists today (findings)

| Need | Today |
|---|---|
| Adding a provider from a full config | `ProviderRepository.setupProvider(ProviderSetupRequest.Configured(name, configuration))` (`domain/.../repository/ProviderRepository.kt:19-26`, `:106`). This is the validated path the add-provider screen uses: login check, save, first sync. |
| Provider list | `ProviderRepository.getProviders(): Flow<List<Provider>>` (`:76`). |
| Credentials | `getAllProviderCredentials()` and `updateProviderPassword(serverUrl, username, password)` (`:84-103`) already serve the Drive backup; decryption stays inside `:data`. |
| Restore applies logins after import | `SettingsDriveBackupActions.kt:399-406`. |
| Config storage | The typed `ProviderConfiguration` is stored as JSON in `provider_configs.encrypted_config_json`; only secret fields are encrypted (see `docs/provider-content-sections-plan.md`, section 2). If that branch is merged first, its `disabledContentSections` travels with the config automatically. |
| Other add paths to reuse or exclude | QR pairing (`ProviderQrPairingManager.addProviderFromForm`, `:430`); managed playlists (`ManagedPlaylistRepositoryImpl`, plugins). |

### 10.3 Published file

Each device writes `streamvault_providers_<deviceId>.json` next to its progress file:

```json
{
  "format": "streamvault-providers-v1",
  "deviceId": "6f1c…",
  "deviceName": "Living room TV",
  "writtenAt": 1766050000000,
  "providers": [
    {
      "identity": "sha256:9b2e…",
      "name": "MyIPTV",
      "type": "XTREAM",
      "configuration": { "…full typed ProviderConfiguration, secrets included…" },
      "loginFingerprint": "sha256:…",
      "configUpdatedAt": 1766000000000
    }
  ]
}
```

- `identity` is the same provider hash as phase 1 (type, server, username, Stalker MAC), so "is
  this provider already here?" and progress matching agree.
- `loginFingerprint` is a hash of the secret fields, so a changed password can be detected
  without comparing or logging cleartext.
- Rewritten (debounced, as in 3.7) when a provider is added, edited or deleted on this device.
- **Shared:** Xtream, Stalker, M3U by URL.
- **Not shared:** M3U from a local file (the file is not on the other device), Jellyfin (its
  session token belongs to the device that signed in; see 11), combined M3U profiles, and
  playlists managed by plugins.

### 10.4 What a device offers

`available` = providers in other devices' files whose `identity` is not on this device. The same
provider on several devices is listed once, with the newest `configUpdatedAt` used and every
device name shown ("On Living room TV, Kitchen tablet").

`loginChanged` = providers whose `identity` is on this device but whose `loginFingerprint`
differs and whose `configUpdatedAt` is newer than this device's copy. (If `Provider` has no
"config changed at" time today, add one in the provider config table with the migration from 3.6.)

A server address change changes the identity, so the other device sees it as a new provider and
keeps its old one. Accepted for phase 2; the page shows both and the user picks.

### 10.5 The prompt

- Shown after a pull (app start or return to the front) when `available` contains identities not
  in this device's local **seen** set. Never during playback, first-run or provider setup.
- One dialog: title "Providers from your other devices", a checkbox row per new provider
  (name, type, device), every row checked by default (decision P2).
- **Add selected** is the one primary CTA (AGENTS.md rule 12), **Not now** is tertiary. Initial
  focus on **Add selected** (rule 17). On a phone it is a bottom sheet.
- Either button adds every listed identity to **seen**. Nothing in the dialog deletes anything.
- If adding a provider needs the parental PIN today, the dialog asks for it first, the same way.

### 10.6 The page

Settings > Google Drive > **Providers on other devices** (only when provider sharing is on):

- **Available to add:** checkbox rows (name, type, which devices, last seen) and one primary
  **Add selected**.
- **Login changed on another device:** one row per provider with **Update login** (secondary).
  It writes the new configuration through `setupProvider(... existingProviderId = local id)` so the
  login check runs before anything is saved.
- Empty state text when there is nothing to offer.
- Stalker rows carry a note: "Uses the same MAC address as <device>. Some portals allow only one
  device at a time."

Adding runs the providers one after another with the existing setup progress UI; a failure on one
(wrong login, server down) is reported and does not stop the others. Name clashes follow the same
rule as the manual add screen.

### 10.7 Deletion (decided 2026-12-18: local only)

- Deleting a provider affects **only the device it is deleted on**. No device ever deletes a
  provider because another device did.
- The deleting device drops it from its own published file. Other devices keep their copies.
- The deleting device adds the identity to its **seen** set, so the prompt never offers it back;
  the page still lists it while another device has it, so it can be re-added deliberately.
- Once no device publishes it, it disappears from every page.
- Possible later (section 11): "Remove from all devices" at delete time, which only makes other
  devices *offer* "Removed on <device>. Remove here too?".

### 10.8 Switch and privacy

- A second switch in the Google Drive section: **"Share providers between devices"**, subtitle
  "Providers and their logins are stored in your private Google Drive app folder."
  **Off by default** (decision P1): unlike the manual backup, logins would be uploaded without a
  button press, so the user turns it on knowingly. Both devices need it on: one to publish, one to
  receive offers.
- Turning it off deletes this device's provider file from Drive at once, and stops offers.
- Signing out of Drive deletes the provider file **before** revoking the grant, while the token
  still works.
- The file has the same sensitivity as today's backup bundle (`drive.appdata`, account ACL).
  Secrets are never logged; data classes holding them redact `toString` like `ProviderCredentials`.

### 10.9 Where the code goes

| Module | New or changed |
|---|---|
| `domain` | `ProviderOffer`, `ProviderOfferSet` (available, loginChanged); `ProviderOfferPolicy` (pure: union, dedupe, seen filter, login-change rule). |
| `data` | `DriveProviderShare` (publish, read, delete own file); provider-file codec; local **seen** set and switch in device-local preferences (`DEVICE_BOUND`, never exported); "config changed at" if missing. |
| `app` | Prompt host on Home after a pull; trigger wiring in the phase 1 sync trigger. |
| `feature/settings` | Switch, "Providers on other devices" page, update-login action, strings. |
| `feature/provider` | Reuse setup progress UI for adding several providers in a row. |

### 10.10 Implementation order (continues section 5)

11. `ProviderOfferPolicy` with unit tests.
12. Provider file codec and `DriveProviderShare` (publish on change, read, delete on switch-off and
    sign-out).
13. "Config changed at" on providers, if missing, with migration.
14. Settings switch and the "Providers on other devices" page, including Update login.
15. The prompt on Home, with the seen set.
16. Strings in all 38 locales (about 15 to 20 keys), docs, changelog.
17. Emulator validation (10.12).

### 10.11 Unit tests

- Offer policy: union across devices; dedupe by identity; newest config wins; seen filter only
  affects the prompt, not the page; providers present locally are not offered; login-change rule
  needs both a different fingerprint and a newer time.
- Codec: round trip; local-file M3U, Jellyfin, combined and managed playlists never written;
  secrets present only inside `configuration`; nothing secret in logs or `toString`.
- Switch off and sign-out delete the file; sign-out deletes before revoking.
- Adding: sequential, one failure does not stop the rest; uses `setupProvider` so the login check runs.
- Deletion: deleting locally never triggers a remote change; deleted identity goes to seen.
- Backup: the switch and the seen set are not exported or imported.

### 10.12 Emulator validation

Same two AVDs as section 7.

1. A has providers X and Y, B has none, sharing on for both: B prompts with X and Y checked;
   add only X; X logs in and syncs; Y stays on B's page.
2. Add provider Z on A: B's page lists Z after B returns to the front; the prompt offers Z only.
3. Change X's password on A: B shows **Update login**; after it, B plays again.
4. Delete X on B: A keeps X; B's page lists X as available; no prompt for X on B.
5. Delete X on A as well: X disappears from B's page.
6. Turn sharing off on A: A's provider file is gone from Drive (log line), B's page drops A's
   providers.
7. A Stalker provider shows the MAC note.
8. Screenshots of the prompt and the page in `classic_blue`, `light`, `amoled_black`, default and
   with focus on each control; TV and phone; one RTL locale (AGENTS.md rules 21 and 22). Contrast
   ratios reported for any new text/surface pair (rule 23).

### 10.13 Phase 2 decisions

| # | Question | Proposed default |
|---|---|---|
| P1 | "Share providers between devices" on by default? | Off; the user turns it on. |
| P2 | Prompt rows checked by default? | Yes, all checked. |
| P3 | Deletion | **Decided 2026-12-18:** local only, never remote. |
| P4 | Jellyfin | Not shared in phase 2 (device-bound session token). |
| P5 | Offer login updates? | Yes, as an explicit **Update login** action. |

## 11. Later (not in this branch)

- **Stremio progress.** `StremioPlaybackHistory` already has a stable `contentKey` and a
  `dismissedAtMs` tombstone, so it needs no resolver; it can be added as a second list in the same
  file.
- **Trakt playback positions.** The player already scrobbles pause and stop positions to Trakt,
  but `TraktHistorySyncService` only imports watched history. Reading Trakt's `sync/playback`
  would give cross-device resume to Trakt users, including on Fire TV, for titles with TMDB or
  IMDb ids.
- **Favourites, custom groups, hidden and protected items.** Same shape as watch progress
  (portable references plus tombstones).
- **Jellyfin offers.** Offer the server address only and open the Jellyfin sign-in form prefilled,
  since its session token cannot be copied.
- **"Remove from all devices"** at provider deletion, which only makes the other devices offer
  the removal.
