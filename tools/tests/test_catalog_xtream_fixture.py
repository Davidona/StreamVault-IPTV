import importlib.util
import json
import threading
import unittest
from pathlib import Path
from urllib.request import urlopen


MODULE_PATH = Path(__file__).parents[1] / "catalog_xtream_fixture.py"
SPEC = importlib.util.spec_from_file_location("catalog_xtream_fixture", MODULE_PATH)
if SPEC is None or SPEC.loader is None:
    raise RuntimeError(f"Unable to load fixture module from {MODULE_PATH}")
FIXTURE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(FIXTURE)


class CatalogXtreamFixtureTest(unittest.TestCase):
    def test_payload_contains_vod_and_series_acceptance_data(self):
        movies = FIXTURE.payload("get_vod_streams", {})
        series = FIXTURE.payload("get_series_info", {"series_id": ["2001"]})

        self.assertEqual(63, len(movies))
        self.assertEqual([1001, 1002], [item["stream_id"] for item in movies[:2]])
        self.assertEqual("Pagination Movies", movies[-1]["category_name"])
        self.assertEqual("Fixture Series One", series["info"]["name"])
        self.assertEqual(2, len(series["episodes"]["1"]))

    def test_http_handler_serves_player_api_json(self):
        server = FIXTURE.ThreadingHTTPServer(("127.0.0.1", 0), FIXTURE.Handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            url = f"http://127.0.0.1:{server.server_address[1]}/player_api.php?action=get_vod_streams"
            with urlopen(url, timeout=2) as response:
                self.assertEqual(200, response.status)
                body = json.load(response)
            self.assertEqual("Fixture Movie One", body[0]["name"])
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=2)

    def test_http_handler_serves_deterministic_movie_media(self):
        server = FIXTURE.ThreadingHTTPServer(("127.0.0.1", 0), FIXTURE.Handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            url = f"http://127.0.0.1:{server.server_address[1]}/movie/fixture/fixture/1001.mp4"
            with urlopen(url, timeout=2) as response:
                self.assertEqual(200, response.status)
                self.assertEqual("video/mp4", response.headers["Content-Type"])
                body = response.read()
            self.assertEqual(FIXTURE.MEDIA_BYTES, body)
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=2)


class ScaledFixtureTest(unittest.TestCase):
    def setUp(self):
        FIXTURE.configure_scale({"channels": 1000, "movies": 2500, "series": 700, "categories": 10})

    def tearDown(self):
        FIXTURE.configure_scale(None)

    def test_counts_per_action(self):
        self.assertEqual(1000, len(FIXTURE.payload("get_live_streams", {})))
        self.assertEqual(2500, len(FIXTURE.payload("get_vod_streams", {})))
        self.assertEqual(700, len(FIXTURE.payload("get_series", {})))
        for action in ("get_live_categories", "get_vod_categories", "get_series_categories"):
            self.assertEqual(10, len(FIXTURE.payload(action, {})))
        self.assertEqual("Live Category 0007", FIXTURE.payload("get_live_categories", {})[7]["category_name"])

    def test_category_filtering(self):
        categories = FIXTURE.payload("get_vod_categories", {})
        total = 0
        for category in categories:
            rows = FIXTURE.payload("get_vod_streams", {"category_id": [category["category_id"]]})
            self.assertEqual(250, len(rows))
            self.assertTrue(all(row["category_id"] == category["category_id"] for row in rows))
            total += len(rows)
        self.assertEqual(2500, total)
        live = FIXTURE.payload("get_live_streams", {"category_id": ["100003"]})
        self.assertEqual(100, len(live))
        self.assertEqual([], FIXTURE.payload("get_series", {"category_id": ["999999999"]}))

    def test_ids_and_names_are_stable_and_unique(self):
        first = FIXTURE.payload("get_vod_streams", {})
        second = FIXTURE.payload("get_vod_streams", {})
        self.assertEqual(first, second)
        self.assertEqual(2500, len({row["stream_id"] for row in first}))
        self.assertEqual(2500, len({row["name"] for row in first}))
        self.assertEqual("Movie 000012", first[12]["name"])
        self.assertEqual("Channel 000012", FIXTURE.payload("get_live_streams", {})[12]["name"])
        self.assertEqual("Series 000012", FIXTURE.payload("get_series", {})[12]["name"])

    def test_rename_and_drop_across_generation_bump(self):
        FIXTURE.configure_scale(
            {"channels": 100, "movies": 100, "series": 100, "categories": 5}, rename_every=10, drop_every=7
        )
        before = {row["stream_id"]: row["name"] for row in FIXTURE.payload("get_vod_streams", {})}
        self.assertEqual(100, len(before))
        self.assertFalse(any("(v" in name for name in before.values()))
        self.assertEqual(1, FIXTURE.next_generation())
        after = {row["stream_id"]: row["name"] for row in FIXTURE.payload("get_vod_streams", {})}
        dropped = set(before) - set(after)
        self.assertEqual({FIXTURE.VOD_ID_BASE + i for i in range(0, 100, 7)}, dropped)
        self.assertEqual("Movie 000010 (v1)", after[FIXTURE.VOD_ID_BASE + 10])
        self.assertEqual("Movie 000011", after[FIXTURE.VOD_ID_BASE + 11])

    def test_http_endpoints_for_scaled_ids(self):
        server = FIXTURE.ThreadingHTTPServer(("127.0.0.1", 0), FIXTURE.Handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        base = f"http://127.0.0.1:{server.server_address[1]}"
        try:
            with urlopen(f"{base}/player_api.php?action=get_vod_streams&category_id=200002", timeout=5) as response:
                raw = response.read()
                self.assertEqual(len(raw), int(response.headers["Content-Length"]))
            self.assertEqual(250, len(json.loads(raw)))
            with urlopen(f"{base}/player_api.php?action=get_vod_info&vod_id={FIXTURE.VOD_ID_BASE + 5}", timeout=5) as r:
                self.assertEqual("Movie 000005", json.load(r)["movie_data"]["name"])
            with urlopen(f"{base}/player_api.php?action=get_series_info&series_id={FIXTURE.SERIES_ID_BASE + 5}", timeout=5) as r:
                self.assertEqual("Series 000005", json.load(r)["info"]["name"])
            with urlopen(f"{base}/player_api.php?action=get_short_epg&stream_id=1000005", timeout=5) as r:
                self.assertEqual({"epg_listings": []}, json.load(r))
            with urlopen(f"{base}/xmltv.php", timeout=5) as r:
                self.assertEqual(200, r.status)
            with urlopen(f"{base}/fixture/next-generation", timeout=5) as r:
                self.assertEqual({"generation": 1}, json.load(r))
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=2)


if __name__ == "__main__":
    unittest.main()
