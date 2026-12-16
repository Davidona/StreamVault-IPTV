# Per-provider content sections: plan

Date: 2026-12-14
Status: Plan only. Nothing implemented.
Branch: `plan/provider-content-sections` (cut from `UI-prs` at `1d49700d4`)
Line references were taken at `a7de3ccf4`/`1d49700d4` and will drift; search for the named symbol if a line moved.

## 1. Goal

A user can choose, per provider, which content the app downloads: **Live TV, Movies,
Series, Guide (EPG)**. The choice is made when the provider is added and can be changed
later by editing the provider. A disabled section is never fetched by any path: first
sync, "Sync now", per-section sync, scheduled sync, background index workers, startup
reconciliation, on-demand browsing, or guide workers. It is also hidden from the rest of
the app for that provider.

**Scope: Xtream and Stalker only** (decision of 2026-12-15). M3U and Jellyfin have no
switches: every section they support stays on, whatever `disabledContentSections` holds
(`ProviderContentPolicy.sectionsSwitchable` is false for them), and their sync, guide,
purge and validation behaviour stays exactly as before this branch. In particular the M3U
guide is not gated by the policy (`guideEnabled` is always true for M3U), so its own guide
rules, including `GuideSourcePolicy.DISABLED` and the `SKIP` sync mode, apply as they did.

The same change removes the overlapping and stale options found on the add-provider
screen (section 3).

## 2. What exists today (findings)

| Need | Today |
|---|---|
| Disable Live/Movies/Series on add or edit | Not possible. `XtreamConfig` / `StalkerConfig` (`domain/.../model/ProviderConfiguration.kt`) have no section flags. Xtream full sync always runs Live, always commits Movie and Series category shells and queues their index jobs, and always queues a guide refresh (`XtreamCatalogSyncExecutor.syncFull`, `:72`, live `:111-346`, movie `:357-396`, series `:407-446`, EPG `:482-495`). Stalker full sync is the same (`StalkerCatalogSyncExecutor.syncFull`, `:96`, `:170-354`), and bootstrap resume always warms VOD heads and schedules indexing (`SyncManager.resumeStalkerBootstrap`, `:1310-1346`). |
| Per-section switches | Exist only as **automatic sync** settings in DataStore (`AutomaticSyncSettings.live/movies/series/epg`, `domain/.../sync/AutomaticSync.kt:9-36`; UI `SettingsAutomaticSync.kt:250-281`). Only `AutomaticSyncRunner`, and the index workers when they run automatically, read them. "Sync now" uses default settings (`SettingsProviderSyncDialogs.kt:28-31`), and onboarding, recovery and on-demand paths ignore them. |
| Disable EPG | Two overlapping controls. `ProviderEpgSyncMode.SKIP` stops only the provider's own guide; external XMLTV still refreshes (`ProviderEpgSyncExecutor.fetchesProviderGuide`, `:645`). `GuideSourcePolicy.DISABLED` stops everything. |
| Guide-work planning | Bug: `ProviderRefreshPlanner.guideWorkAvailable` (`AutomaticSync.kt:56-58`) returns `true` for `BACKGROUND + DISABLED`, so EPG is planned and offered in "Sync now" for a provider whose guide is disabled. |

Persistence facts that shape the design:

- The typed config is stored as Gson JSON in `provider_configs.encrypted_config_json`. Only
  the secret fields are encrypted, so the JSON is readable. Two values are also copied into
  their own columns: `guide_source_policy` and `channel_logo_source_policy`. Many channel
  queries in `Daos.kt` read the `guide_source_policy` column.
- Gson builds the config classes without running Kotlin initializers
  (`ProviderConfigurationMigrationCompat.kt:42-45`). **A missing Boolean key decodes as
  `false`**, so a new "enabled" Boolean would turn every section off for existing
  providers. New fields must be nullable, with `null` meaning "all on".
- Every write goes through `LegacyProvider`: setup, edit staging, revisions, recovery and
  backup restore. A new field must be added to `LegacyProvider` (`domain/.../model/Provider.kt:9`),
  to `LegacyProvider.toTypedConfiguration()` (`LegacyProviderSnapshotMapper.kt:23-78`) and to
  `ProviderConfiguration.toLegacyProvider()` (`ProviderConfigRevisionCodec.kt:106-184`).
  If any of these is missed, the field is silently dropped.
- Room is at v103 (`StreamVaultDatabase.kt:15`) and the backup format at v19
  (`BackupManagerImpl.kt:8069`). Backups export the typed config through Gson, so new
  fields go into backups automatically.

## 3. Redundant or stale advanced settings (to fix in Phase 1 / 5)

1. **EPG sync mode "Skip" overlaps Guide source.** Skip + Auto behaves like External only;
   Skip + Provider only behaves like Disabled. Fixed in Phase 5.
2. **The check that opens Advanced on edit uses stale defaults**
   (`ProviderSetupAdvancedOptions.kt:160-174`):
   - It assumes the Xtream/M3U EPG default is `UPFRONT`; the real default is `BACKGROUND`
     everywhere (`ProviderSetupViewModel.kt:1411-1416`).
   - It assumes the Stalker catalog default is `ON_DEMAND`; new providers get
     `BACKGROUND_INDEX` (`ProviderSetupViewModel.kt:1402`, `ValidateAndAddProvider.kt:86`).
   - It treats M3U VOD classification **off** as non-default, but off is the default.

   The result is that Advanced opens on almost every edit.
3. **Stalker "MAG type" is ignored** whenever a named Model is chosen
   (`OkHttpStalkerApiService.kt:4562-4564`), yet it is always shown.
4. **The Stalker protocol picker is vestigial.** Ministra API v3 is filtered out of the UI
   (`ProviderSetupStalkerCompatibilitySelector.kt:45`), rejected on save
   (`ProviderRepositoryImpl.kt:1086-1087`), never used by AUTO discovery
   (`StalkerCompatibilityRegistry.classicAutomaticOrder`, `:144-150`), and
   `MinistraApiV3Provider` / `MinistraApiV3Client` are never constructed. Only Auto and
   Classic MAG remain, and the Model picker already covers that choice.
5. **`xtreamFastSyncEnabled` / `fastSyncEnabled` / `movieFastSyncOverride` do nothing.**
   They are stored and passed through about 40 call sites, but no sync code reads them;
   `SyncManagerTest` even asserts the value is ignored. The defaults disagree: `true` in the
   config and the Welcome screen, `false` in the setup VM and the repository. The DB column
   was dropped in 73→74, so only the JSON key `fastSyncEnabled` remains.
6. **The Advanced header helper text is out of date.** `setup_advanced_options_helper` says
   "Control how guide data is fetched during provider setup and refresh", but Advanced now
   also holds sign-in mode, device identity, compatibility, proxy and request rules.
   Reword it in Phase 1a, in every locale.

## 4. Decisions

| # | Decision | Reason |
|---|---|---|
| D1 | One field per provider config: `disabledContentSections: Set<ProviderContentSection>? = null`, where `ProviderContentSection { LIVE, MOVIES, SERIES }`. `null` or empty means everything is on. | This is the nullable, null-means-all-on form section 2 requires. It needs no Room column because nothing filters by it in SQL. |
| D2 | **Guide on/off is stored as `guideSourcePolicy != DISABLED`.** There is no separate guide flag. | `DISABLED` is already enforced across EPG resolution, sync and on-demand guide, and it is already copied into the column the DAO queries read. A second flag would duplicate it. |
| D3 | `ProviderEpgSyncMode.SKIP` is retired **for Xtream and Stalker only**. Their old values are converted when read (D4) and the setup UI for them offers only Upfront / Background. **M3U keeps Skip**: the enum constant, the SKIP code paths and the M3U setup option stay as they were, and M3U values are never converted. The constant is not deprecated; its KDoc says it is only used by M3U. | M3U is outside the switches (scope, section 1). Gson would decode a stored `"SKIP"` as `null` if the constant were removed. |
| D4 | SKIP conversion, **Xtream and Stalker only**: SKIP + AUTO → EXTERNAL_ONLY; SKIP + PROVIDER_ONLY → DISABLED; SKIP + EXTERNAL_ONLY → EXTERNAL_ONLY; SKIP + DISABLED → DISABLED. The mode becomes BACKGROUND in every case. M3U (and Jellyfin) rows, configs and backup entries are left exactly as stored. | Each existing Xtream and Stalker provider keeps exactly the guide behaviour it has today. |
| D5 | Guide needs Live: the guide is on only when `LIVE` is on and the policy is not `DISABLED`. The stored policy is kept when Live is turned off, so turning Live back on restores the user's guide choice. | Without channels there is nothing to show a guide for. |
| D6 | Turning a section off on an existing provider **deletes that section's catalogue data** after a confirmation (user agreed, 2026-12-14). **Favorites, watch history, resume points and channel preferences are kept.** | These already survive missing catalogue rows (`remote_content_id`, `catalog_missing_since`, migration 94→95). `UserContentBinder` re-attaches them when the section is turned back on and re-synced. |
| D7 | Turning a section on syncs that section straight away, as part of the normal edit save. Edit already runs `syncWithProviderOverride(force = true)` (`ProviderRepositoryImpl.kt:1568`), and with the gate in place that sync picks up the newly enabled section. | |
| D8 | At least one of Live / Movies / Series must stay on. Validated in the domain use case and in the UI. | |
| D9 | `UNIFIED_VOD` providers (one VOD catalogue) show a single **"Movies & series"** switch. It writes both `MOVIES` and `SERIES`, and the VOD catalogue is fetched when either is on. The catalogue layout is unknown when the provider is first added, so all three switches are shown then. | |
| D10 | The automatic sync section switches stay but mean "refresh automatically". They only appear for sections that are on, and the planner combines both sets (the provider setting always wins). | This keeps the "available but refreshed only when I ask" case. |
| D11 | Settings → EPG keeps the per-provider Guide source chips (they write the same field) but loses the "Disabled" chip. When the guide is off, it shows "Guide is off for this provider" and an "Edit provider" action instead. | One way to turn the guide off; nothing to keep in sync. |
| D12 | No backup-format version bump. New fields are exported automatically. Older app versions ignore the unknown key, which leaves every section on there, and older backups are converted on decode (D4). | Bumping the version would make older apps reject backups for no gain. |

## 5. Domain model

New file `domain/.../model/ProviderContentPolicy.kt`:

```kotlin
enum class ProviderContentSection { LIVE, MOVIES, SERIES }

/** Effective per-provider content switches. Single source of truth for every gate. */
data class ProviderContentPolicy(
    val type: ProviderType,
    val catalogLayout: CatalogLayout,
    val disabled: Set<ProviderContentSection>,
    val guideSourcePolicy: GuideSourcePolicy,
) {
    fun supports(section: ProviderContentSection): Boolean      // JELLYFIN: no LIVE; M3U: no SERIES
    val liveEnabled: Boolean                                     // supports(LIVE) && LIVE !in disabled
    val moviesEnabled: Boolean
    val seriesEnabled: Boolean                                   // false for UNIFIED_VOD (see vodEnabled)
    val vodEnabled: Boolean                                      // UNIFIED_VOD: MOVIES || SERIES enabled
    val guideEnabled: Boolean                                    // liveEnabled && policy != DISABLED && type != JELLYFIN
    fun allows(section: RefreshSection): Boolean
    fun allows(contentType: ContentType): Boolean                // LIVE / MOVIE / SERIES
}

fun ProviderConfiguration.contentPolicy(layout: CatalogLayout): ProviderContentPolicy
fun LegacyProvider.contentPolicy(): ProviderContentPolicy
```

Add `disabledContentSections` to `XtreamConfig`, `StalkerConfig`, `M3uConfig` and
`JellyfinConfig`, and to `LegacyProvider`, together with both mappers (section 2). Keep
`CURRENT_SCHEMA_VERSION = 1`; the field is additive and nullable.

`ProviderRefreshPlanner`:
- `plan(...)` takes a `ProviderContentPolicy` in place of `epgAvailable` and `unifiedVod`.
  Its result is the planner's existing per-type rules, combined with the policy (D10) and
  the automatic sync settings.
- `guideWorkAvailable` becomes `policy.guideEnabled`, which fixes the BACKGROUND + DISABLED bug.

## 6. Phases and commits

Each phase is one or more commits and keeps the build and tests green. Strings ship in the
same commit as the UI that uses them, translated into all 37 non-English locales
(AGENTS.md localization rule).

### Phase 1: cleanups (independent, low risk)

**1a. One shared set of setup defaults**
- Add `ProviderSetupDefaults` to feature/provider/setup. It holds the epg mode
  (`BACKGROUND`), Stalker catalog mode (`BACKGROUND_INDEX`), load order, Xtream live mode,
  guide/logo policies and M3U VOD classification (`false`).
- Use it for the `ProviderSetupState` defaults, `defaultEpgSyncModeFor`, and the
  auto-open check in `AdvancedProviderOptionsSection` (`:160-204`).
- Tests: `ProviderSetupViewModelTest`, plus a new unit test for the auto-open predicate.
  Pull the predicate out into a pure function so it can be tested.

**1b. Hide MAG type behind Auto / Custom**
- Show the MAG type field (`ProviderSetupAdvancedOptions.kt:555-559`) only when the Model
  is `AUTO` or `CUSTOM`.
- Keep any stored value; never clear it.
- Pass the selected profile id into `ProviderAdvancedOptions`.

**1c. Remove the Stalker protocol picker**
- Delete the protocol button and list from `StalkerCompatibilitySelector` (`:38-58`), the
  unreachable `MINISTRA_API_V3` family branch (`:73-77`) and `label()` (`:120-127`).
- The model list always uses `CLASSIC_MAG`.
- Remove `updateStalkerProtocolPreference` and the setup state field. Stop sending a
  preference from setup, so commands use `AUTO`. Leave the existing coercion on load in place.
- Strings to delete in every locale: `setup_stalker_protocol_auto`,
  `setup_stalker_protocol_classic_mag`, `setup_stalker_protocol_ministra`
  (provider_advanced_strings.xml), `setup_stalker_protocol_label` (strings.xml).
- The domain enum and the save-time rejection stay, because old data may contain the value.
- Optional, separate commit, pending decision Q3: delete `MinistraApiV3Provider` and
  `MinistraApiV3Client`.

**1d. Remove fast sync**
- Remove `fastSyncEnabled` / `xtreamFastSyncEnabled` / `movieFastSyncOverride` from:
  - the models: `ProviderConfiguration.kt:21`, `Provider.kt:69`
  - the commands: `ValidateAndAddProvider.kt:43`
  - `SyncProvider.kt:15,47`
  - `ProviderRepository.kt:114`
  - the ports: `ProviderSyncPorts.kt`
  - the `SyncManager` overloads: `:1235-1303`, `:1371`, `:1422`, `:1612-1616`, `:1654-1699`
  - `ProviderRepositoryImpl`
  - the mappers
  - `SettingsProviderActions.kt:387`, `ProviderSetupViewModel.kt:702`, `WelcomeScreen.kt:145`
- Gson ignores the stale JSON key in stored configs and in old backups. Keep
  `backup_v1_2_6.json` and the androidTest SQL fixtures for old schemas unchanged; they
  describe historical data.
- Delete the `sync_xtream_ignores_legacy_fast_sync...` test, which no longer applies, and
  update the other tests that pass the parameter. They are listed in the research notes
  (sync-paths report §7).
- Add `BackupManagerImplTest`: a backup containing `"fastSyncEnabled": true` still restores.

### Phase 2: model and persistence (no behaviour change)

- Add `ProviderContentSection`, `ProviderContentPolicy` and the `disabledContentSections`
  field (section 5), and wire it through `LegacyProvider`, both mappers and
  `ProviderConfigRevisionCodec`.
- Add `disabledContentSections` to `XtreamProviderSetupCommand`,
  `StalkerProviderSetupCommand`, `M3uProviderSetupCommand` and `JellyfinProviderSetupCommand`
  (`ValidateAndAddProvider.kt:36-104`). Build the configs from them (`:230-241`, `:293-316`,
  `:341-377`, `:443-474`).
- When `addM3u` turns into Xtream or Stalker, the sections carry over.
- Validation: the use case rejects a config with no supported section enabled, using a new
  `ProviderInputIssue` (D8) with a localized message in `ProviderInputMessages`.
- Tests:
  - Round-trip `LegacyProvider` ↔ typed config ↔ JSON ↔ revision envelope.
  - **JSON without the key decodes to "everything on"** (the Gson trap from section 2).
  - Backup export/import round-trip keeps the sections.
  - Use-case validation.
  - `ProviderContentPolicy` truth table across type × layout × disabled × guide policy.

### Phase 3: enforcement gate (no UI yet; tests set the field directly)

Add a data-layer helper `ProviderSectionGate` that resolves the current
`ProviderContentPolicy` from the provider snapshot. Use it at every entry point. Disabled
work is skipped silently: it produces a skipped outcome with no warnings, never an error, and
never records an attempt or failure in sync metadata.

| Path | Where | Change |
|---|---|---|
| Full sync | `XtreamCatalogSyncExecutor.syncFull` (`:72`) | Skip the live block and its LIVE index continuation when Live is off. Do not start the Xtream live-onboarding state machine (`trackInitialLiveOnboarding`) when Live is off. Skip the movie shell and the MOVIE continuation, and the series shell and the SERIES continuation, when those are off. Queue the REFRESH_GUIDE continuation (`:482-495`) only when the guide is on. |
| | `StalkerCatalogSyncExecutor.syncFull` (`:96`) | Same split for live (`:170-202`), movies (`:205-263`), series (`:265-308`), `prepareVodCatalog` (`:322`, only if `vodEnabled`), the index continuations (`:325-340`), and the guide / bootstrap continuations (`:341-354`). |
| | `SyncManager.syncProviderInternal` (`:1368`) | Resolve the policy once and pass it in `FullProviderSyncRequest`. Skip UPFRONT EPG when the guide is off. |
| Bootstrap / resume | `SyncManager.resumeStalkerBootstrap` (`:1310`) | Live step only if Live is on. `warmStalkerCategoryHeads` (`:1349`) only for enabled VOD sections. `scheduleStalkerIndexSync` only if any VOD section is on. `scheduleBackgroundEpgSync` only if the guide is on. |
| | `resumePrimaryCatalog` (`:1307`), `ProviderSyncWorker.runProviderWork` (`:315`) | Inherit the gate through `syncProviderInternal`. Check that the "has committed catalog" and activation checks treat a Live-off provider with VOD as complete (`hasCommittedCatalog`, `:131`; `ProviderActivationGuard.kt:10-32`). |
| Section sync | `SyncManager.executeSection` (`:1651`), used by `syncSection`, `retrySection` and `refreshScheduledSection` | Return early with skipped if the section is off. EPG goes through `syncGuide`, which is gated too. |
| Guide | `SyncManager.syncEpg` (`:1057`), `SyncCoordinator.syncGuide` (`:28`), `BackgroundEpgSyncWorker.runEpgWork` (`:72`) | Return skipped when the guide is off. |
| | `ProviderEpgSyncExecutor` | Delete the SKIP branches (`:593`, `:646`). `fetchesProviderGuide` becomes a policy check only. |
| | `ProviderRepositoryImpl.allowsOnDemandGuide` (`:2561`) | Use `guideEnabled`, which covers Live off as well. |
| | `maybeScheduleBackgroundEpgSync` (`:2511`) | Gate on `guideEnabled`. |
| Continuations | `ProviderContinuationScheduler.schedule` (`:10`) | Drop INDEX_CATALOG continuations for disabled sections, and REFRESH_GUIDE when the guide is off. This is the backstop if an executor misses a case. |
| Index workers | `SyncManager.processQueuedXtreamIndexJobs` (`:1820`) | Skip jobs for disabled sections and mark them `DISABLED` (a new state) so they are not retried. |
| | `processQueuedStalkerIndexJobs` (`:1917`), `StalkerIndexContinuationCoordinator.chooseNextSection` (`:40`), `sectionState` (`:135`) | Never choose a disabled section. |
| | `StalkerIndexContinuationCoordinator.reconcileAtStartup` (`:105`), `scheduleEpgIfCatalogIdle` (`:94`) | Cancel or skip work for disabled sections or a disabled guide. Delete the SKIP check (`:128`). |
| | `SyncManager.rebuildIndex` (`:1507`) | Only rebuild enabled sections. |
| Automatic sync | `AutomaticSyncRunner.check` (`:99`), `ProviderRefreshPlanner.plan` | Planner takes the policy (section 5). Gate the Xtream live backfill (`:129-135`) and the M3U playlist refresh (`:172`). Remove the Jellyfin→SKIP mapping (`:107-112`); the policy already says Jellyfin has no guide. |
| On-demand VOD | `MovieRepositoryImpl.getCategoryPreviewRows` (`:260`), `browseMovies` (`:483`), `requestCategoryHydration` (`:535-560`), `ensureXtreamCategoryLoaded` (`:1815`), `hydrateStalkerMovieCategoryToCount` (`:1951`), `getMovieDetails` (`:631`) | No network work when Movies (or VOD) is off. Return what is already stored, which is empty after the purge. |
| | `SeriesRepositoryImpl` (`:237`, `:413`, `:465`, `:565`), `VodRepositoryImpl` (`:139-152`) | Same, for Series and unified VOD. |
| | `SyncManager.hydrate*VodCategory` (`:784-807`), `prioritizeXtreamIndexCategory` (`:1021`), `prioritizeStalkerIndexCategory` (`:1047`), `noteStalkerPlaybackStopped` (`:1016`) | Gate at the SyncManager level as well. Some of these are reached from more than one repository. |
| | `ProviderRepositoryImpl.buildStalkerSearchIndexOnce` (`:264`) | Only enabled VOD sections. |
| Settings | `SettingsOperationsImpl.syncProvider`, `syncProviderSection`, `retryProviderSection` (`:51`, `:62`, `:74`) | Go through the gated SyncManager paths; nothing extra needed. Add tests anyway. |
| Plugins | `StreamVaultPluginManager` (`:785-807`) | `refreshProviderData` is gated through SyncManager. No change; covered by a test. |

**Tests** (data module, new `ProviderSectionGateMatrixTest` plus additions to existing
suites):
- For each provider type and each section turned off, run every entry point in the table
  against fake APIs and assert that **no request** is made for that section and no
  continuation, index job or worker is scheduled for it.
- Extend `SyncManagerTest`, `AutomaticSyncPlanningEdgeCasesTest` (update `:57` for the
  planner change), the Stalker index coordinator tests, and `MovieRepositoryImplTest` /
  `SeriesRepositoryImplTest` hydration tests.

### Phase 4: delete a section's data when it is turned off

Add `ProviderSectionDataPurger` (data). Delete in chunks with `deleteInChunks`, in the
style of `deleteProviderToCompletion` (`ProviderRepositoryImpl.kt:384-518`):

| Section | Delete | Reset |
|---|---|---|
| LIVE | channels (`ChannelDao.deleteByProviderChunk`; memberships cascade); LIVE categories (`CategoryDao.deleteByProviderAndType`); programs (`ProgramDao.deleteByProviderChunk`); `ChannelEpgMappingDao.deleteByProvider`; LIVE rows in `xtream_content_index`; LIVE index job; `StalkerLiveCategoryRetryDao.deleteForProvider`; `XtreamLiveOnboardingDao.delete`; channel staging; `ChannelPreferenceDao.deleteByProvider` | `last_live_*`, `live_count`, `last_epg_*`, `epg_count` |
| MOVIES | movies (chunked); MOVIE categories; `MovieCategoryHydrationDao`; MOVIE index rows and job; `VodGroupIndexDao.deleteMembers(MOVIE)`; movie staging. If `UNIFIED_VOD` and Series is also off: `VodCategoryHydrationDao`, `VodCatalogEntryDao` | `last_movie_*`, `movie_count`, `movie_catalog_stale` |
| SERIES | series (chunked; episodes cascade); SERIES categories; `SeriesCategoryHydrationDao`; SERIES index rows and job; `VodGroupIndexDao.deleteMembers(SERIES)`; series staging | `last_series_*`, `series_count` |
| Guide only | programs; `ChannelEpgMappingDao.deleteByProvider` | `last_epg_*`, `epg_count`. External EPG source **assignments** (`provider_epg_sources`) are kept, because they are user configuration. |

Kept in every case (D6): favorites, virtual groups, playback history, resume points,
search history.

Order of operations on an edit save (`promoteProviderEdit`, `ProviderRepositoryImpl.kt:1706`):
1. Commit the new config. The gate is now closed, so no worker can start new work for the
   section.
2. Cancel unique work for the section: the Xtream/Stalker index work, and the background
   EPG work if the guide is off. Mark its index jobs `DISABLED`. Precedent:
   `updateProvider` already calls `stalkerIndexJobDao.disableForProvider` and
   `cancelStalkerIndexSync` when a Stalker provider switches to `ON_DEMAND`
   (`ProviderRepositoryImpl.kt:251-256`).
3. Purge.
4. Run the edit sync, which syncs any newly enabled sections (D7).

Edits that change only sections must not force a credential re-validation round trip.
Check the edit path: if credentials and endpoints are unchanged, skip the login and go
straight to commit → purge → section sync.

`SyncManager.onProviderDeleted`-style cache invalidation is limited to the section (VOD
category caches, Stalker category caches).

**Tests:** for each section, purge on a seeded DB; other sections, favorites and history are
untouched; turning a section off and on restores favorites through `UserContentBinder`; a
worker started before the commit cannot write rows after the purge. This race test uses the
gate check inside the catalog write transaction (`SyncCatalogStore`).

**As built (commit after `1f0106db5`):**
- `ProviderSectionDataPurger` + `sectionsTurnedOff(old, new)` + `ProviderSectionTransitions.apply`.
  Hooked into `updateProvider`, the edit flow and config-revision recovery. On the edit flow
  the new config commits inside the first catalogue transaction of the edit sync, so the purge
  runs after the edit sync (only when the revision is COMMITTED), not before it.
- Guide-only purge keeps manual channel-to-guide mappings; channel preferences are kept (D6).
- Catalogue commits in `SyncCatalogStore` re-check the section policy, so a sync that started
  before the change cannot write the section back. During an edit sync the candidate policy
  is used.
- Credential re-validation is still done on a sections-only edit: every type's login feeds
  account runtime (max connections, expiry, layout), so skipping it is not a small change.

**Follow-ups found while building Phase 4:**
1. On-demand VOD hydration page commits (`VodCategoryHydrationCoordinator`,
   `upsertCategoryPage` in the Movie/Series/Vod repositories, SyncManager VOD hydration) are
   gated at entry only, so a page already in flight can still write after a purge.
2. A crash between the config commit and the purge leaves stale rows. Add a startup
   reconcile: for each provider, purge sections that are off but still have rows.
3. Backup restore onto an existing provider writes configs without going through
   `ProviderSectionTransitions`, so it does not purge. The reconcile in 2 would cover it.
4. An in-flight worker can still write `sync_metadata` counts after a purge.
5. An edit that changes the catalogue layout (unified vs split) and the sections at once is
   not handled specially.
6. Optional: skip the login on a sections-only edit by reusing the stored account runtime
   when every non-section field is unchanged.

### Phase 5: retire EPG "Skip" for Xtream and Stalker, and merge Guide on/off (D2-D5)

**Scope note (2026-12-15):** everything below applies to Xtream and Stalker only. M3U keeps
Skip: the migration selects only `XTREAM_CODES` and `STALKER_PORTAL` rows,
`normalizeLegacyEpgSkip()` returns M3U configs and M3U legacy providers unchanged, the SKIP
code branches are not removed, `RoomEnumConverters` is not changed, and `SKIP` is not
deprecated.

- **Room migration v103 → v104** (`FeatureMigrationsV103To104.kt`, registered in
  `StreamVaultDatabaseMigrationRegistry`; follow the JSONObject approach used by
  `backfillTypedProviderSnapshots` in `FeatureMigrationsV49To75.kt`):
  - For each `provider_configs` row whose JSON has `epgSyncMode = "SKIP"`, rewrite
    `epgSyncMode` and `guideSourcePolicy` as in D4.
  - Update the `guide_source_policy` column in the same row.
  - Do not change `configuration_generation`. Behaviour is unchanged, so no sync should be
    triggered.
  - Export `104.json`. Add a `MigrationTestHelper` test for the hop, a populated
    multi-hop test, and `PRAGMA foreign_key_check`. Update
    `docs/DATABASE_MIGRATION_INVARIANTS.md` ("Current schema: v104" plus a bullet).
- **Convert on read**, as a safety net for anything the migration cannot reach: pending
  `provider_config_revisions`, old backups, and plugin input. A single
  `normalizeLegacyEpgSkip()` is applied in `decodeProviderConfigurationCompat`,
  `ProviderConfigRevisionCodec.decode` and backup snapshot import
  (`withLegacyProviderProjection`, `BackupManagerImpl.kt:4316`).
  `RoomEnumConverters` aliases: `DISABLED`/`OFF` → BACKGROUND. The policy cannot be
  rewritten from a single-column converter, so any value that gets through is caught by
  the decode conversion.
- Mark `ProviderEpgSyncMode.SKIP` `@Deprecated`. Remove every behaviour branch that checks
  it (section-6 list in the research notes): `AutomaticSync.kt:57`,
  `AutomaticSyncRunner.kt:107-112`, `M3uCatalogSyncExecutor.kt:256`,
  `ProviderEpgSyncExecutor.kt:593,646`, `StalkerIndexContinuationCoordinator.kt:128`,
  `SyncManager.kt:1343`, and the comments that describe SKIP.
- **Setup UI (Xtream and Stalker only; M3U keeps the Skip option and the Disabled guide chip
  exactly as they are, since the Guide switch does not exist for M3U):**
  - EPG sync mode lists Upfront / Background only, and only while the guide is on.
  - Guide source lists Auto / Provider only / External only (no Disabled), and only while
    the guide is on.
  - The strings `setup_epg_sync_mode_skip_title`, `setup_epg_sync_mode_skip_description`,
    `setup_guide_policy_disabled_title` and `setup_guide_policy_disabled_description` stay
    because M3U still uses them. `setup_stalker_epg_sync_mode_skip_description` is deleted
    in every locale (Stalker only).
  - Reword `setup_guide_source_helper`, which currently says "or no guide at all".
- **Settings → EPG (Xtream and Stalker only; the Disabled chip stays for M3U):**
  - Hide the Disabled chip for those two types. `settings_epg_policy_disabled` stays in
    every locale's `settings_redesign.xml` because M3U still shows the chip.
  - Add the guide-off notice and an "Edit provider" action (D11).
- **Tests:**
  - Migration test with all four SKIP combinations.
  - Decode-conversion tests for JSON, revisions and backups.
  - `EpgViewModelTest:299` and `SettingsSyncActionsTest:234` still pass with DISABLED.
  - The planner no longer offers EPG for DISABLED.

### Phase 6: "Content" switches on the add/edit provider screen

**Scope:** the Content block (Live TV, Movies, Series, Guide switches) is shown for Xtream
and Stalker only. The Guide switch replaces the Skip option and the Disabled guide chip for
those two types. M3U and Jellyfin forms are unchanged: M3U still offers Skip and Disabled.

**Placement:** a "Content" block after the credential fields and before Advanced:
- `XtreamProviderForm` before `:68`, `StalkerProviderForm` before `:135`,
  `M3uProviderForm` before `:197`, `JellyfinProviderSetupForm` before `:238`.
- Phone uses the same forms through `ProviderFormPhoneBody`.

**Control:**
- One row per supported section: Live TV, Movies, Series (or "Movies & series" for
  `UNIFIED_VOD`), Guide.
- Pull a shared `ProviderSwitchRow` composable out of the existing M3U VOD-classification
  row (`ProviderSetupAdvancedOptions.kt:257-297`). Reuse it there and in the proxy row.
- Every row shows its state as text and a switch thumb, not colour alone (AGENTS rule 10).
- Guide is shown greyed out and off while Live is off (D5), with a helper line explaining why.
- Turning off the last remaining section is blocked inline: the switch does not change and
  a helper message appears (D8).

**State:**
- Since Phase 2, `ProviderSetupState.disabledContentSections` is loaded on edit and sent back
  unchanged in every setup command, so editing never resets it. The switches write that field.
- `JellyfinQuickConnectProviderSetupCommand` and `ProviderSetupRequest.JellyfinQuickConnect`
  have no sections field yet: a new quick-connect provider starts with everything on, and an
  edit keeps the stored value. Add the field there when the Jellyfin form gets its switches.
- An M3U command that turns into Xtream or Stalker carries its sections over unchanged. M3U
  shows no Series switch, so Series can only be off there if it was off before; check this
  when the form is built.
- Add `disabledContentSections` to the screen's `rememberSaveable` form state
  (`ProviderSetupScreen.kt:154-189`), to the seeding effect for edits (`:315-368`), to
  `providerFormSnapshot()` (`:305-312`), and to both unsaved-change checks (`:444-471`).
  Otherwise Back will not warn about an unsaved change.
- Guide reads and writes `guideSourcePolicy`: off → `DISABLED`; on → the last non-disabled
  policy (default `AUTO`).
- VM: add `disabledContentSections` to `ProviderSetupState` (`:1351-1409`), `loadProvider`
  (`:345`), and the command builders for Stalker (`:471-492`), Xtream (`:695-708`), M3U
  (`:801-811`) and Jellyfin (`:930-936`, `:1024`).
- The three inline login lambdas in `ProviderSetupScreen` (`:487`, `:629`, `:697`) carry the
  value. Use this change to fold them into one builder, so the field cannot be missed in one
  of the three layouts.
- QR pairing (`ProviderQrPairingManager.addProviderFromForm`, `:430`): sections default to
  all on, unless the pairing payload is extended. Out of scope; note it in the changelog.

**Confirmation when turning a section off (edit only):**
- Show a `PremiumDialog` on Save when a section that has data is being turned off.
- Text: "Turning off Movies removes 12,345 movies from this device. Favorites and watch
  history are kept." Counts come from `SyncMetadata`.
- One primary CTA ("Turn off and save") and a secondary "Cancel". Initial focus goes to
  Cancel, because the action is destructive; this follows AGENTS rule 17's intent for
  destructive dialogs. Confirm this choice in review.

**Advanced** changes from Phase 5 are wired here: the guide options are hidden while the
guide is off.

**Strings (feature/provider, en plus 37 locales):** `setup_content_title`,
`setup_content_helper`, `setup_content_live`, `setup_content_movies`,
`setup_content_series`, `setup_content_vod_combined`, `setup_content_guide`,
`setup_content_guide_needs_live`, `setup_content_last_section`, `setup_content_on`,
`setup_content_off`, `setup_content_disable_confirm_title`,
`setup_content_disable_confirm_body` (plurals for the counts), `setup_content_disable_confirm_cta`.

**Tests:**
- `ProviderSetupViewModelTest`: add, edit-restore, guide ↔ policy mapping, last-section
  guard, unsaved-change detection.
- `ProviderSetupContrastTest`: new rows in all nine themes, at rest, focused, checked and
  disabled.

**As built (2026-12-16):**
- `ProviderSetupContentSections.kt` holds the rules (rows per layout, guide <-> policy, last-section
  guard, which switches an edit turns off); `ProviderSetupContentSwitches.kt` holds the shared
  `ProviderSwitchRow` (also used by the M3U VOD and Stalker proxy rows), the Content block and
  the confirmation dialog. The block sits before Advanced in `XtreamProviderForm` and
  `StalkerProviderForm`, so the phone layout gets it too.
- State lives in the view model (`setContentSwitch`), like the other Advanced choices, so no
  `rememberSaveable` field was needed. The unsaved-change fingerprint now includes the sections
  and the guide policy.
- The five save actions are defined once for all three layouts; the Xtream and Stalker ones ask
  first when an edit turns a section off.
- The confirmation lists the sections by name, without item counts (no plurals needed). Cancel
  reuses "Keep editing" and takes the first focus.
- New M3U and Jellyfin providers always send no disabled sections; an edit sends back what is
  stored, even if the Xtream switches were used on another tab.
- For Xtream and Stalker, Advanced hides the Disabled guide source and the Skip mode, and hides
  both lists while the guide is off. `setup_stalker_epg_sync_mode_skip_description` is deleted;
  `setup_guide_source_helper` and `setup_stalker_epg_sync_mode_helper` are reworded; Xtream uses
  the new `setup_epg_sync_mode_helper_switchable` (M3U keeps the old helper that mentions Skip).
- Strings reused: `setup_sync_section_live/movies/series`, `setup_input_no_content_section`,
  `setup_discard_draft_cancel`. New: `setup_content_title`, `_helper`, `_vod_combined`, `_guide`,
  `_guide_needs_live`, `_on`, `_off`, `_disable_confirm_title`, `_disable_confirm_body`,
  `_disable_confirm_cta`, `setup_epg_sync_mode_helper_switchable` (38 folders each).

### Phase 7: Settings

- `AutomaticSyncSettingsCard` (`SettingsAutomaticSync.kt:250-281`): show a section switch
  only if `policy.allows(section)`. The history rows (`:158-179`) follow the same rule. The
  `ProviderRefreshPlanner.plan` call (`:180`) passes the policy.
- `availableSyncSelections` (`SettingsProviderSyncDialogs.kt:28-44`) passes the policy, so
  "Sync now" and the per-section buttons never offer a disabled section.
  `ProviderCustomSyncDialog` (`:97`) does the same.
- `ProviderSettingsCard`: add a one-line summary, "Content: Live TV · Movies · Guide",
  with an "Edit" action that goes to the existing edit route.
- Settings → EPG changes from Phase 5.
- Tests: `SettingsSyncActionsTest`, `SettingsLocalizationCoverageTest`, and the
  androidTests `SettingsSyncLabelsTest` / `SettingsScreenContractTest`.

**As built (2026-12-16):**
- Sync now, the per-section buttons and Custom sync already offered only enabled sections (the
  planner gets the policy since Phase 3); no change was needed.
- `AutomaticSyncSettingsCard` hides the Live, Movies, Series and EPG switches and history lines of
  sections the provider turned off. The global card (no provider) still shows every section.
- `ProviderSettingsCard` shows "Turned off: Movies, EPG" (`settings_provider_content_off`, section
  names reuse `settings_diagnostic_*`) only when something is off, instead of a full Content line;
  the card's existing Edit button is the way to change it. The count tiles of turned-off sections
  are hidden. M3U and Jellyfin cards are unchanged.
- Settings → TV Guide: for Xtream and Stalker the Disabled chip is gone; while the guide is off the
  source chips are replaced by `settings_epg_guide_off_notice` and an "Edit provider" row
  (`settings_epg_guide_off_edit`) that opens the provider form. M3U keeps the Disabled chip.
- Tests: `SettingsProviderContentSummaryTest` (summary and tiles, unified VOD, M3U/Jellyfin).

### Phase 8: hide disabled sections across the app

There is one active provider at a time (`ProviderRepository.getActiveProvider`), plus an
optional combined M3U live source (`ActiveLiveSource`, `CombinedM3uProfile.kt:42-50`).

**Navigation**
- `AppNavigationCoordinator.observeStartupState` / `observeCatalogState` (`:105-188`): add
  `contentPolicy` next to `catalogLayout`.
- `buildDestinationItems(configured, layout)` (`AppShellNavigation.kt:140-159`, today the
  only provider-driven tab change) gets a `policy` argument. It removes:
  - LIVE_TV and SPORTS when Live is off **and** the active live source is not a combined
    M3U profile
  - GUIDE when the guide is off, with the same combined-source exception
  - MOVIES / SERIES / VOD as their switches say
- `resolveLandingDestination` falls back when the landing tab is hidden.
- Generalise `CatalogLayoutReconciliationEffect` (`AppNavigation.kt:216-241`) and
  `resolveCatalogDestination` (`AppNavigationPolicy.kt:7-18`), so a user on a tab that
  becomes hidden is sent to Home.
- `TopNavigationDialog` still lists every destination (it is a user preference), with a
  note on those currently hidden by the active provider.

**Other screens**

| Screen | Change |
|---|---|
| Home (`DashboardViewModel`, `DashboardHomeShelves.resolveVisibleDashboardShelves`) | Drop live shelves (FAVORITE/RECENT channels, LIVE_SHORTCUTS) and movie/series shelves for disabled sections. Continue watching is filtered by scope. |
| Search (`SearchScreen.kt` `planSearchSources` `:663-681`, `SearchTab` `:741-746`) | Leave the active provider out of the per-section provider ids for disabled sections, and hide tabs that have no source left. |
| Guide (`EpgViewModel.observeGuideBase`, `:1232`) | New `GUIDE_DISABLED` state with an empty-state message and an "Edit provider" CTA (it can be reached by deep link or the remote's guide key). The on-demand fallback (`:2383`) is already gated through `allowsOnDemandGuide`. |
| Live, Movies, Series, VOD screens | Defensive empty state, "Live TV is turned off for this provider", with an "Edit provider" CTA, for when reached by deep link or a stale back stack. |
| Favorites (`FavoritesViewModel.kt:242`) | Kept favorites for a disabled section show their "unavailable" state, the same treatment as `catalog_missing_since`. |

**Strings:** the empty-state title, body and CTA, in feature/live, feature/catalog and
app, en plus 37 locales.

**Tests:** `buildDestinationItems` truth table, landing fallback, reconciliation redirect,
`resolveVisibleDashboardShelves`, `planSearchSources`, and `EpgViewModelTest` for
`GUIDE_DISABLED`.


**As built (2026-12-16):**
- Tabs: `hiddenTopLevelDestinations(policy, combinedLiveSource)` in `AppNavigationPolicy.kt`. Live TV
  off hides Live TV, Sports and Guide (not while a combined M3U profile is the Live TV source);
  guide off hides Guide; Movies and Series follow their switches, and the unified VOD tab goes only
  when its one switch is off. The user's tab list is not changed, and hidden tabs are not landing
  choices. The coordinator reads the Live TV source only when Live TV or the guide is off, so
  startup never waits on that lookup (existing coordinator tests cover this).
- Any screen of a hidden tab (deep link, remote key, stale back stack) sends the user to Home
  (`isHiddenBy`, in `CatalogLayoutReconciliationEffect`). This replaces the per-screen empty
  states and the Guide `GUIDE_DISABLED` state in the table above, so no new strings were needed.
- Home: `DashboardUiState.withContentSwitches()` empties the shelves of turned-off sections,
  including kept favorites, Trakt lists and Continue watching entries; the hero uses the same lists.
- Search: the active provider is left out of turned-off sections, and tabs with no source left are
  hidden; a selected tab that becomes hidden falls back to All.
- Not done: the Top navigation dialog note on hidden tabs, and Favorites "unavailable" states
  (the Live TV favorites screen is behind the hidden Live TV tab).
- Tests: `ContentSwitchNavigationTest`, `DashboardContentSwitchesTest`.
### Phase 9: M3U and Jellyfin (dropped)

**Dropped (2026-12-15).** M3U and Jellyfin get no switches and no Content block. The policy
treats them as always-on (`sectionsTurnedOff` and the commit gate never act on them,
validation never rejects them), and M3U keeps its Skip option and Disabled guide chip.
The notes below are kept only as a record of what a later change would involve.

What would remain:
- **M3U:** `refreshCatalog(live, movies)` / `importPlaylist(includeLive, includeMovies)`
  (`SyncManagerM3uImporter.kt:102`) take the policy. Manually classified M3U "series" are
  stored as live channels and follow Live (`:320-321`); the helper text says so. The
  combined-playlist movie skip (`SettingsSyncActions.kt:147`) still applies.
- **Jellyfin:** Movies and Series only (`JellyfinCatalogSyncExecutor.syncFull`, `:39`).
  No guide row.
- **UI:** show the Content block for these types, using `supports(section)`.
- If time is short, this phase can be postponed. In that case the Content block is shown
  only for Xtream and Stalker, while the gate still covers every type.

### Phase 10: UI compliance, validation and changelog

- **AGENTS.md rule 19:** every screen this work touches must have all its CTAs and inputs
  meet rules 12-15 in the same PR. That covers the provider setup screen (both layouts),
  the Settings provider / automatic sync / EPG sections, the guide screen, and the
  empty states.
  - Audit first: the setup screen uses `Primary.copy(alpha = …)` containers at rest for
    selected options, and `Color.Transparent` / `SurfaceHighlight` mixes. Check these
    against rule 14 (no rest state that looks like focus) and rule 13 (CTA hierarchy).
  - Fix what fails, one commit per screen.
- **Contrast:** compute ratios for every new or changed text/surface pair in all nine
  themes, report them with token names (rule 23), and cover them with unit tests in the
  style of `ProviderSetupContrastTest`.
- **Emulator:** use a separately booted AVD with `-read-only`; never an emulator that is
  already running. Take screenshots of every changed screen in `classic_blue`, `light` and
  `amoled_black`:
  - Setup screen (add and edit), default state and with focus on each CTA and input,
    including each switch
  - The disable-confirmation dialog
  - Settings provider card / automatic sync / EPG card
  - Navigation with a Live-off provider and with a Movies-off provider
  - Guide disabled empty state
  
  RTL check for `ar`, `fa` and `iw`. List what was captured; anything else is reported as
  "untested" (rule 22).
- **End-to-end on the emulator against a real Xtream and a real Stalker provider:**
  - Add the provider with Movies off. Confirm with `logcat` that no
    `get_vod_categories` / `get_vod_streams` (Xtream) or `vod` category or page requests
    (Stalker) are made, that no MOVIE index job is created, and that the Movies tab is hidden.
  - Turn Movies on: only Movies syncs, and the tab appears.
  - Turn Live off: the confirmation shows the right count, then channels, programs and
    mappings are gone; favorites are still in the database.
  - Turn the guide off: `BackgroundEpgSyncWorker` does not run (check `dumpsys jobscheduler`
    / WorkManager), and the Guide tab is hidden.
  - Kill and restart the app: startup reconciliation does not schedule work for disabled
    sections.
- **Build:** one central Gradle run after the phases land. Do not run Gradle in parallel in
  the shared checkout. If unresolved-reference errors appear that look wrong, re-run without
  incremental compilation before investigating. Expect to run `:domain:test`,
  `:data:testDebugUnitTest`, `:feature:provider:testDebugUnitTest`,
  `:feature:settings:testDebugUnitTest`, `:feature:catalog:testDebugUnitTest`,
  `:feature:live:testDebugUnitTest`, `:app:testDebugUnitTest`, plus
  `:data:connectedDebugAndroidTest` for the migration.
- **Changelog:** one entry under the current version in `docs/CHANGELOG.md`, covering the
  feature, the EPG option merge (existing "Skip" providers keep their behaviour), and the
  removed protocol picker and fast-sync setting.


**Status (2026-12-16):**
- Changelog: done under 1.2.9 (feature, Skip/Disabled merge, setup cleanups). The fast-sync
  setting had no UI, so it is not mentioned. QR pairing adds providers with every section on (Q1).
- Screenshots: Phase 6 setup edit screen in classic_blue, light and amoled_black (rows, guide
  blocked, last-section notice, Advanced, Save, both dialog buttons); Settings card, sync history,
  per-provider sync options and TV Guide notice in classic_blue; tabs, Home and Search tabs with
  Movies and guide off in classic_blue. Untested: add screen, phone layout, Stalker form, RTL,
  Settings and navigation in light and amoled_black.
- End-to-end: blocked. The test Xtream account answers `"auth":0`, so Save fails at login; states
  were set in the database of a read-only emulator instead. No Stalker portal was tested. The
  purge and the request-level logcat checks have not run on a device.
- Rule 19 audit of the other CTAs on the setup and Settings screens: not done; only the new and
  changed controls were checked.

## 7. Risks

| Risk | Mitigation |
|---|---|
| A sync path the gate does not cover keeps downloading a disabled section | `ProviderContinuationScheduler` acts as a backstop. The matrix test runs every entry point. The emulator `logcat` check targets the request URLs directly. |
| A Gson missing-key default turns sections off for existing users | The field is nullable, with `null` = all on. A test decodes the pre-change JSON. |
| A field is dropped by one of the `LegacyProvider` mappers | Round-trip tests through each mapper and through the revision codec. |
| A worker that was already running writes rows after the purge | The gate is checked inside the catalog write transaction, and there is a race test (Phase 4). |
| SKIP conversion changes guide behaviour | D4 keeps outcomes the same; the migration test covers all four combinations. |
| Hiding the Live tab breaks a combined M3U live source | Exception in `buildDestinationItems`, with a test. |
| A Live-off provider fails the activation guard | Check `ProviderActivationGuard` for VOD-only providers (it already accepts VOD counts and categories); add a test. |
| Rule 19 compliance work makes the PR much larger | Phase 10 audit runs early, as soon as Phase 6 starts, and its fixes are separate commits so they can be reviewed on their own. |

## 8. Open questions

- **Q1:** Should the Content switches also appear in the QR pairing flow, which means
  extending its payload, or stay all-on there? The plan assumes all-on.
- **Q2:** Is Phase 9 (M3U / Jellyfin UI) in scope for the first PR, or a follow-up?
  **Answered (2026-12-15): no.** M3U and Jellyfin are not part of the switches.
- **Q3:** Delete the unused `MinistraApiV3Provider` / `MinistraApiV3Client` (Phase 1c,
  optional commit), or keep them for possible future Ministra support?
- **Q4:** In the disable confirmation, should focus start on Cancel (safer) or on the
  primary CTA (rule 17 as written)?
- **Q5:** M3U Skip + Auto providers would start loading their playlist-header guide again
  after Skip is retired. **Answered (2026-12-15): M3U is left alone.** M3U keeps Skip and its
  behaviour does not change.

## 9. Commit order (summary)

1. `refactor(provider-setup): one shared set of setup defaults for auto-opening Advanced` (1a)
2. `fix(provider-setup): show MAG type only for Auto/Custom model` (1b)
3. `refactor(provider-setup): remove vestigial Stalker protocol picker` (1c)
4. `refactor(sync): remove unused Xtream fast-sync setting` (1d)
5. `feat(provider): per-provider content sections model and persistence` (2)
6. `feat(sync): enforce content sections on every sync path` (3, possibly split by executor or worker)
7. `feat(sync): delete section data when a section is turned off` (4)
8. `feat(epg): convert EPG "Skip" to a guide source for Xtream and Stalker (DB v104)` (5), then `feat(provider): content switches apply to Xtream and Stalker only`
9. `feat(provider-setup): Content switches on add/edit provider` (6)
10. `feat(settings): content-aware sync and automatic sync options` (7)
11. `feat(app): hide disabled sections in navigation, home, search and guide` (8)
12. ~~`feat(provider): content sections for M3U and Jellyfin` (9)~~ dropped
13. UI compliance fixes, one commit per screen (10)
14. `docs(changelog): per-provider content sections` (10)
