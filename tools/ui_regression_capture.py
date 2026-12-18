"""Screenshot baseline and pixel comparison for the phone experience work.

The phone plan (docs/phone-experience-plan.md, section 4.3) promises that TV
output does not change.  This tool is the proof: it walks a fixed journey on an
emulator, saves one screenshot per step and theme, and compares two such runs
pixel by pixel outside a small set of masked rectangles.

It follows ``catalog_connected_validation.py``: production activity, UIAutomator
dumps and input events only.  Start ``catalog_xtream_fixture.py`` and install a
debug APK built with the fixture provider in ``local.properties`` first.

    python tools/ui_regression_capture.py capture --profile tv \
        --serial emulator-5562 --expect-avd Claude_TvAudit --out build/ui-regression/tv-a
    python tools/ui_regression_capture.py compare \
        --baseline build/ui-regression/tv-a --candidate build/ui-regression/tv-b

``--expect-avd`` is required.  The run stops unless the emulator behind
``--serial`` reports that AVD name, so a capture can never drive an emulator
that someone else is using.

Only the standard library is used.  Frames are read raw from ``screencap`` and
written as PNG with filter type 0, which is also the only PNG this tool reads.
"""

from __future__ import annotations

import argparse
import json
import re
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zlib
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Sequence

DEFAULT_PACKAGE = "com.streamvault.app.debug"
DEFAULT_ACTIVITY = "com.streamvault.app.MainActivity"
DEFAULT_THEMES = ("classic_blue", "light", "amoled_black")
THEME_LABELS = {
    "classic_blue": "Classic blue",
    "m3_purple": "M3 purple",
    "light": "Light",
    "forest": "Forest",
    "sunset": "Sunset",
    "ocean": "Ocean",
    "rose": "Rose",
    "amoled_black": "AMOLED black",
    "vintage": "Vintage",
}
PROFILES = ("tv", "phone-portrait", "phone-landscape")
STABLE_ATTEMPTS = 12
STABLE_INTERVAL_SECONDS = 0.5
TRANSPORT_RETRIES = 5
TRANSPORT_ERRORS = ("not found", "device offline", "closed", "no devices")
Rect = tuple[int, int, int, int]


class CaptureError(RuntimeError):
    """Raised when a journey step cannot reach or prove its screen."""


# --------------------------------------------------------------------------- frames


@dataclass
class Frame:
    width: int
    height: int
    rgba: bytes

    def masked(self, rects: Sequence[Rect]) -> bytes:
        """Return the pixels with every masked rectangle zeroed."""

        if not rects:
            return self.rgba
        data = bytearray(self.rgba)
        for left, top, right, bottom in rects:
            left, right = max(0, left), min(self.width, right)
            top, bottom = max(0, top), min(self.height, bottom)
            if right <= left or bottom <= top:
                continue
            blank = bytes((right - left) * 4)
            for row in range(top, bottom):
                start = (row * self.width + left) * 4
                data[start:start + len(blank)] = blank
        return bytes(data)


def parse_raw_screencap(data: bytes) -> Frame:
    """Parse ``adb exec-out screencap`` output (12 or 16 byte header, RGBA_8888)."""

    if len(data) < 16:
        raise CaptureError("screencap returned no frame")
    width, height, pixel_format = struct.unpack_from("<III", data, 0)
    size = width * height * 4
    header = len(data) - size
    if pixel_format != 1 or header not in (12, 16):
        raise CaptureError(
            f"unexpected screencap frame: {width}x{height} format={pixel_format} bytes={len(data)}"
        )
    return Frame(width, height, data[header:])


def _png_chunk(kind: bytes, payload: bytes) -> bytes:
    return struct.pack(">I", len(payload)) + kind + payload + struct.pack(">I", zlib.crc32(kind + payload))


def write_png(frame: Frame, path: Path) -> None:
    stride = frame.width * 4
    rows = b"".join(
        b"\x00" + frame.rgba[offset:offset + stride] for offset in range(0, len(frame.rgba), stride)
    )
    header = struct.pack(">IIBBBBB", frame.width, frame.height, 8, 6, 0, 0, 0)
    path.write_bytes(
        b"\x89PNG\r\n\x1a\n"
        + _png_chunk(b"IHDR", header)
        + _png_chunk(b"IDAT", zlib.compress(rows, 6))
        + _png_chunk(b"IEND", b"")
    )


def read_png(path: Path) -> Frame:
    data = path.read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise CaptureError(f"{path} is not a PNG")
    offset = 8
    width = height = 0
    compressed = bytearray()
    while offset < len(data):
        (length,) = struct.unpack_from(">I", data, offset)
        kind = data[offset + 4:offset + 8]
        payload = data[offset + 8:offset + 8 + length]
        offset += 12 + length
        if kind == b"IHDR":
            width, height, depth, colour, _, _, interlace = struct.unpack(">IIBBBBB", payload)
            if (depth, colour, interlace) != (8, 6, 0):
                raise CaptureError(f"{path} was not written by this tool")
        elif kind == b"IDAT":
            compressed += payload
    rows = zlib.decompress(bytes(compressed))
    stride = width * 4
    pixels = bytearray()
    for row in range(height):
        start = row * (stride + 1)
        if rows[start] != 0:
            raise CaptureError(f"{path} was not written by this tool")
        pixels += rows[start + 1:start + 1 + stride]
    return Frame(width, height, bytes(pixels))


@dataclass
class Difference:
    pixels: int
    bounds: Rect


def compare_frames(first: Frame, second: Frame, rects: Sequence[Rect]) -> Difference | None:
    """Return where two frames differ outside ``rects``, or ``None`` when they match."""

    if (first.width, first.height) != (second.width, second.height):
        return Difference(first.width * first.height, (0, 0, first.width, first.height))
    a, b = first.masked(rects), second.masked(rects)
    if a == b:
        return None
    stride = first.width * 4
    count = 0
    left, top, right, bottom = first.width, first.height, 0, 0
    for row in range(first.height):
        start = row * stride
        row_a, row_b = a[start:start + stride], b[start:start + stride]
        if row_a == row_b:
            continue
        top, bottom = min(top, row), max(bottom, row + 1)
        for column in range(first.width):
            if row_a[column * 4:column * 4 + 4] != row_b[column * 4:column * 4 + 4]:
                count += 1
                left, right = min(left, column), max(right, column + 1)
    return Difference(count, (left, top, right, bottom))


def write_diff_png(first: Frame, second: Frame, rects: Sequence[Rect], path: Path) -> None:
    """Write the candidate dimmed, with differing pixels in magenta."""

    a, b = first.masked(rects), second.masked(rects)
    out = bytearray(len(b))
    for index in range(0, len(b), 4):
        if a[index:index + 4] != b[index:index + 4]:
            out[index:index + 4] = b"\xff\x00\xff\xff"
        else:
            out[index] = b[index] // 3
            out[index + 1] = b[index + 1] // 3
            out[index + 2] = b[index + 2] // 3
            out[index + 3] = 255
    write_png(Frame(second.width, second.height, bytes(out)), path)


# --------------------------------------------------------------------------- device


def parse_bounds(value: str) -> Rect | None:
    match = re.fullmatch(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", value.strip())
    return tuple(int(part) for part in match.groups()) if match else None  # type: ignore[return-value]


def node_labels(element: ET.Element) -> set[str]:
    """Text, content description and StreamVault test tag of one node."""

    values = {(element.attrib.get("text") or "").strip(), (element.attrib.get("content-desc") or "").strip()}
    tag = (element.attrib.get("resource-id") or "").strip()
    if tag.startswith("streamvault."):
        values.add(tag)
    values.discard("")
    return values


class Device:
    def __init__(self, adb: str, serial: str, package: str, activity: str, timeout: float):
        self.adb = adb
        self.serial = serial
        self.package = package
        self.activity = activity
        self.timeout = timeout
        self._remote_dump = "/sdcard/streamvault_ui_regression.xml"

    def _run(self, *arguments: str, timeout: float = 60.0, binary: bool = False):
        details = ""
        for attempt in range(TRANSPORT_RETRIES):
            completed = subprocess.run(
                [self.adb, "-s", self.serial, *arguments], check=False, capture_output=True, timeout=timeout
            )
            if completed.returncode == 0:
                return completed.stdout if binary else completed.stdout.decode("utf-8", "replace")
            details = (completed.stderr or completed.stdout).decode("utf-8", "replace").strip()
            # The adb server is shared: a transport can drop for a moment without the command having run.
            if not any(marker in details for marker in TRANSPORT_ERRORS):
                break
            time.sleep(2.0 * (attempt + 1))
        raise CaptureError(f"adb {' '.join(arguments)} failed: {details}")

    def shell(self, *arguments: str, timeout: float = 60.0) -> str:
        return self._run("shell", *arguments, timeout=timeout)

    def avd_name(self) -> str:
        lines = self._run("emu", "avd", "name").splitlines()
        return lines[0].strip() if lines else ""

    def key(self, keycode: str, times: int = 1) -> None:
        if times > 0:
            self.shell("input", "keyevent", *([keycode] * times))

    def tap(self, x: int, y: int) -> None:
        self.shell("input", "tap", str(x), str(y))

    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration_ms: int = 400) -> None:
        self.shell("input", "swipe", str(x1), str(y1), str(x2), str(y2), str(duration_ms))

    def size(self) -> tuple[int, int]:
        frame = self.frame()
        return frame.width, frame.height

    def frame(self) -> Frame:
        return parse_raw_screencap(self._run("exec-out", "screencap", binary=True))

    def dump(self) -> ET.Element:
        last_error = ""
        for _ in range(4):
            try:
                self.shell("uiautomator", "dump", self._remote_dump)
                xml = self._run("exec-out", "cat", self._remote_dump)
                return ET.fromstring(xml)
            except (CaptureError, ET.ParseError) as exc:
                last_error = str(exc)
                time.sleep(0.5)
        raise CaptureError(f"could not read a UI dump: {last_error}")

    def labels(self) -> set[str]:
        values: set[str] = set()
        for element in self.dump().iter("node"):
            values |= node_labels(element)
        return values

    def wait_for(self, required: Sequence[str], forbidden: Sequence[str] = (), timeout: float | None = None) -> None:
        deadline = time.monotonic() + (timeout or self.timeout)
        labels: set[str] = set()
        while time.monotonic() < deadline:
            labels = self.labels()
            if all(item in labels for item in required) and not any(item in labels for item in forbidden):
                return
            time.sleep(0.5)
        missing = [item for item in required if item not in labels]
        present = [item for item in forbidden if item in labels]
        seen = sorted(labels)[:25]
        raise CaptureError(f"screen not reached; missing={missing} unexpected={present} on screen={seen}")

    def find(self, label: str) -> Rect | None:
        """Bounds of the nearest clickable or focusable ancestor of a node labelled ``label``."""

        root = self.dump()
        parents = {child: parent for parent in root.iter() for child in parent}
        for element in root.iter("node"):
            if label not in node_labels(element):
                continue
            current: ET.Element | None = element
            while current is not None:
                if current.attrib.get("clickable") == "true" or current.attrib.get("focusable") == "true":
                    bounds = parse_bounds(current.attrib.get("bounds") or "")
                    if bounds:
                        return bounds
                current = parents.get(current)
            return parse_bounds(element.attrib.get("bounds") or "")
        return None

    def tap_label(self, label: str, timeout: float | None = None) -> None:
        deadline = time.monotonic() + (timeout or self.timeout)
        while time.monotonic() < deadline:
            bounds = self.find(label)
            if bounds:
                left, top, right, bottom = bounds
                self.tap((left + right) // 2, (top + bottom) // 2)
                return
            time.sleep(0.5)
        raise CaptureError(f"could not find '{label}' to tap")

    def focused_labels(self) -> set[str]:
        root = self.dump()
        focused = next((node for node in root.iter("node") if node.attrib.get("focused") == "true"), None)
        if focused is None:
            return set()
        values: set[str] = set()
        for element in focused.iter("node"):
            values |= node_labels(element)
        return values

    def focus_label(self, label: str, keys: Sequence[str], limit: int = 40) -> None:
        """Press ``keys`` in rotation until the focused element carries ``label``."""

        focused = self.focused_labels()
        if label in focused:
            return
        for step in range(limit):
            self.key(keys[step % len(keys)])
            focused = self.focused_labels()
            if label in focused:
                return
        raise CaptureError(f"could not move focus to '{label}'; focus is on {sorted(focused)}")

    def set_rotation(self, landscape: bool) -> None:
        """Fix the display rotation so a phone capture does not depend on the sensor."""

        self.shell("settings", "put", "system", "accelerometer_rotation", "0")
        # A phone is upright at rotation 0; a tablet is on its side there, so the other value is tried second.
        width = height = 0
        for rotation in (("1", "0") if landscape else ("0", "1")):
            self.shell("settings", "put", "system", "user_rotation", rotation)
            time.sleep(2.0)
            width, height = self.size()
            if (width > height) == landscape:
                return
        raise CaptureError(f"display is {width}x{height}, which is not {'landscape' if landscape else 'portrait'}")

    def restart_app(self) -> None:
        self.shell("am", "force-stop", self.package)
        self.shell("am", "start", "-W", "-n", f"{self.package}/{self.activity}")

    def stable_frame(self, rects: Sequence[Rect]) -> tuple[Frame, bool]:
        """Capture until two consecutive frames match outside ``rects``."""

        previous = self.frame()
        for _ in range(STABLE_ATTEMPTS):
            time.sleep(STABLE_INTERVAL_SECONDS)
            current = self.frame()
            if previous.masked(rects) == current.masked(rects):
                return current, True
            previous = current
        return previous, False


# --------------------------------------------------------------------------- journey


@dataclass(frozen=True)
class Step:
    name: str
    run: Callable[["Journey"], None]


class Journey:
    """Navigation helpers shared by the steps; one instance per profile."""

    # Left-to-right order of the TV top bar on a fresh install.
    TV_BAR = ("Search", "Home", "Live TV", "Sports", "Movies", "Series", "Downloads", "Guide", "Extensions", "Settings")
    # What proves each top-level screen is on screen.
    SCREEN_MARKERS = {
        "Search": "streamvault.destination:search",
        "Home": "streamvault.destination:home",
        "Live TV": "streamvault.destination:live_tv",
        "Sports": "streamvault.destination:sports",
        "Movies": "streamvault.destination:movies",
        "Series": "streamvault.destination:series",
        "Downloads": "streamvault.destination:downloads",
        "Guide": "streamvault.destination:epg",
        "Extensions": "streamvault.destination:plugins",
        "Settings": "Search settings",
    }
    DOWN, UP, LEFT, RIGHT, OK, BACK = (
        "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_UP", "KEYCODE_DPAD_LEFT", "KEYCODE_DPAD_RIGHT", "KEYCODE_DPAD_CENTER",
        "KEYCODE_BACK",
    )

    def __init__(self, device: Device, profile: str):
        self.device = device
        self.profile = profile

    @property
    def is_tv(self) -> bool:
        return self.profile == "tv"

    def home(self) -> None:
        """Every step starts from a fresh process, so no step depends on the one before it."""

        self.device.restart_app()
        self.device.wait_for(("streamvault.destination:home", "Play"), forbidden=("Sync needed",))

    def open_top_level(self, label: str) -> None:
        device = self.device
        self.home()
        if label != "Home":
            if self.is_tv:
                self._tv_open_tab(label)
            else:
                self._phone_open_tab(label)
        device.wait_for((self.SCREEN_MARKERS[label],))

    def _tv_open_tab(self, label: str) -> None:
        device = self.device
        device.focus_label("Home", (self.UP,), limit=6)
        delta = self.TV_BAR.index(label) - self.TV_BAR.index("Home")
        device.key(self.RIGHT if delta > 0 else self.LEFT, abs(delta))
        if label not in device.focused_labels():
            # The bar is not in the default order: go to its start and walk it.
            device.key(self.LEFT, len(self.TV_BAR))
            device.focus_label(label, (self.RIGHT,), limit=len(self.TV_BAR) + 2)
        device.key(self.OK)

    def _phone_open_tab(self, label: str) -> None:
        device = self.device
        if device.find(label) is None:
            # Destinations that do not fit the bar or rail are in a sheet: "More" on the phone shell,
            # "Navigation menu" on the older portrait bar that tablets still use.
            menu = next((name for name in ("More", "Navigation menu") if device.find(name) is not None), None)
            if menu is not None:
                device.tap_label(menu)
                time.sleep(1.0)
            else:
                # Wide layout: the top bar scrolls sideways.
                anchor = next((bounds for bounds in map(device.find, self.TV_BAR) if bounds), None)
                if anchor is None:
                    raise CaptureError("no navigation bar found")
                width, _ = device.size()
                row = (anchor[1] + anchor[3]) // 2
                for _ in range(4):
                    device.swipe(int(width * 0.8), row, int(width * 0.3), row, 300)
                    time.sleep(0.5)
                    if device.find(label) is not None:
                        break
        device.tap_label(label)

    def open_settings_page(self, category: str, page: str) -> None:
        device = self.device
        self.open_top_level("Settings")
        if self.is_tv:
            device.focus_label(category, (self.DOWN,), limit=12)
            device.key(self.OK)
            device.focus_label(page, (self.DOWN,), limit=12)
            device.key(self.OK)
        else:
            device.tap_label(category)
            device.tap_label(page)
        device.wait_for((f"Back to {category}",))

    def open_theme_picker(self) -> None:
        device = self.device
        self.open_settings_page("App & Remote", "Appearance & language")
        if self.is_tv:
            device.focus_label("Theme", (self.DOWN,), limit=10)
            device.key(self.OK)
        else:
            device.tap_label("Theme")
        device.wait_for(("Select theme",))

    def set_theme(self, theme: str) -> None:
        label = THEME_LABELS[theme]
        device = self.device
        self.open_theme_picker()
        if self.is_tv:
            count = len(THEME_LABELS)
            device.focus_label(label, (self.DOWN,) * count + (self.UP,) * (2 * count), limit=3 * count)
            device.key(self.OK)
        else:
            self._phone_scroll_to(label)
            device.tap_label(label)
        device.wait_for((label, "Theme"), forbidden=("Select theme",))

    def _phone_scroll_to(self, label: str) -> None:
        """Drag the list in the middle of the screen until ``label`` is on screen."""

        device = self.device
        width, height = device.size()
        column, near, far = width // 2, int(height * 0.45), int(height * 0.75)
        # First towards the top of the list, then towards its end.
        for start, end in ((near, far),) * 5 + ((far, near),) * 10:
            if device.find(label) is not None:
                return
            device.swipe(column, start, column, end, 400)
            time.sleep(0.6)
        if device.find(label) is None:
            raise CaptureError(f"could not scroll '{label}' into view")


def build_steps(profile: str) -> list[Step]:
    """The fixed journey.  Step names are the file names, so renaming one breaks comparisons.

    Every step starts by restarting the app, so steps can be run alone with ``--only``.
    """

    def top_level(label: str) -> Callable[[Journey], None]:
        return lambda journey: journey.open_top_level(label)

    def home_second_action(journey: Journey) -> None:
        journey.home()
        if journey.is_tv:
            journey.device.focus_label("View details", (journey.RIGHT,), limit=3)

    def movie_detail(journey: Journey) -> None:
        journey.home()
        if journey.is_tv:
            journey.device.focus_label("View details", (journey.RIGHT,), limit=3)
            journey.device.key(journey.OK)
        else:
            journey.device.tap_label("View details")
        # On phones Copy URL lives in the page's More sheet, so the title is the landmark there.
        landmark = "Copy URL" if journey.is_tv else "Fixture Movie Two"
        journey.device.wait_for((landmark,), forbidden=("streamvault.destination:home",))

    def series_detail(journey: Journey) -> None:
        journey.open_top_level("Series")
        if journey.is_tv:
            journey.device.focus_label("Fixture Series Two", (journey.DOWN,), limit=4)
            journey.device.key(journey.OK)
        else:
            journey.device.tap_label("Fixture Series Two")
        journey.device.wait_for(("Fixture Series Two",), forbidden=("streamvault.destination:series",))

    def settings_appearance(journey: Journey) -> None:
        journey.open_settings_page("App & Remote", "Appearance & language")

    def theme_picker(journey: Journey) -> None:
        journey.open_theme_picker()

    return [
        Step("home", top_level("Home")),
        Step("home_second_action", home_second_action),
        Step("live_tv", top_level("Live TV")),
        Step("sports", top_level("Sports")),
        Step("movies", top_level("Movies")),
        Step("series", top_level("Series")),
        Step("downloads", top_level("Downloads")),
        Step("guide", top_level("Guide")),
        Step("extensions", top_level("Extensions")),
        Step("search", top_level("Search")),
        Step("settings", top_level("Settings")),
        Step("settings_appearance", settings_appearance),
        Step("theme_picker", theme_picker),
        Step("movie_detail", movie_detail),
        Step("series_detail", series_detail),
    ]



# --------------------------------------------------------------------------- commands


def load_masks(path: Path | None, profile: str) -> dict[str, list[Rect]]:
    if path is None or not path.is_file():
        return {}
    document = json.loads(path.read_text(encoding="utf-8"))
    section = document.get(profile, {})
    return {name: [tuple(rect) for rect in rects] for name, rects in section.items()}  # type: ignore[misc]


def rects_for(masks: dict[str, list[Rect]], step: str) -> list[Rect]:
    return [*masks.get("*", []), *masks.get(step, [])]


def git_revision(root: Path) -> str:
    try:
        completed = subprocess.run(
            ["git", "rev-parse", "HEAD"], cwd=root, check=False, capture_output=True, text=True, timeout=20
        )
        return completed.stdout.strip()
    except (OSError, subprocess.TimeoutExpired):
        return ""


def command_capture(args: argparse.Namespace, root: Path) -> int:
    device = Device(args.adb, args.serial, args.package, args.activity, args.timeout)
    actual = device.avd_name()
    if actual != args.expect_avd:
        print(f"Refusing to run: {args.serial} is AVD '{actual}', expected '{args.expect_avd}'.", file=sys.stderr)
        return 2
    out = (root / args.out).resolve()
    out.mkdir(parents=True, exist_ok=True)
    masks = load_masks(Path(args.masks) if args.masks else root / "tools" / "ui_regression_masks.json", args.profile)
    journey = Journey(device, args.profile)
    # The number in a file name is the step's place in the whole journey, so ``--only`` cannot change names.
    steps = [
        (index, step)
        for index, step in enumerate(build_steps(args.profile))
        if not args.only or step.name in args.only
    ]
    if args.profile != "tv":
        try:
            device.set_rotation(landscape=args.profile == "phone-landscape")
        except CaptureError as exc:
            print(f"Refusing to run: {exc}", file=sys.stderr)
            return 2
    width, height = device.size()
    manifest = {
        "profile": args.profile,
        "serial": args.serial,
        "avd": actual,
        "resolution": [width, height],
        "revision": git_revision(root),
        "themes": {},
    }
    failed = False
    for theme in args.themes:
        theme_dir = out / theme
        theme_dir.mkdir(exist_ok=True)
        results = []
        try:
            journey.set_theme(theme)
        except (CaptureError, subprocess.TimeoutExpired) as exc:
            print(f"[{theme}] could not set theme: {exc}", file=sys.stderr)
            manifest["themes"][theme] = {"failure": str(exc)}
            failed = True
            continue
        for index, step in steps:
            entry: dict[str, object] = {"step": step.name}
            # A step is tried twice: the app can show a one-off load error on a cold start.
            for attempt in (1, 2):
                entry["attempts"] = attempt
                try:
                    step.run(journey)
                    frame, stable = device.stable_frame(rects_for(masks, step.name))
                except (CaptureError, subprocess.TimeoutExpired) as exc:
                    entry["failure"] = str(exc)
                    print(f"[{theme}] {step.name}: attempt {attempt} FAILED {exc}", file=sys.stderr)
                    continue
                entry.pop("failure", None)
                entry["stable"] = stable
                if stable or attempt == 2:
                    write_png(frame, theme_dir / f"{index:02d}_{step.name}.png")
                    break
            if "failure" in entry or not entry.get("stable"):
                failed = True
            state = "FAILED" if "failure" in entry else "ok" if entry.get("stable") else "UNSTABLE"
            print(f"[{theme}] {step.name}: {state}")
            results.append(entry)
        manifest["themes"][theme] = {"steps": results}
    (out / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    return 2 if failed else 0


def command_compare(args: argparse.Namespace, root: Path) -> int:
    baseline, candidate = (root / args.baseline).resolve(), (root / args.candidate).resolve()
    profile = json.loads((baseline / "manifest.json").read_text(encoding="utf-8"))["profile"]
    masks = load_masks(Path(args.masks) if args.masks else root / "tools" / "ui_regression_masks.json", profile)
    diff_dir = (root / args.diff_out).resolve() if args.diff_out else candidate / "diff"
    report = []
    different = 0
    for expected in sorted(baseline.glob("*/*.png")):
        relative = expected.relative_to(baseline)
        step = re.sub(r"^\d+_", "", expected.stem)
        actual = candidate / relative
        if not actual.is_file():
            report.append({"image": str(relative), "result": "missing"})
            different += 1
            continue
        first, second = read_png(expected), read_png(actual)
        rects = rects_for(masks, step)
        difference = compare_frames(first, second, rects)
        if difference is None:
            report.append({"image": str(relative), "result": "identical"})
            continue
        different += 1
        target = diff_dir / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        if (first.width, first.height) == (second.width, second.height):
            write_diff_png(first, second, rects, target)
        report.append(
            {"image": str(relative), "result": "different", "pixels": difference.pixels, "bounds": list(difference.bounds)}
        )
        print(f"DIFFERENT {relative}: {difference.pixels} px in {difference.bounds}")
    summary = {"compared": len(report), "different": different, "images": report}
    (candidate / "compare.json").write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")
    print(f"{len(report) - different} of {len(report)} images identical")
    return 0 if different == 0 and report else 2


def read_sdk_adb(root: Path) -> str:
    properties = root / "local.properties"
    if properties.is_file():
        for line in properties.read_text(encoding="utf-8", errors="replace").splitlines():
            if line.startswith("sdk.dir="):
                sdk = line.split("=", 1)[1].strip().replace("\\:", ":").replace("\\\\", "\\")
                candidate = Path(sdk) / "platform-tools" / ("adb.exe" if sys.platform == "win32" else "adb")
                if candidate.is_file():
                    return str(candidate)
    return "adb"


def main(argv: Sequence[str] | None = None) -> int:
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)

    capture = commands.add_parser("capture", help="walk the journey and save screenshots")
    capture.add_argument("--profile", choices=PROFILES, required=True)
    capture.add_argument("--serial", required=True)
    capture.add_argument("--expect-avd", required=True, help="AVD name the serial must report")
    capture.add_argument("--out", required=True)
    capture.add_argument("--themes", nargs="+", default=list(DEFAULT_THEMES), choices=sorted(THEME_LABELS))
    capture.add_argument("--only", nargs="*", default=[], help="limit to these step names")
    capture.add_argument("--masks")
    capture.add_argument("--adb", default=read_sdk_adb(root))
    capture.add_argument("--package", default=DEFAULT_PACKAGE)
    capture.add_argument("--activity", default=DEFAULT_ACTIVITY)
    capture.add_argument("--timeout", type=float, default=30.0)

    compare = commands.add_parser("compare", help="compare two captures pixel by pixel")
    compare.add_argument("--baseline", required=True)
    compare.add_argument("--candidate", required=True)
    compare.add_argument("--masks")
    compare.add_argument("--diff-out")

    args = parser.parse_args(argv)
    return command_capture(args, root) if args.command == "capture" else command_compare(args, root)


if __name__ == "__main__":
    raise SystemExit(main())
