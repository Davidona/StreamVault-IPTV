#!/usr/bin/env python3
"""Deterministic local Xtream fixture for Catalog production-activity checks.

Run this process on the host and point the Android debug build at
``http://10.0.2.2:8765``. The fixture intentionally models only the Xtream
player API fields consumed by the app; it never contacts a provider and logs
actions without query credentials.
"""

from __future__ import annotations

import argparse
import base64
import copy
import json
import shutil
import os
import subprocess
import sys
import tempfile
import threading
import time
import zlib
from xml.sax.saxutils import escape
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse


DEFAULT_PORT = 8765
ASSET_BASE = f"http://10.0.2.2:{DEFAULT_PORT}/assets"
ACTIVE_PORT = DEFAULT_PORT
MEDIA_BYTES = b"StreamVault Catalog fixture media bytes\n"
# Opt-in playable movie and episode file (``--media-file``); the default stays the placeholder bytes above.
MEDIA_FILE: bytes | None = None

LIVE_CATEGORIES = [
    {"category_id": "101", "category_name": "Fixture Live", "parent_id": 0, "is_adult": 0},
]
VOD_CATEGORIES = [
    {"category_id": "201", "category_name": "Fixture Movies", "parent_id": 0, "is_adult": 0},
    {"category_id": "202", "category_name": "Pagination Movies", "parent_id": 0, "is_adult": 0},
]
SERIES_CATEGORIES = [
    {"category_id": "301", "category_name": "Fixture Series", "parent_id": 0, "is_adult": 0},
    {"category_id": "302", "category_name": "Pagination Series", "parent_id": 0, "is_adult": 0},
]


# Opt-in live-TV data for the phone layouts of Live TV, the Guide and Sports (``--rich-live``). The default fixture
# stays one channel with no schedule, which the Catalog journeys and the TV screenshot baselines depend on.
RICH_LIVE = False
RICH_LIVE_CATEGORIES = [
    {"category_id": "102", "category_name": "News", "parent_id": 0, "is_adult": 0},
    {"category_id": "103", "category_name": "Sports", "parent_id": 0, "is_adult": 0},
    {"category_id": "104", "category_name": "Movies and Series", "parent_id": 0, "is_adult": 0},
    {"category_id": "105", "category_name": "Kids", "parent_id": 0, "is_adult": 0},
]
# (stream id, name, category id, category name, has catch-up, programme titles)
RICH_LIVE_CHANNELS = [
    (541, "International Documentary and History Channel HD", "101", "Fixture Live", 1,
     ["Rivers of the World", "The Age of Steam", "Deep Ocean", "Lost Cities", "Engineering Giants"]),
    (502, "World News 24", "102", "News", 1,
     ["World Report", "Morning Briefing", "The Interview", "Markets Today", "Newsroom Live", "Weather Update"]),
    (503, "Capital News", "102", "News", 0,
     ["City Desk", "Politics This Week", "Capital Tonight", "Press Review"]),
    (504, "Business Live", "102", "News", 0,
     ["Opening Bell", "Money Matters", "Tech Ticker", "Closing Bell"]),
    (511, "Arena Sports 1", "103", "Sports", 1,
     ["Premier League: Arsenal vs Chelsea", "Matchday Live", "La Liga: Barcelona vs Real Madrid",
      "Football Focus", "Serie A: Juventus vs Inter Milan"]),
    (512, "Arena Sports 2", "103", "Sports", 0,
     ["NBA: Los Angeles Lakers vs Boston Celtics", "Courtside Tonight", "NBA: Golden State Warriors vs Miami Heat",
      "Sports Centre"]),
    (513, "Matchday Football", "103", "Sports", 1,
     ["Bundesliga: Bayern Munich vs Borussia Dortmund", "Goals of the Week",
      "Premier League: Liverpool vs Manchester City", "Transfer Talk"]),
    (514, "Motor and Tennis", "103", "Sports", 0,
     ["Formula 1: Monaco Grand Prix", "Pit Lane", "Tennis: Wimbledon Highlights", "Rally Review"]),
    (521, "Cinema One", "104", "Movies and Series", 0,
     ["The Long Road Home", "Midnight in the Harbour", "A Quiet Summer", "Paper Kites"]),
    (522, "Cinema Classics", "104", "Movies and Series", 0,
     ["The Lighthouse Keeper", "Seven Bridges", "Black and White Days"]),
    (523, "Series Central", "104", "Movies and Series", 1,
     ["Harbour Street", "The Practice Room", "Night Shift", "Signal Hill", "Open Kitchen"]),
    (531, "Kids Planet", "105", "Kids", 0,
     ["Pip and Pebble", "Space Scouts", "Storytime", "Tiny Builders", "Animal Friends"]),
    (532, "Toon Box", "105", "Kids", 0,
     ["Captain Carrot", "Robo Pals", "The Sock Detectives", "Cloud Kingdom"]),
]
RICH_PROGRAMME_MINUTES = [30, 60, 30, 90, 60, 120, 30, 60]


def configure_port(port: int) -> None:
    global ASSET_BASE, ACTIVE_PORT
    ASSET_BASE = f"http://10.0.2.2:{port}/assets"
    ACTIVE_PORT = port


def rich_epg_id(stream_id: int) -> str:
    return f"fixture-rich-{stream_id}"


def rich_live_streams() -> list[dict[str, object]]:
    return [
        {
            "num": index + 2,
            "name": name,
            "stream_type": "live",
            "stream_id": stream_id,
            "stream_icon": f"{ASSET_BASE}/live-{stream_id}.svg",
            "epg_channel_id": rich_epg_id(stream_id),
            "category_id": category_id,
            "category_name": category_name,
            "container_extension": "ts",
            "tv_archive": archive,
            "tv_archive_duration": 2 if archive else 0,
            "is_adult": 0,
        }
        for index, (stream_id, name, category_id, category_name, archive, _titles) in enumerate(RICH_LIVE_CHANNELS)
    ]


def rich_xmltv(now: float | None = None) -> bytes:
    """A schedule from six hours ago to thirty hours ahead, on half-hour boundaries, so there is always a current
    and a next programme whenever the fixture is used."""
    current = int(now if now is not None else time.time())
    start = current - current % 1800 - 6 * 3600
    end = start + 36 * 3600
    stamp = lambda value: time.strftime("%Y%m%d%H%M%S +0000", time.gmtime(value))  # noqa: E731
    parts = ['<?xml version="1.0" encoding="UTF-8"?><tv>']
    for stream_id, name, *_rest in RICH_LIVE_CHANNELS:
        parts.append(f'<channel id="{rich_epg_id(stream_id)}"><display-name>{escape(name)}</display-name></channel>')
    for channel_index, (stream_id, _name, _cat, _cat_name, _archive, titles) in enumerate(RICH_LIVE_CHANNELS):
        cursor = start
        slot = channel_index
        while cursor < end:
            minutes = RICH_PROGRAMME_MINUTES[slot % len(RICH_PROGRAMME_MINUTES)]
            title = titles[slot % len(titles)]
            stop = min(cursor + minutes * 60, end)
            parts.append(
                f'<programme start="{stamp(cursor)}" stop="{stamp(stop)}" channel="{rich_epg_id(stream_id)}">'
                f'<title>{escape(title)}</title>'
                f'<desc>{escape(title)} on the fixture schedule, part {slot + 1}.</desc></programme>'
            )
            cursor = stop
            slot += 1
    parts.append("</tv>")
    return "".join(parts).encode("utf-8")


def live_streams() -> list[dict[str, object]]:
    return [
        {
            "num": 1,
            "name": "Fixture News",
            "stream_type": "live",
            "stream_id": 501,
            "stream_icon": f"{ASSET_BASE}/live.svg",
            "epg_channel_id": "fixture-news",
            "category_id": "101",
            "category_name": "Fixture Live",
            "container_extension": "ts",
            "tv_archive": 0,
            "is_adult": 0,
        },
    ]


def vod_streams() -> list[dict[str, object]]:
    streams = [
        {
            "num": 1,
            "name": "Fixture Movie One",
            "stream_type": "movie",
            "stream_id": 1001,
            "stream_icon": f"{ASSET_BASE}/movie-one.svg",
            "cover_big": f"{ASSET_BASE}/movie-one.svg",
            "added": "1704067200",
            "category_id": "201",
            "category_name": "Fixture Movies",
            "container_extension": "mp4",
            "rating": "8.4",
            "rating_5based": "4.2",
            "tmdb": "9001",
            "is_adult": 0,
        },
        {
            "num": 2,
            "name": "Fixture Movie Two",
            "stream_type": "movie",
            "stream_id": 1002,
            "stream_icon": f"{ASSET_BASE}/movie-two.svg",
            "cover_big": f"{ASSET_BASE}/movie-two.svg",
            "added": "1704153600",
            "category_id": "201",
            "category_name": "Fixture Movies",
            "container_extension": "mp4",
            "rating": "7.6",
            "rating_5based": "3.8",
            "tmdb": "9002",
            "is_adult": 0,
        },
    ]
    # Keep the first two named fixture entries stable for the detail/search
    # journey, then add a second category large enough to cross the Catalog's
    # 60-item selected-category page boundary.  The pagination names/category
    # deliberately omit "Fixture" so the five-result search assertion remains
    # focused on the acceptance entries above.
    for index in range(3, 64):
        streams.append(
            {
                "num": index,
                "name": f"Pagination Movie {index:02d}",
                "stream_type": "movie",
                "stream_id": 1000 + index,
                "stream_icon": f"{ASSET_BASE}/movie-two.svg",
                "cover_big": f"{ASSET_BASE}/movie-two.svg",
                "added": str(1704000000 - index),
                "category_id": "202",
                "category_name": "Pagination Movies",
                "container_extension": "mp4",
                "rating": "5.0",
                "rating_5based": "2.5",
                "tmdb": str(9000 + index),
                "is_adult": 0,
            }
        )
    return streams


def series_streams() -> list[dict[str, object]]:
    streams = [
        {
            "series_id": 2001,
            "name": "Fixture Series One",
            "cover": f"{ASSET_BASE}/series-one.svg",
            "cover_big": f"{ASSET_BASE}/series-one.svg",
            "movie_image": f"{ASSET_BASE}/series-one.svg",
            "plot": "A deterministic series fixture for Catalog acceptance journeys.",
            "description": "A deterministic series fixture for Catalog acceptance journeys.",
            "cast": "Fixture Actor",
            "director": "Fixture Director",
            "genre": "Drama",
            "releaseDate": "2024-01-01",
            "rating": "8.1",
            "rating_5based": "4.0",
            "category_id": "301",
            "category_name": "Fixture Series",
            "last_modified": "1704067200",
            "is_adult": 0,
        },
        {
            "series_id": 2002,
            "name": "Fixture Series Two",
            "cover": f"{ASSET_BASE}/series-two.svg",
            "cover_big": f"{ASSET_BASE}/series-two.svg",
            "movie_image": f"{ASSET_BASE}/series-two.svg",
            "plot": "A second deterministic series fixture.",
            "description": "A second deterministic series fixture.",
            "genre": "Comedy",
            "releaseDate": "2024-02-01",
            "rating": "7.4",
            "rating_5based": "3.7",
            "category_id": "301",
            "category_name": "Fixture Series",
            "last_modified": "1706745600",
            "is_adult": 0,
        },
    ]
    for index in range(3, 64):
        streams.append(
            {
                "series_id": 2000 + index,
                "name": f"Pagination Series {index:02d}",
                "cover": f"{ASSET_BASE}/series-two.svg",
                "cover_big": f"{ASSET_BASE}/series-two.svg",
                "movie_image": f"{ASSET_BASE}/series-two.svg",
                "plot": "A deterministic series pagination fixture.",
                "description": "A deterministic series pagination fixture.",
                "genre": "Drama",
                "releaseDate": "2023-01-01",
                "rating": "5.0",
                "rating_5based": "2.5",
                "category_id": "302",
                "category_name": "Pagination Series",
                "last_modified": str(1704000000 - index),
                "is_adult": 0,
            }
        )
    return streams


# --- Large-provider mode (``--scale``) -------------------------------------------------------------------------------
# Opt-in synthetic catalog used to reproduce slow refreshes. Item ``i`` of a kind lives in category ``i % categories``,
# ids are stable (base + i), and names change per generation (see ``--rename-every`` / ``--drop-every``).
SCALE: dict[str, int] | None = None
RENAME_EVERY = 0
DROP_EVERY = 0
GENERATION = 0
EPG_PROGRAMMES = 0
LIVE_CATEGORY_BASE = 100_000
VOD_CATEGORY_BASE = 200_000
SERIES_CATEGORY_BASE = 300_000
LIVE_ID_BASE = 1_000_000
VOD_ID_BASE = 2_000_000
SERIES_ID_BASE = 3_000_000
SCALE_KEYS = ("channels", "movies", "series", "categories")
_CACHE_LIMIT_BYTES = 256 * 1024 * 1024
_encoded_cache: dict[tuple[str, str | None, int], bytes] = {}
_encoded_cache_bytes = 0
_cache_lock = threading.Lock()


def parse_scale(text: str) -> dict[str, int]:
    scale: dict[str, int] = {}
    for part in text.split(","):
        key, sep, value = part.strip().partition("=")
        if not sep or key not in SCALE_KEYS or not value.isdigit():
            raise ValueError(f"bad --scale entry {part!r}; expected key=N with key in {', '.join(SCALE_KEYS)}")
        scale[key] = int(value)
    return scale


def configure_scale(
    scale: dict[str, int] | None,
    rename_every: int = 0,
    drop_every: int = 0,
    generation: int = 0,
    epg_programmes: int = 0,
) -> None:
    """Enables (or with ``None`` disables) large-provider mode. Missing keys default to zero items / one category."""
    global SCALE, RENAME_EVERY, DROP_EVERY, GENERATION, EPG_PROGRAMMES
    EPG_PROGRAMMES = epg_programmes
    SCALE = None if scale is None else {
        "channels": scale.get("channels", 0),
        "movies": scale.get("movies", 0),
        "series": scale.get("series", 0),
        "categories": max(scale.get("categories", 1), 1),
    }
    RENAME_EVERY = rename_every
    DROP_EVERY = drop_every
    set_generation(generation)


def set_generation(generation: int) -> None:
    global GENERATION, _encoded_cache_bytes
    with _cache_lock:
        GENERATION = generation
        _encoded_cache.clear()
        _encoded_cache_bytes = 0


def next_generation() -> int:
    set_generation(GENERATION + 1)
    return GENERATION


def _scaled_category_list(base: int, label: str) -> list[dict[str, object]]:
    assert SCALE is not None
    return [
        {"category_id": str(base + k), "category_name": f"{label} Category {k:04d}", "parent_id": 0, "is_adult": 0}
        for k in range(SCALE["categories"])
    ]


def _scaled_indices(count: int, base_category: int, query: dict[str, list[str]]) -> range:
    """Indices of one kind, restricted to the requested category when ``category_id`` is present."""
    assert SCALE is not None
    categories = SCALE["categories"]
    raw = query.get("category_id", [None])[0]
    if raw in (None, "", "0"):
        return range(count)
    try:
        k = int(raw) - base_category
    except ValueError:
        return range(0)
    return range(k, count, categories) if 0 <= k < categories else range(0)


def _present(index: int) -> bool:
    return not (GENERATION > 0 and DROP_EVERY > 0 and index % DROP_EVERY == 0)


def _scaled_name(label: str, index: int) -> str:
    name = f"{label} {index:06d}"
    if GENERATION > 0 and RENAME_EVERY > 0 and index % RENAME_EVERY == 0:
        name += f" (v{GENERATION})"
    return name


def scaled_live_row(index: int) -> dict[str, object]:
    assert SCALE is not None
    k = index % SCALE["categories"]
    return {
        "num": index + 1,
        "name": _scaled_name("Channel", index),
        "stream_type": "live",
        "stream_id": LIVE_ID_BASE + index,
        "stream_icon": f"{ASSET_BASE}/live.svg",
        "epg_channel_id": scaled_epg_id(index),
        "category_id": str(LIVE_CATEGORY_BASE + k),
        "category_name": f"Live Category {k:04d}",
        "container_extension": "ts",
        "tv_archive": 0,
        "is_adult": 0,
    }


def scaled_vod_row(index: int) -> dict[str, object]:
    assert SCALE is not None
    k = index % SCALE["categories"]
    return {
        "num": index + 1,
        "name": _scaled_name("Movie", index),
        "stream_type": "movie",
        "stream_id": VOD_ID_BASE + index,
        "stream_icon": f"{ASSET_BASE}/movie-two.svg",
        "cover_big": f"{ASSET_BASE}/movie-two.svg",
        "added": str(1704067200 - index),
        "category_id": str(VOD_CATEGORY_BASE + k),
        "category_name": f"Movie Category {k:04d}",
        "container_extension": "mp4",
        "rating": "5.0",
        "rating_5based": "2.5",
        "tmdb": str(100000 + index),
        "is_adult": 0,
    }


def scaled_series_row(index: int) -> dict[str, object]:
    assert SCALE is not None
    k = index % SCALE["categories"]
    return {
        "series_id": SERIES_ID_BASE + index,
        "name": _scaled_name("Series", index),
        "cover": f"{ASSET_BASE}/series-two.svg",
        "cover_big": f"{ASSET_BASE}/series-two.svg",
        "movie_image": f"{ASSET_BASE}/series-two.svg",
        "plot": "A deterministic series scale fixture.",
        "description": "A deterministic series scale fixture.",
        "genre": "Drama",
        "releaseDate": "2023-01-01",
        "rating": "5.0",
        "rating_5based": "2.5",
        "category_id": str(SERIES_CATEGORY_BASE + k),
        "category_name": f"Series Category {k:04d}",
        "last_modified": str(1704000000 - index),
        "is_adult": 0,
    }


def scaled_rows(action: str, query: dict[str, list[str]]) -> list[dict[str, object]]:
    assert SCALE is not None
    if action == "get_live_streams":
        indices, builder = _scaled_indices(SCALE["channels"], LIVE_CATEGORY_BASE, query), scaled_live_row
    elif action == "get_vod_streams":
        indices, builder = _scaled_indices(SCALE["movies"], VOD_CATEGORY_BASE, query), scaled_vod_row
    else:
        indices, builder = _scaled_indices(SCALE["series"], SERIES_CATEGORY_BASE, query), scaled_series_row
    return [builder(i) for i in indices if _present(i)]


def _in_scaled_range(item_id: int, base: int, count: int) -> bool:
    return SCALE is not None and base <= item_id < base + count


def scaled_category_name(label: str, index: int) -> str:
    assert SCALE is not None
    return f"{label} Category {index % SCALE['categories']:04d}"


def scaled_epg_id(index: int) -> str:
    return f"fixture-ch-{index:06d}"


def _xmltv_stamp(value: float) -> str:
    return time.strftime("%Y%m%d%H%M%S +0000", time.gmtime(value))


def _epg_start(now: float) -> int:
    start = int(now) - 12 * 3600
    return start - start % 1800


def scaled_xmltv_chunks(now: float | None = None):
    """Yields the scaled guide as XML text chunks: every present channel, then ``EPG_PROGRAMMES`` 30-minute
    programmes per channel starting 12h before ``now``. Never holds more than a few thousand programmes."""
    assert SCALE is not None
    start = _epg_start(now if now is not None else time.time())
    fragments = [
        (
            f'<programme start="{_xmltv_stamp(start + j * 1800)}" stop="{_xmltv_stamp(start + (j + 1) * 1800)}" channel="',
            f'"><title>Programme {j:04d}</title></programme>',
        )
        for j in range(EPG_PROGRAMMES)
    ]
    present = [i for i in range(SCALE["channels"]) if _present(i)]
    yield '<?xml version="1.0" encoding="UTF-8"?><tv>'
    for offset in range(0, len(present), 2000):
        yield "".join(
            f'<channel id="{scaled_epg_id(i)}"><display-name>{_scaled_name("Channel", i)}</display-name></channel>'
            for i in present[offset:offset + 2000]
        )
    for offset in range(0, len(present), 50):
        parts = []
        for i in present[offset:offset + 50]:
            cid = scaled_epg_id(i)
            parts.extend(head + cid + tail for head, tail in fragments)
        yield "".join(parts)
    yield "</tv>"


def scaled_short_epg(query: dict[str, list[str]], limit_default: int = 4) -> dict[str, object]:
    """A few programmes (starting with the one airing now) for a scaled live stream id."""
    try:
        stream_id = int(query.get("stream_id", ["0"])[0])
        limit = int(query.get("limit", [str(limit_default)])[0])
    except ValueError:
        return {"epg_listings": []}
    index = stream_id - LIVE_ID_BASE
    if SCALE is None or EPG_PROGRAMMES <= 0 or not 0 <= index < SCALE["channels"]:
        return {"epg_listings": []}
    start = _epg_start(time.time())
    first = min(24, EPG_PROGRAMMES - 1)  # the slot airing now when the guide has the full 12h lead-in
    listings = []
    for j in range(first, min(first + max(limit, 0), EPG_PROGRAMMES)):
        begin = start + j * 1800
        title = base64.b64encode(f"Programme {j:04d}".encode()).decode()
        listings.append({
            "id": str(index * 1000 + j),
            "epg_id": scaled_epg_id(index),
            "title": title,
            "lang": "en",
            "start": time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(begin)),
            "end": time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(begin + 1800)),
            "description": "",
            "channel_id": scaled_epg_id(index),
            "start_timestamp": str(begin),
            "stop_timestamp": str(begin + 1800),
            "now_playing": 1 if j == first else 0,
            "has_archive": 0,
        })
    return {"epg_listings": listings}


def scaled_m3u_chunks(host: str, username: str, password: str, live_extension: str = "ts"):
    """Yields an Xtream-style ``m3u_plus`` playlist of the scaled catalog: live, then movies, then series."""
    assert SCALE is not None
    base = f"http://{host}"
    yield "#EXTM3U\n"
    kinds = (
        ("live", SCALE["channels"], "Channel", "Live", LIVE_ID_BASE, live_extension),
        ("movie", SCALE["movies"], "Movie", "Movie", VOD_ID_BASE, "mp4"),
        ("series", SCALE["series"], "Series", "Series", SERIES_ID_BASE, "mp4"),
    )
    for kind, count, label, category_label, id_base, extension in kinds:
        for offset in range(0, count, 2000):
            lines = []
            for i in range(offset, min(offset + 2000, count)):
                if not _present(i):
                    continue
                name = _scaled_name(label, i)
                tvg_id = scaled_epg_id(i) if kind == "live" else ""
                icon = f"{ASSET_BASE}/live.svg" if kind == "live" else f"{ASSET_BASE}/movie-two.svg"
                lines.append(
                    f'#EXTINF:-1 tvg-id="{tvg_id}" tvg-name="{name}" tvg-logo="{icon}" '
                    f'group-title="{scaled_category_name(category_label, i)}",{name}\n'
                    f"{base}/{kind}/{username}/{password}/{id_base + i}.{extension}\n"
                )
            yield "".join(lines)


def movie_info(stream_id: int) -> dict[str, object]:
    if SCALE is not None and _in_scaled_range(stream_id, VOD_ID_BASE, SCALE["movies"]):
        stream = scaled_vod_row(stream_id - VOD_ID_BASE)
    else:
        stream = next(item for item in vod_streams() if item["stream_id"] == stream_id)
    return {
        "info": {
            "movie_image": stream["stream_icon"],
            "tmdb_id": int(stream["tmdb"]),
            "plot": "A deterministic movie fixture for Catalog acceptance journeys.",
            "cast": "Fixture Actor, Fixture Actor Two",
            "director": "Fixture Director",
            "genre": "Adventure",
            "releasedate": "2024-01-01",
            "rating": stream["rating"],
            "rating_5based": stream["rating_5based"],
            "duration_secs": 5400,
            "duration": "1h 30m",
            "backdrop_path": [stream["cover_big"]],
            "youtube_trailer": "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        },
        "movie_data": {
            "stream_id": stream_id,
            "name": stream["name"],
            "added": stream["added"],
            "category_id": stream["category_id"],
            "container_extension": "mp4",
            "direct_source": "",
            "tmdb": stream["tmdb"],
            "is_adult": 0,
        },
    }


def series_info(series_id: int) -> dict[str, object]:
    if SCALE is not None and _in_scaled_range(series_id, SERIES_ID_BASE, SCALE["series"]):
        series = scaled_series_row(series_id - SERIES_ID_BASE)
    else:
        series = next(item for item in series_streams() if item["series_id"] == series_id)
    return {
        "info": series,
        "seasons": [
            {
                "season_number": 1,
                "name": "Season 1",
                "cover": series["cover"],
                "air_date": "2024-01-01",
                "episode_count": 2,
            },
        ],
        "episodes": {
            "1": [
                {
                    "id": str(series_id * 10 + 1),
                    "episode_num": 1,
                    "title": f"{series['name']} - Pilot",
                    "container_extension": "mp4",
                    "added": "1704067200",
                    "season": 1,
                    "direct_source": "",
                    "info": {
                        "movie_image": series["cover"],
                        "plot": "The first fixture episode.",
                        "releasedate": "2024-01-01",
                        "duration_secs": 1800,
                        "duration": "30m",
                        "name": f"{series['name']} - Pilot",
                    },
                },
                {
                    "id": str(series_id * 10 + 2),
                    "episode_num": 2,
                    "title": f"{series['name']} - Second Signal",
                    "container_extension": "mp4",
                    "added": "1704153600",
                    "season": 1,
                    "direct_source": "",
                    "info": {
                        "movie_image": series["cover"],
                        "plot": "The second fixture episode.",
                        "releasedate": "2024-01-02",
                        "duration_secs": 1800,
                        "duration": "30m",
                        "name": f"{series['name']} - Second Signal",
                    },
                },
            ],
        },
    }


def payload(action: str | None, query: dict[str, list[str]]) -> object:
    if action is None:
        return {
            "user_info": {
                "username": "fixture",
                "password": "fixture",
                "auth": 1,
                "status": "Active",
                "exp_date": "4102444800",
                "is_trial": "0",
                "active_cons": "0",
                "created_at": "1704067200",
                "max_connections": "1",
                "allowed_output_formats": ["mp4", "ts"],
            },
            "server_info": {
                "url": "10.0.2.2",
                "port": str(ACTIVE_PORT),
                "server_protocol": "http",
                "api_version": "1.0",
                "timezone": "UTC",
                "timestamp_now": int(time.time()),
                "time_now": "2024-01-01 00:00:00",
            },
        }
    if SCALE is not None:
        if action == "get_live_categories":
            return _scaled_category_list(LIVE_CATEGORY_BASE, "Live")
        if action == "get_vod_categories":
            return _scaled_category_list(VOD_CATEGORY_BASE, "Movie")
        if action == "get_series_categories":
            return _scaled_category_list(SERIES_CATEGORY_BASE, "Series")
        if action in {"get_live_streams", "get_vod_streams", "get_series"}:
            return scaled_rows(action, query)
    if action == "get_live_categories":
        return copy.deepcopy(LIVE_CATEGORIES + (RICH_LIVE_CATEGORIES if RICH_LIVE else []))
    if action == "get_live_streams":
        return live_streams() + (rich_live_streams() if RICH_LIVE else [])
    if action == "get_vod_categories":
        return copy.deepcopy(VOD_CATEGORIES)
    if action == "get_vod_streams":
        return vod_streams()
    if action == "get_vod_info":
        return movie_info(int(query.get("vod_id", ["1001"])[0]))
    if action == "get_series_categories":
        return copy.deepcopy(SERIES_CATEGORIES)
    if action == "get_series":
        return series_streams()
    if action == "get_series_info":
        return series_info(int(query.get("series_id", ["2001"])[0]))
    if action in {"get_short_epg", "get_simple_data_table", "get_simple_data_table_by_stream_id"}:
        if SCALE is not None and EPG_PROGRAMMES > 0:
            return scaled_short_epg(query, 4 if action == "get_short_epg" else 8)
        return {"epg_listings": []}
    return []


def encoded_payload(action: str | None, query: dict[str, list[str]]) -> bytes:
    """JSON bytes for a player_api response; large scaled listings are cached per (action, category, generation)."""
    global _encoded_cache_bytes
    cacheable = SCALE is not None and action in {"get_live_streams", "get_vod_streams", "get_series"}
    if not cacheable:
        return json.dumps(payload(action, query), separators=(",", ":")).encode("utf-8")
    key = (action or "", query.get("category_id", [None])[0], GENERATION)
    with _cache_lock:
        cached = _encoded_cache.get(key)
    if cached is not None:
        return cached
    body = json.dumps(payload(action, query), separators=(",", ":")).encode("utf-8")
    with _cache_lock:
        if key[2] == GENERATION:
            if _encoded_cache_bytes + len(body) > _CACHE_LIMIT_BYTES:
                _encoded_cache.clear()
                _encoded_cache_bytes = 0
            _encoded_cache[key] = body
            _encoded_cache_bytes += len(body)
    return body


def _generation_state_path(port: int) -> str:
    return os.path.join(tempfile.gettempdir(), f"catalog_xtream_fixture_generation_{port}.txt")


class Handler(BaseHTTPRequestHandler):
    server_version = "StreamVaultCatalogFixture/1.0"

    def send_streamed_text(self, content_type: str, chunks) -> None:
        """Streams generated text without Content-Length (the body ends when the connection closes, which the app's
        OkHttp client and its XMLTV/M3U importers accept). Gzip-compresses on the fly when the client allows it."""
        gzip_ok = "gzip" in self.headers.get("Accept-Encoding", "").lower()
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        if gzip_ok:
            self.send_header("Content-Encoding", "gzip")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True
        compressor = zlib.compressobj(6, zlib.DEFLATED, 31) if gzip_ok else None
        try:
            for chunk in chunks:
                data = chunk.encode("utf-8")
                if compressor is not None:
                    data = compressor.compress(data)
                if data:
                    self.wfile.write(data)
            if compressor is not None:
                self.wfile.write(compressor.flush())
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass

    def log_message(self, fmt: str, *args: object) -> None:
        sys.stderr.write("[catalog-fixture] " + (fmt % args) + "\n")

    def do_GET(self) -> None:  # noqa: N802 (BaseHTTPRequestHandler API)
        parsed = urlparse(self.path)
        if parsed.path == "/player_api.php":
            query = parse_qs(parsed.query)
            action = query.get("action", [None])[0]
            action_name = action or "authenticate"
            self.log_message("action=%s", action_name)
            body = encoded_payload(action, query)
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            view = memoryview(body)
            try:
                for offset in range(0, len(view), 1 << 20):
                    self.wfile.write(view[offset:offset + (1 << 20)])
            except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
                pass
            return
        if parsed.path == "/fixture/next-generation":
            body = json.dumps({"generation": next_generation()}).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        # /playlist.m3u serves the same playlist at a plain path, so the app imports it as an M3U
        # provider instead of recognising an Xtream get.php link.
        if parsed.path in ("/get.php", "/playlist.m3u") and SCALE is not None:
            query = parse_qs(parsed.query)
            self.log_message("m3u output=%s", query.get("output", ["ts"])[0])
            extension = "m3u8" if query.get("output", ["ts"])[0] == "m3u8" else "ts"
            host = self.headers.get("Host") or f"10.0.2.2:{ACTIVE_PORT}"
            self.send_streamed_text(
                "audio/x-mpegurl",
                scaled_m3u_chunks(
                    host, query.get("username", ["fixture"])[0], query.get("password", ["fixture"])[0], extension
                ),
            )
            return
        if parsed.path == "/xmltv.php" and SCALE is not None and EPG_PROGRAMMES > 0:
            self.log_message("xmltv scaled programmes=%d", EPG_PROGRAMMES)
            self.send_streamed_text("application/xml", scaled_xmltv_chunks())
            return
        if parsed.path == "/xmltv.php":
            self.log_message("xmltv")
            body = rich_xmltv() if RICH_LIVE else b"<?xml version=\"1.0\" encoding=\"UTF-8\"?><tv></tv>"
            self.send_response(200)
            self.send_header("Content-Type", "application/xml")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if RICH_LIVE and parsed.path.startswith("/live/") and self.stream_live_test_pattern():
            return
        if parsed.path.startswith(("/movie/", "/series/")):
            path_parts = parsed.path.strip("/").split("/")
            if len(path_parts) == 4 and path_parts[3].endswith(".mp4"):
                self.log_message("media=%s", path_parts[0])
                if MEDIA_FILE is not None:
                    self.send_media_file()
                    return
                body = MEDIA_BYTES
                self.send_response(200)
                self.send_header("Content-Type", "video/mp4")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)
                return
        if parsed.path.startswith("/assets/"):
            label = parsed.path.rsplit("/", 1)[-1].replace(".svg", "").replace("-", " ").title()
            body = (
                "<svg xmlns='http://www.w3.org/2000/svg' width='320' height='480'>"
                "<rect width='100%' height='100%' fill='#283044'/>"
                f"<text x='20' y='240' fill='white' font-size='24'>{label}</text></svg>"
            ).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "image/svg+xml")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        self.send_response(404)
        self.end_headers()

    def send_media_file(self) -> None:
        """Serves the opt-in playable file (``--media-file``) with byte ranges, so players can seek in it."""
        size = len(MEDIA_FILE or b"")
        start, end = 0, size - 1
        ranged = False
        header = self.headers.get("Range", "")
        if header.startswith("bytes="):
            first, _, last = header[len("bytes="):].partition("-")
            try:
                if first:
                    start = int(first)
                    end = min(int(last), size - 1) if last else size - 1
                elif last:
                    start = max(size - int(last), 0)
                ranged = True
            except ValueError:
                ranged = False
        if ranged and (start >= size or start > end):
            self.send_response(416)
            self.send_header("Content-Range", f"bytes */{size}")
            self.end_headers()
            return
        body = (MEDIA_FILE or b"")[start:end + 1]
        self.send_response(206 if ranged else 200)
        self.send_header("Content-Type", "video/mp4")
        self.send_header("Accept-Ranges", "bytes")
        if ranged:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass

    def stream_live_test_pattern(self) -> bool:
        """Streams a generated test pattern as live MPEG-TS until the client disconnects. Needs ffmpeg on PATH."""
        ffmpeg = shutil.which("ffmpeg")
        if ffmpeg is None:
            return False
        self.log_message("media=live")
        process = subprocess.Popen(
            [
                ffmpeg, "-hide_banner", "-loglevel", "error", "-re",
                "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=25",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                "-c:v", "libx264", "-preset", "ultrafast", "-tune", "zerolatency", "-pix_fmt", "yuv420p",
                "-g", "50", "-b:v", "800k", "-c:a", "aac", "-b:a", "96k", "-f", "mpegts", "pipe:1",
            ],
            stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL,
        )
        try:
            self.send_response(200)
            self.send_header("Content-Type", "video/mp2t")
            self.send_header("Connection", "close")
            self.end_headers()
            while True:
                chunk = process.stdout.read(188 * 64) if process.stdout else b""
                if not chunk:
                    break
                self.wfile.write(chunk)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass
        finally:
            process.kill()
            process.wait()
        return True


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=DEFAULT_PORT)
    parser.add_argument(
        "--rich-live",
        action="store_true",
        help="add live categories, channels, a rolling schedule and a generated live stream (needs ffmpeg)",
    )
    parser.add_argument(
        "--media-file",
        help="serve this playable .mp4 for every movie and episode instead of placeholder bytes",
    )
    parser.add_argument(
        "--scale",
        help="impersonate a large provider, e.g. channels=60000,movies=150000,series=40000,categories=300 "
        "(each key optional; categories applies to live, VOD and series alike)",
    )
    parser.add_argument(
        "--rename-every", type=int, default=0,
        help="with --scale: from generation 1 on, rename every Nth item with a ' (v<generation>)' suffix",
    )
    parser.add_argument(
        "--drop-every", type=int, default=0,
        help="with --scale: from generation 1 on, omit every Mth item",
    )
    parser.add_argument(
        "--epg-programmes", type=int, default=0,
        help="with --scale: serve a streamed xmltv.php with this many 30-minute programmes per scaled channel "
        "(starting 12h ago); 0 keeps the empty guide",
    )
    parser.add_argument(
        "--generation", type=int,
        help="with --scale: start at this generation instead of the persisted restart counter",
    )
    args = parser.parse_args()
    configure_port(args.port)
    global RICH_LIVE, MEDIA_FILE
    RICH_LIVE = args.rich_live
    if args.scale:
        try:
            scale = parse_scale(args.scale)
        except ValueError as error:
            parser.error(str(error))
        # The generation survives restarts through a small state file: first start is 0, each restart adds one.
        state_path = _generation_state_path(args.port)
        if args.generation is not None:
            generation = args.generation
        else:
            try:
                with open(state_path) as state:
                    generation = int(state.read().strip()) + 1
            except (OSError, ValueError):
                generation = 0
        with open(state_path, "w") as state:
            state.write(str(generation))
        configure_scale(scale, args.rename_every, args.drop_every, generation, args.epg_programmes)
        print(f"Large provider mode: {SCALE}, generation {GENERATION}", flush=True)
    if args.media_file:
        with open(args.media_file, "rb") as media:
            MEDIA_FILE = media.read()
    server = ThreadingHTTPServer(("0.0.0.0", args.port), Handler)
    print(f"Catalog Xtream fixture listening on 0.0.0.0:{args.port}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
