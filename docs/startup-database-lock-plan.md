# Startup "no provider" stall: plan

Issue: #406.

Date: 2026-12-17
Status: Plan. Phase results are recorded in section 9 as they land.
Branch: `fix/startup-database-lock` (cut from `UI-prs` at `28af3251a`)
Line references will drift; search for the named symbol if a line moved.

## 1. The report

Users, and the developer, turn on the TV, open StreamVault, and see no provider:
Welcome stays on "Preparing your library", Settings > Providers says "0 saved
providers / No providers configured", and Home is blank. About five minutes later the
playlist appears on its own. Some users added the provider again during that window.

## 2. Hypothesis

**H-main:** a background catalog refresh holds SQLite's single write lock for minutes,
and every screen that starts watching the database after the app starts has to wait
for that lock before it gets its first result.

How the pieces fit (all read from code; none of it measured yet):

1. The provider refresh is periodic every hour (`ProviderSyncWorker.enqueuePeriodic`,
   `ProviderSyncWorker.kt:734`). After hours with the TV off it is overdue, so Android
   runs it at power-on. `enqueueLaunchStaleCheck` also queues one at app start.
2. The commit step applies the whole catalog inside one transaction, and then
   rebuilds the full-text index of every provider inside the same transaction:
   `SyncCatalogStore.replaceLiveCatalog/replaceMovieCatalog/replaceSeriesCatalog`
   and `applyStagedMovieCatalog/applyStagedSeriesCatalog` (`SyncCatalogStore.kt:100-260`),
   which call `catalogSyncDao.rebuild*Fts()` = `INSERT INTO x_fts(x_fts) VALUES('rebuild')`.
3. Room 2.8.4 (compatibility mode, `FrameworkSQLiteOpenHelperFactory`) sets up its
   invalidation triggers the first time a table gets an observer. That runs
   `withTransaction(IMMEDIATE)` (`TriggerBasedInvalidationTracker.syncTriggers`, read from
   the bytecode of `room-runtime-android-2.8.4`), which needs the write lock. The first
   emission of every `Flow` query waits for it.
4. The provider list is a `combine` of four such flows (`ProviderObservationStreams.providers`),
   so it emits nothing until all four have their triggers.
5. The UI has no loading state for this. Welcome waits with no limit
   (`WelcomeViewModel.hasProviders` stays `null`). Settings starts from
   `providers = emptyList()` (`SettingsUiStateModel.kt:70`) and shows "No providers
   configured" (`SettingsProviderSection.kt:90`). Home treats "no active provider yet" as
   "no provider" (`DashboardScreen.kt:359`), and hides the setup card when an extension
   is installed, which is why it looks blank in the photo.

Why it looks like data loss: re-adding the provider during the stall reuses the
existing row once the lock frees (`findProviderByConfigurationIdentity`), so nothing
records that anything went missing.

### Sub-hypotheses to test

| Id | Claim | How it is tested |
|---|---|---|
| H1 | A write transaction held by another thread blocks the first emission of a Room `Flow` when the table has no observer yet. | Instrumented test on the emulator (real framework connection pool): hold `BEGIN IMMEDIATE` on one thread, collect `providerDao.getAll()` on a fresh database instance, expect no emission until release. |
| H2 | If an observer was registered on the tables before the lock was taken, a new `Flow` on those tables emits while the lock is held. | Same test with a warm-up observer added first: expect emission within 500 ms while the lock is still held. |
| H3 | On a large provider the commit transaction lasts long enough to explain minutes, and the FTS rebuild is a large share of it. | Scaled fixture provider on the emulator; `catalog timing` logs around apply and rebuild. |
| H4 | For the staged apply path (plain `UPDATE`/`INSERT`/`DELETE` from stage tables), the rebuild changes nothing: Room's content-sync triggers already keep the index correct. | Data test: apply a catalog with and without the rebuild; compare `MATCH` results and run FTS `integrity-check`. |
| H5 | `@Insert(onConflict = REPLACE)` on `channels` and `movies` skips delete triggers, leaving stale FTS entries, and may cascade-delete child rows (`channel_category_memberships`). | Data test: insert, then REPLACE with a new name; search old and new names; run `integrity-check`; count child rows before and after. |
| H6 | A batched apply bounds the longest write transaction to about a second and gives the same final catalog as the single transaction. | Data test on a large synthetic catalog: record the longest transaction, compare final tables row for row. |
| H7 | On a real cold start during a big refresh, the app shows "0 providers" today and shows the saved provider after the fixes. | Emulator: cold start during the scaled fixture sync, and with the debug lock hook (section 4), screenshots plus timing logs. |

If H1 fails (flows are not blocked), the hypothesis is wrong and the plan stops at
Phase 1 for a rethink.

## 3. Fixes

**A. Search index: stop rebuilding it on every refresh.**
- Change `ChannelDao.insert/insertAll` and `MovieDao.insert/insertAll` from
  `OnConflictStrategy.REPLACE` to `@Upsert` (series already uses `@Upsert`), after H5 shows
  what REPLACE does today. Check every caller of these methods relies on update-in-place,
  not on delete-and-reinsert (a new row id, cascaded child deletes).
- Remove `rebuild*Fts()` from the refresh paths in `SyncCatalogStore`.
- Run a full rebuild once in daily maintenance (`DatabaseMaintenanceManager`), only when
  no provider work is running, to clean entries left by older versions. Run it once per
  device after this update too, also from maintenance, not during a refresh.

**B. Warm up the database observers at app start.**
- In `StreamVaultApp.onCreate` (before WorkManager can start a worker in this process),
  register one Room `InvalidationTracker` observer covering the tables the UI watches, so
  their triggers exist before any refresh can take the lock. Leave out staging tables
  (`*_import_stage`) so bulk staging does not pay trigger costs.
- It is a single observer that lives as long as the process.

**C. Batch the catalog apply.**
- Split the apply step into short transactions: update changed rows, insert new rows,
  then delete stale rows, a few thousand rows per transaction, with `yield()` between.
  Stale deletes run last, so nothing disappears before its replacement is in.
- Keep the commit fence check (`workflowCommitFence.assertCanCommit`) in every batch.
- Keep the user-content binding (`userContentBinder.capture*Floor` / `bind*`) correct across
  batches: capture before the first batch, bind after the last.
- If a refresh dies part-way, the next refresh finishes the job; the stage tables hold
  what is needed. Document that a part-applied catalog is possible for a short window.

**D. Real loading states.**
- Settings > Providers: a loading state until the provider list has emitted once, instead
  of "No providers configured".
- Welcome: keep the loading card, and if the list has not arrived after 10 seconds, say
  the library is being refreshed and will open when ready, instead of waiting silently.
- Home: wait for the first provider emission before choosing between the setup card and
  the dashboard (removes the brief setup-card flash on every start too).

**E. A small "Refreshing" notice.**
- A non-focusable status pill at the end of the top bar while a catalog refresh runs,
  for example "Refreshing movies" (section from `SyncProgress.section`), or "Refreshing" when
  the section is unknown. Source: `SyncProgressBus.aggregate`, which is in memory and never
  touches the database, so it works during the stall.
- Provided through a composition local in the shell (`AppShellVisuals.kt`, next to
  `LocalTopBarClose`), set from `AppNavigation`.
- Rules: text in every locale; a spinner icon with the text, not color alone; contrast
  per AGENTS.md rules 7-11 with a palette test; not a button, so the CTA rules do not
  change; a polite accessibility live region; fits the longest translation with
  `maxLines = 1` and ellipsis.

## 4. Test harness (Phase 0)

1. **Debug lock hook.** A debug-only broadcast receiver that holds a write transaction
   (`BEGIN IMMEDIATE`) for N seconds on a background thread:
   `adb shell am broadcast -n com.streamvault.app.debug/<receiver> --ei seconds 60`.
   Protected with `android.permission.DUMP` so only adb can send it. Sending it starts
   the process, which mimics a worker taking the lock at power-on. Then launch the app.
2. **Scaled fixture provider.** Add `--scale` to `tools/catalog_xtream_fixture.py` so it
   serves, for example, 60k channels, 150k movies and 40k series with stable ids and names.
   No external account is needed for the main tests.
3. **Timing logs.**
   - `SyncCatalogStore`: log how long each catalog transaction held the lock, including the
     rebuild, under the existing `catalog timing` tag.
   - `ProviderObservationStreams`: log the time from first subscription to first emission of
     the provider list, once per process.
4. **Debug experiment switches** (debug builds only, read from `adb shell setprop`):
   `debug.sv.fts_rebuild` (old rebuild on/off), `debug.sv.db_warmup` (on/off),
   `debug.sv.batch_apply` (on/off). They let one debug APK run the "each fix alone" and
   "together" matrix. They were removed in `d5d76dfb3`, and the final run was repeated
   without them (below).
5. **Emulator.** A dedicated AVD started with `-read-only -no-snapshot -gpu host`; never an
   emulator that is already running.

## 5. Test matrix

Unit and instrumented tests (each must pass on its own):

- H1 and H2: `data/src/androidTest/.../DatabaseFirstEmissionLockTest`.
- H4 and H5: `data/src/test/.../CatalogFtsConsistencyTest` (Robolectric), plus the same on the
  emulator if Robolectric's SQLite differs.
- H6: `data/src/test/.../BatchedCatalogApplyTest`: same final rows as the single-transaction
  apply; longest transaction under the limit; stale rows deleted last; favourites and watch
  history still bound; a cancelled run finishes on the next run.
- UI: Settings loading state, Welcome slow-load message, Home waiting state, the refresh pill
  with and without a section; palette contrast test for the pill over every theme.

Emulator matrix (scaled fixture, cold start while the commit step runs, plus the lock hook):

| Run | Rebuild removed (A) | Warm-up (B) | Batched (C) | Expect |
|---|---|---|---|---|
| Baseline | no | no | no | Stall reproduced: Welcome stuck, Settings "0 saved providers"; long `catalog timing`. |
| A alone | yes | no | no | Commit shorter; stall still possible while it runs. |
| B alone | no | yes | no | Provider list shows at once; writes (favourite, watch position) still wait. |
| C alone | no | no | yes | Longest transaction about 1 s; screens load within about a second. |
| All | yes | yes | yes | No stall; refresh pill visible; search still finds renamed and new items. |

For each run, record: time to first provider emission, longest catalog transaction,
total refresh time, screenshots of Welcome, Settings and Home, and logcat lines from
`SQLiteConnectionPool` (it logs "unable to grant a connection ... for N seconds").

UI screenshots per AGENTS.md rule 22: changed screens in `classic_blue`, `light` and
`amoled_black`, default state and with focus on each CTA.

## 6. Pass criteria

- H1 reproduced before the fixes, and gone after them.
- With all fixes: provider list emits in under 500 ms on a cold start during a refresh
  (lock hook and scaled fixture); no catalog transaction longer than about 1 s on the scaled
  fixture; FTS `integrity-check` passes; search results equal to the old behaviour for new,
  renamed and removed items.
- All existing unit tests pass, plus the new ones; debug and release builds compile.
- New strings exist in all 38 locales in `locales_config.xml`.
- Contrast ratios reported for the pill and loading texts in all nine themes.

## 7. Things the report did not mention, checked as part of this plan

1. **Other long lock holders.** Daily maintenance can run `VACUUM`, which holds the lock for
   the whole database (`DatabaseMaintenanceManager.runVacuum`), and its constraint is only
   "battery not low", so it can run at power-on. EPG import and index workers write too.
   Measure their longest transactions with the same timing log; if any is over about 1 s, fix
   it in this branch or list it.
2. **Room's query thread pool.** No custom executor is set, so Room uses the shared 4-thread
   IO pool. Threads stuck waiting for the lock can starve every other query. Check whether this
   happens during the baseline run; if so, give Room its own executor.
3. **Your own saves during a refresh** (favourite, watch position, provider edit) wait for the
   lock today. Fix C is what removes that; the matrix checks it.
4. **Welcome can wait forever** if the list never arrives (fix D).
5. **Home flashes the setup card on every start** because it ignores `isLoading` (fix D).
6. **Database corruption** still deletes the database file silently (Android's default
   `onCorruption`). Not part of this stall; listed as a separate follow-up.

## 8. Order of work

1. Phase 0: harness (lock hook, fixture scale, timing logs, debug switches).
2. Phase 1: H1 and H2 instrumented tests; baseline emulator run (H3, H7). Stop if H1 fails.
3. Phase 2: fix A with H4 and H5 tests; run "A alone".
4. Phase 3: fix B; run "B alone".
5. Phase 4: fix C with H6 tests; run "C alone".
6. Phase 5: fixes D and E with UI tests, strings in all locales, contrast tests, screenshots.
7. Phase 6: "All" run; remove debug switches; repeat the "All" run; full unit test pass;
   changelog under 1.2.9.

## 9. Results

Emulator: `Claude_TvAudit` (Android 16), started `-read-only -no-snapshot -gpu host`.
Runs are driven by a script that sets the debug switches, restarts the app, triggers the
lock or a refresh with the debug receiver, opens the app, and takes a screenshot every
2 s (45 shots, about 90 s).

### Phase 1: hypothesis

- **H1 confirmed** (`DatabaseFirstEmissionLockTest`, emulator): with a write transaction held
  for 3 s, the provider list's first emission waited at least 2.5 s, until the transaction
  ended.
- **H2 confirmed** (same test): with an observer registered on the tables first, the
  provider list arrived in under 1 s while the transaction was still held.
- **H7 reproduced** (run `baseline_lock`, old behaviour: rebuild on, warm-up off): the process
  starts, finishes startup, then the lock is held for 45 s and the app is opened. The provider
  list's first emission came after **42 208 ms**, at the moment the lock was released. The
  screen stayed on "Preparing your library" (the user's third photo). Android logged
  `SQLiteConnectionPool: ... unable to grant a connection to thread ... (arch_disk_io_1) with flags 0x2 for 30 seconds`.
- Note: if the lock is taken before startup finishes, the stall moves earlier, to the
  database startup gate ("Preparing your library…" with the logo), because the gate's
  one-time migration check also writes. The user's photo shows the later stage.

### Phase 3 (fix B alone)

- Run `B_alone_lock` (rebuild on, warm-up on): warm-up observed 56 tables at startup; with the
  45 s lock held, the provider list arrived after **373 ms** and Home showed the provider and
  its rows. One write (a Room executor thread, flags 0x2) still waited 30 s for the lock, as
  expected: only fix C shortens how long writes wait.

### Phase 2 (fix A)

- Robolectric (`CatalogFtsConsistencyTest`): H4 holds for channels, movies and series (staged
  apply keeps the index right without the rebuild). H5: with recursive triggers off, REPLACE
  left a stale search entry and the FTS integrity check failed; with them on or off, REPLACE
  deleted the channel's secondary category memberships. After the fix: no stale entry,
  memberships kept, integrity check passes.
- Running the FTS `integrity-check` in app code was rejected: a failed check raises
  `SQLITE_CORRUPT_VTAB`, which Android's corruption handler can answer by deleting the
  database file. Maintenance does a one-time rebuild instead.

### Real refreshes on the scaled server

Server: 60 000 channels, 150 000 movies, 40 000 series, 300 categories, a renamed item every
20 and a dropped item every 50 per generation, guide of 33 programmes per channel (about 2M).
"Longest hold" is the longest single write transaction in the run, from the debug
`DbTransaction` log (over 500 ms) and `RoomSlowQuery` (statements over 100 ms).

| Run | Old behaviour | All fixes |
|---|---|---|
| Lock held 45 s, app opened: provider list first emission | 42 208 ms | 380 ms |
| Xtream live refresh: commit | 532 ms in one transaction | batches, none over 500 ms (2.2 s in total) |
| Xtream live refresh, every channel re-categorised | 3 563 ms in one transaction | batches, none over 500 ms |
| Xtream live index rebuild (60k rows) | 3 415 ms | largest batch 857 ms |
| Xtream movie index: start of a pass (`beginSnapshot`, 150k rows) | 1 353 ms | batches, none over 500 ms |
| Xtream movie index, categories of 50 000 movies | one transaction per category | 1 000-row transactions, longest 711 ms |
| M3U add, 250k entries | 9 193 ms (`finalizeStagedImport`) | not re-run (same code as refresh) |
| M3U refresh, 250k entries: longest hold | 7 669 ms | 853 ms (import stage cleanup) |
| M3U refresh: total time | 609 s | 207 s |
| Guide import, 2M programmes | no transaction over 500 ms | unchanged (already batched) |

The M3U total time is not a controlled comparison: background index work for two Xtream
providers ran in both runs. The search index rebuilds alone took 3.6 s of it
(`movies_fts` 2.4 s, `channels_fts` 1.2 s).

Found during measurement, not in the original plan, and fixed here:
- The Xtream content index (search and browse index) rebuilt all live rows and reset all
  movie rows in single transactions (commit `5d9fedfc7`).
- The movie and series index wrote a whole category in one transaction (commit `048d6196f`).

Kept as single transactions on purpose:
- The end-of-import cleanup of the stage tables (853 ms on the M3U refresh). It was made one
  transaction in `8973afc56`, and Xtream live onboarding can resume from a sealed staged
  session: a cleanup split into steps and cut short by the process dying could leave a
  half-deleted stage that a resume commits, deleting real channels. Screens no longer wait
  on it (fix B).
- The Stalker live coverage path keeps a single transaction because its retry-queue update
  must commit with the channels.
- A refresh that promotes an edited provider configuration keeps a single transaction on
  purpose, so a failed promotion rolls the catalog back.

### Final build (switches removed)

- Lock held 45 s after startup, app opened: warm-up observed 56 tables, provider list first
  emission after **323 ms**.
- `DatabaseFirstEmissionLockTest` on the emulator: 4 of 4 pass.
- Xtream refresh of the 60k-channel provider: no transaction over 500 ms.
- Unit tests, 0 failures: data 3 529, app 483, feature:settings 1 214, core:ui 311,
  feature:catalog 303, feature:system 44. The app module's tests need a test heap above
  Gradle's 512 MB default (they ran out of memory and hung with it); they were run with 2 GB.

### Screens (AGENTS.md rule 22)

Captured on the emulator in `classic_blue`, `light` and `amoled_black`:
- Welcome slow state ("Your library is being refreshed…"): all three themes. Welcome has no
  focusable element.
- Settings > Providers loading ("Loading your providers…"), with focus on Add provider and
  on the back chip: `classic_blue` and `amoled_black`. Untested in `light`: three attempts
  loaded before the screenshot.
- The "Refreshing channels" pill: all three themes; D-pad across the top bar never focuses
  it. "Refreshing movies" and "Refreshing series": untested on screen (unit tests only).
- Home loading spinner: untested on screen; it only flashes.
- Loaded Home, Settings hub and Providers with focus on each control: all three themes.

Seen while capturing:
- While the pill shows, the top bar's tab row has less room, so two more tabs (Downloads,
  Guide) sit behind the row's scroll. They stay reachable with the D-pad.
- Not from this change: in `light`, the Home hero's title and description are nearly
  invisible when the item has no artwork (white text meant for artwork).

Contrast (from `TopBarStatusContrastTest` and the UI change):
TV pill `textSecondary` on the glass surface, lowest 7.78:1 (`light`); phone pill
`textPrimary` on `surfaceElevated`, lowest 12.63:1; loading text lowest 7.47:1; spinner in
`brand` against its surface, lowest 4.17:1 (`vintage`). All above 4.5:1 for text and 3:1
for the spinner, in all nine themes.

### Real refresh on the scaled server (60k channels)

- Run `baseline_sync`: live refresh staged 600 batches of 100 channels (10-36 ms each), then
  the final commit held the lock for **532 ms** (`applyStagedLiveCatalog`). The Xtream live path
  already lost its rebuild in `1cdbabd56`. Movies and series were not re-applied by this
  refresh: in 1.2.9 the Xtream VOD catalogs are indexed by separate index jobs.
- So on this emulator the channel commit alone cannot explain minutes. Long holders still to
  measure: guide (XMLTV) import, M3U playlists (`replace*Catalog` with the rebuild in one
  transaction), Xtream VOD index jobs, daily maintenance. The server is being extended with a
  large guide and an M3U playlist; a real provider account would show which one it is on a
  real catalog.
