# Dev Onboarding Seeding

Optional convenience for contributors: skip the manual onboarding form on
every fresh install (or after `pm clear`) by pre-configuring a provider
via `local.properties`.

## Quick start

```bash
cp local.properties.example local.properties
```

Open `local.properties` and uncomment **one** of the two sections.

### Option A — Your own Xtream account

```properties
xtream.dev.server=http://your-server.example.org:80
xtream.dev.username=your-username
xtream.dev.password=your-password
xtream.dev.name=My Dev Server
```

Your credentials live only in your machine's `local.properties`, which is
gitignored (line 1 of `.gitignore`).

### Option B — Free public M3U playlist

[iptv-org](https://iptv-org.github.io/) maintains a curated aggregation of
**publicly available, legal** IPTV channels. Pick a country playlist:

```properties
m3u.dev.url=https://iptv-org.github.io/iptv/countries/fr.m3u
m3u.dev.name=iptv-org France
```

Browse [`iptv-org/iptv`](https://github.com/iptv-org/iptv) for other
country/category playlists.

### Option C — Deterministic local Catalog fixture

For Catalog movie/series/detail journeys without a provider account, run the
checked-in fixture from the repository root:

```bash
python -m unittest tools.tests.test_catalog_xtream_fixture
python tools/catalog_xtream_fixture.py --port 8765
```

Then configure the debug build with the emulator host mapping:

```properties
xtream.dev.server=http://10.0.2.2:8765
xtream.dev.username=fixture
xtream.dev.password=fixture
xtream.dev.name=Catalog Fixture
```

The fixture serves one live channel, 63 movies, 63 series, and deterministic
detail/episode metadata. The first two movie/series entries are stable named
fixtures; generated pagination-category entries make the 60-item page boundary
reproducible. It is for local diagnostic and acceptance journeys; stop the
process and remove the four entries after testing. The script never contacts
an external provider.

#### Large provider

To reproduce a slow catalog refresh, make the fixture impersonate a big
provider with `--scale` (every key optional; `categories` applies to live, VOD
and series alike):

```bash
python tools/catalog_xtream_fixture.py --port 8765 \
  --scale channels=60000,movies=150000,series=40000,categories=300 \
  --rename-every 20 --drop-every 50
```

Listings (`get_live_streams`, `get_vod_streams`, `get_series`, with or without
`category_id`) return the requested counts spread over the categories, with
stable ids and unique names (`Channel 012345`, `Movie 012345`, `Series 012345`,
categories `Live Category 0007`). Without `--scale` nothing changes.

Names change between refreshes through a generation counter: it starts at 0,
adds one each time the server is restarted (persisted per port in the system
temp directory; override with `--generation N`), and adds one on every
`GET /fixture/next-generation` (returns `{"generation": n}`). From generation 1
on, `--rename-every N` appends ` (v<generation>)` to every Nth item and
`--drop-every M` omits every Mth item, so the second refresh exercises updates
and deletes. Encoded listings are cached per (action, category, generation).

##### Guide and M3U for the large provider

Add `--epg-programmes N` to make `xmltv.php` return a guide for the scaled
channels: one `<channel>` per scaled live stream (ids match the streams'
`epg_channel_id`, `fixture-ch-012345`) and N consecutive 30-minute
`Programme 0042` entries per channel, starting 12 hours ago. The document is
generated on the fly, never held in memory, and gzip-compressed when the client
sends `Accept-Encoding: gzip`. It is sent without `Content-Length` (the
connection close ends it), which the app accepts. `get_short_epg` and
`get_simple_data_table` return a few programmes for scaled stream ids. Without
the flag `xmltv.php` stays the empty `<tv>` document.

```bash
python tools/catalog_xtream_fixture.py --port 8765 \
  --scale channels=60000,movies=150000,series=40000,categories=300 \
  --rename-every 20 --drop-every 50 --epg-programmes 48
```

While `--scale` is set, `get.php?username=u&password=p&type=m3u_plus&output=ts`
(or `output=m3u8`) returns a streamed `#EXTM3U` playlist of the same catalog,
honouring generations like the JSON actions: live entries (`tvg-id`,
`tvg-name`, `tvg-logo`, `group-title` = category name, `/live/u/p/<id>.ts|m3u8`),
then movies (`/movie/u/p/<id>.mp4`) and series (`/series/u/p/<id>.mp4`) with their
category as `group-title`. Add it in the app as an M3U provider by URL.

Note: the app caps one guide import at 2,000,000 programmes, so
60000 channels x 48 programmes (2.88M) hits that limit by design; use a lower
`--epg-programmes` (for example 33) to stay under it.

For the repeatable TV semantic journey, with the fixture-configured debug APK
installed, run:

```powershell
python tools/catalog_connected_validation.py --adb E:\androidSdk\platform-tools\adb.exe --serial emulator-5554
```

The harness drives production D-pad/UIAutomator semantics and writes its XML
snapshots and `report.json` under the ignored `build/catalog-validation`
directory. It does not edit `local.properties` or claim Cast/download receiver
success.

## How it works

`WelcomeViewModel.maybeSeedDevProvider()` runs once at app start, before
the existing `getProviders()` observation:

1. If the device already has at least one provider — no-op.
2. If all three Xtream fields are non-blank — call
   `ValidateAndAddProvider.loginXtream(...)` and let the regular flow
   sync the catalog. Navigation falls through to the home screen.
3. Otherwise, if `m3u.dev.url` is non-blank — call
   `ValidateAndAddProvider.addM3u(...)` instead.
4. Otherwise — onboarding runs normally.

The values are read at build time by `app/build.gradle.kts` and exposed
as `BuildConfig.XTREAM_DEV_*` / `BuildConfig.M3U_DEV_*`.

## Release-build safety

`defaultConfig` declares the six fields as empty strings. The `debug`
build type overrides them with the contributor's `local.properties`
values. The `release` build type does NOT override, so release APKs
always see empty strings regardless of what's in your local environment.

If you need to verify, decompile a release APK and search for
`XTREAM_DEV_SERVER` / `M3U_DEV_URL` — they should be empty constants.

## Re-seeding from scratch

The seeding logic only runs when no provider exists. To force a re-seed:

```bash
adb shell pm clear com.streamvault.app
```

Then relaunch the app.
