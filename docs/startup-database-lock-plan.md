# Startup "no provider" stall: plan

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
   "together" matrix. They are removed in the final commit, and the final run is repeated
   without them.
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

(Filled in per phase.)
