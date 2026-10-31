"""Semantic ADB journey for the Phase 5 Catalog extraction.

The harness deliberately talks to the production activity through UIAutomator
and D-pad/input events.  It does not seed data, edit local.properties, or
inspect provider credentials.  Start ``catalog_xtream_fixture.py`` and install
a debug APK configured for it before invoking this script.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, Sequence


DEFAULT_PACKAGE = "com.streamvaultiptv.app.debug"
DEFAULT_ACTIVITY = "com.streamvault.app.MainActivity"
DEFAULT_TIMEOUT_SECONDS = 30.0
DEFAULT_ADB = Path(r"E:\androidSdk\platform-tools\adb.exe")
TOP_LEVEL_DESTINATIONS = {
    "home": 0,
    "live_tv": 1,
    "movies": 2,
    "series": 3,
    "downloads": 4,
    "epg": 5,
    "search": 6,
    "plugins": 7,
    "settings": 8,
}


class CatalogValidationError(RuntimeError):
    """Raised when a connected Catalog journey cannot prove its contract."""


@dataclass(frozen=True)
class UiNode:
    text: str
    content_description: str
    clickable: bool
    bounds: tuple[int, int, int, int] | None


def parse_bounds(value: str) -> tuple[int, int, int, int] | None:
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", value.strip())
    if not match:
        return None
    return tuple(int(part) for part in match.groups())  # type: ignore[return-value]


def _parse_nodes(dump: str) -> list[UiNode]:
    try:
        root = ET.fromstring(dump)
    except ET.ParseError as exc:
        raise CatalogValidationError(f"UIAutomator returned invalid XML: {exc}") from exc

    nodes: list[UiNode] = []
    for element in root.iter("node"):
        nodes.append(
            UiNode(
                text=(element.attrib.get("text") or "").strip(),
                content_description=(element.attrib.get("content-desc") or "").strip(),
                clickable=element.attrib.get("clickable") == "true",
                bounds=parse_bounds(element.attrib.get("bounds") or ""),
            )
        )
    return nodes


def _tappable_targets(dump: str, predicate) -> list[UiNode]:
    """Find clickable ancestors for matching semantic nodes in a UI dump."""

    try:
        root = ET.fromstring(dump)
    except ET.ParseError as exc:
        raise CatalogValidationError(f"UIAutomator returned invalid XML: {exc}") from exc
    parents = {child: parent for parent in root.iter() for child in parent}
    targets: list[UiNode] = []
    for element in root.iter("node"):
        if not predicate(element):
            continue
        current = element
        while current is not None:
            if current.attrib.get("clickable") == "true":
                bounds = parse_bounds(current.attrib.get("bounds") or "")
                if bounds:
                    targets.append(
                        UiNode(
                            text=(current.attrib.get("text") or "").strip(),
                            content_description=(current.attrib.get("content-desc") or "").strip(),
                            clickable=True,
                            bounds=bounds,
                        )
                    )
                    break
            current = parents.get(current)
    return targets


def extract_ui_strings(dump: str) -> set[str]:
    """Return non-empty semantic text and content descriptions in a dump."""

    values: set[str] = set()
    for node in _parse_nodes(dump):
        values.update(value for value in (node.text, node.content_description) if value)
    return values


def download_card_is_completed(dump: str, title: str) -> bool:
    """Return whether the title's clickable Downloads card shows completion and an output path."""

    try:
        root = ET.fromstring(dump)
    except ET.ParseError as exc:
        raise CatalogValidationError(f"UIAutomator returned invalid XML: {exc}") from exc

    for card in root.iter("node"):
        if card.attrib.get("clickable") != "true":
            continue
        values = {
            value
            for node in card.iter("node")
            for value in (
                (node.attrib.get("text") or "").strip(),
                (node.attrib.get("content-desc") or "").strip(),
            )
            if value
        }
        if title not in values or "Completed" not in values:
            continue
        if any(value.startswith("/") and "Download" in value for value in values):
            return True
    return False


def ordered_markers(dump: str, markers: Sequence[str]) -> list[str]:
    """Return matching semantic markers in their top-to-bottom UI order."""

    nodes = _parse_nodes(dump)
    matches: list[tuple[int, int, str]] = []
    for marker in markers:
        matching_nodes = [
            node
            for node in nodes
            if marker in {node.text, node.content_description}
            and node.bounds is not None
        ]
        if matching_nodes:
            left, top, _, _ = matching_nodes[0].bounds  # type: ignore[misc]
            matches.append((top, left, marker))
    return [marker for _, _, marker in sorted(matches)]


def ordered_reorder_markers(dump: str, markers: Sequence[str]) -> list[str]:
    """Return reorder-card markers from left to right in the visible grid."""

    nodes = _parse_nodes(dump)
    matches: list[tuple[int, int, str]] = []
    for marker in markers:
        matching_nodes = [
            node
            for node in nodes
            if marker in {node.text, node.content_description}
            and node.bounds is not None
        ]
        if matching_nodes:
            left, top, _, _ = matching_nodes[0].bounds  # type: ignore[misc]
            matches.append((left, top, marker))
    return [marker for _, _, marker in sorted(matches)]


def assert_snapshot(
    dump: str,
    *,
    required: Iterable[str] = (),
    forbidden: Iterable[str] = (),
) -> None:
    """Assert semantic markers in a UIAutomator dump with actionable errors."""

    values = extract_ui_strings(dump)
    haystack = "\n".join(sorted(values))
    for marker in required:
        if marker not in values and marker not in haystack:
            raise AssertionError(f"missing marker '{marker}'")
    for marker in forbidden:
        if marker in values or marker in haystack:
            raise AssertionError(f"forbidden marker '{marker}'")


def _read_sdk_dir(root: Path) -> Path | None:
    properties = root / "local.properties"
    if not properties.exists():
        return None
    for line in properties.read_text(encoding="utf-8").splitlines():
        if not line.startswith("sdk.dir="):
            continue
        value = line[len("sdk.dir=") :].replace(r"\:", ":").replace(r"\\", "\\")
        return Path(value)
    return None


def resolve_adb(root: Path, requested: str | None) -> Path:
    candidates: list[Path] = []
    if requested:
        candidates.append(Path(requested))
    sdk_dir = _read_sdk_dir(root)
    if sdk_dir:
        candidates.append(sdk_dir / "platform-tools" / "adb.exe")
    candidates.append(DEFAULT_ADB)
    for candidate in candidates:
        if candidate.exists():
            return candidate
    rendered = ", ".join(str(candidate) for candidate in candidates)
    raise CatalogValidationError(f"ADB was not found. Checked: {rendered}")


class AdbClient:
    def __init__(self, adb: Path, serial: str | None, output_directory: Path):
        self.adb = adb
        self.serial = serial
        self.output_directory = output_directory
        self.output_directory.mkdir(parents=True, exist_ok=True)
        self._remote_dump = "/sdcard/streamvault_catalog_validation.xml"
        self._snapshot_index = 0

    def run(self, *arguments: str, timeout: float = DEFAULT_TIMEOUT_SECONDS) -> str:
        command = [str(self.adb)]
        if self.serial:
            command.extend(["-s", self.serial])
        command.extend(arguments)
        completed = subprocess.run(
            command,
            check=False,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=timeout,
        )
        if completed.returncode != 0:
            details = (completed.stderr or completed.stdout).strip()
            raise CatalogValidationError(
                f"ADB command failed ({completed.returncode}): {' '.join(command)}\n{details}"
            )
        return completed.stdout

    def shell(self, *arguments: str, timeout: float = DEFAULT_TIMEOUT_SECONDS) -> str:
        return self.run("shell", *arguments, timeout=timeout)

    def key(self, keycode: str) -> None:
        self.shell("input", "keyevent", keycode)

    def check_device(self) -> None:
        output = self.run("devices")
        if self.serial:
            connected = re.search(rf"^{re.escape(self.serial)}\s+device(?:\s|$)", output, re.MULTILINE)
            if not connected:
                raise CatalogValidationError(f"ADB device '{self.serial}' is not connected.")
            return
        devices = re.findall(r"^(\S+)\s+device(?:\s|$)", output, re.MULTILINE)
        if not devices:
            raise CatalogValidationError("No attached Android device or emulator is ready.")
        self.serial = devices[0]

    def snapshot(self, label: str) -> str:
        self.shell("uiautomator", "dump", self._remote_dump)
        local_path = self.output_directory / f"{self._snapshot_index:03d}_{label}.xml"
        self._snapshot_index += 1
        self.run("pull", self._remote_dump, str(local_path))
        try:
            return local_path.read_text(encoding="utf-8", errors="replace")
        except OSError as exc:
            raise CatalogValidationError(f"Could not read UI dump {local_path}: {exc}") from exc

    def wait_for(
        self,
        label: str,
        *,
        required: Sequence[str] = (),
        forbidden: Sequence[str] = (),
        timeout: float = DEFAULT_TIMEOUT_SECONDS,
    ) -> str:
        deadline = time.monotonic() + timeout
        last_dump = ""
        while time.monotonic() < deadline:
            last_dump = self.snapshot(label)
            try:
                assert_snapshot(last_dump, required=required, forbidden=forbidden)
                return last_dump
            except AssertionError:
                time.sleep(0.5)
        missing = [marker for marker in required if marker not in extract_ui_strings(last_dump)]
        raise CatalogValidationError(
            f"Timed out waiting for {label}; missing markers: {', '.join(missing) or 'unknown'}. "
            f"Latest dump is in {self.output_directory}."
        )

    def wait_for_marker_order(
        self,
        label: str,
        markers: Sequence[str],
        expected: Sequence[str],
        *,
        timeout: float = DEFAULT_TIMEOUT_SECONDS,
    ) -> str:
        """Wait until visible markers have the expected top-to-bottom order."""

        deadline = time.monotonic() + timeout
        last_dump = ""
        while time.monotonic() < deadline:
            last_dump = self.snapshot(label)
            if ordered_reorder_markers(last_dump, markers) == list(expected):
                return last_dump
            time.sleep(0.5)
        raise CatalogValidationError(
            f"Timed out waiting for {label}; expected order: {', '.join(expected)}. "
            f"Latest dump is in {self.output_directory}."
        )

    def wait_for_any(
        self,
        label: str,
        alternatives: Sequence[str],
        *,
        timeout: float = DEFAULT_TIMEOUT_SECONDS,
    ) -> str:
        deadline = time.monotonic() + timeout
        last_dump = ""
        while time.monotonic() < deadline:
            last_dump = self.snapshot(label)
            values = extract_ui_strings(last_dump)
            if any(marker in values or marker in "\n".join(sorted(values)) for marker in alternatives):
                return last_dump
            time.sleep(0.5)
        raise CatalogValidationError(
            f"Timed out waiting for {label}; expected one of: {', '.join(alternatives)}. "
            f"Latest dump is in {self.output_directory}."
        )

    def wait_for_download_completed(
        self,
        label: str,
        title: str,
        *,
        timeout: float = DEFAULT_TIMEOUT_SECONDS,
    ) -> str:
        deadline = time.monotonic() + timeout
        last_dump = ""
        while time.monotonic() < deadline:
            last_dump = self.snapshot(label)
            if download_card_is_completed(last_dump, title):
                return last_dump
            time.sleep(0.5)
        raise CatalogValidationError(
            f"Timed out waiting for completed download card '{title}'. "
            f"Latest dump is in {self.output_directory}."
        )

    def tap_marker(self, marker: str, *, timeout: float = DEFAULT_TIMEOUT_SECONDS) -> None:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            dump = self.snapshot(f"before_tap_{_safe_name(marker)}")
            candidates = _tappable_targets(
                dump,
                lambda element: marker in {
                    (element.attrib.get("text") or "").strip(),
                    (element.attrib.get("content-desc") or "").strip(),
                },
            )
            if candidates and candidates[0].bounds:
                left, top, right, bottom = candidates[0].bounds
                # TV cards can place a focus/preview overlay over their lower half.  A point
                # near the upper third remains inside the clickable surface without assuming
                # a fixed card size or screen density.
                tap_y = top + max(1, (bottom - top) // 3)
                self.shell("input", "tap", str((left + right) // 2), str(tap_y))
                return
            time.sleep(0.5)
        raise CatalogValidationError(f"Could not find tappable marker '{marker}'.")

    def focus_and_activate_marker(self, marker: str, *, timeout: float = DEFAULT_TIMEOUT_SECONDS) -> None:
        """Use the TV remote path to activate a card containing ``marker``.

        Compose TV cards expose the title as a non-clickable semantic child and
        handle activation through their focused parent.  A raw coordinate tap
        is therefore not reliable across TV input modes; this helper follows
        focus and activates only after the focused card contains the marker.
        """

        deadline = time.monotonic() + timeout
        directions = ["KEYCODE_DPAD_DOWN"] * 4 + [
            "KEYCODE_DPAD_RIGHT",
            "KEYCODE_DPAD_LEFT",
            "KEYCODE_DPAD_RIGHT",
            "KEYCODE_DPAD_LEFT",
        ]
        for direction in directions:
            if time.monotonic() >= deadline:
                break
            self.key(direction)
            dump = self.snapshot(f"focus_{_safe_name(marker)}")
            if _focused_target_contains(dump, marker):
                self.key("KEYCODE_DPAD_CENTER")
                return
        raise CatalogValidationError(f"Could not focus a card containing marker '{marker}'.")

    def focus_and_activate_browse_card(
        self,
        marker: str,
        *,
        timeout: float = DEFAULT_TIMEOUT_SECONDS,
    ) -> None:
        """Focus the first fixture card in a modern browse grid and activate it."""

        compiled = [re.compile(re.escape(marker), re.IGNORECASE)]
        deadline = time.monotonic() + timeout
        # From the shell rail, Down twice enters the browse lens row.  Three
        # Left transitions align its x-column with the first fixture card;
        # Down then lands on the first card in the grid (Movie/Series One).
        self.key("KEYCODE_DPAD_DOWN")
        self.key("KEYCODE_DPAD_DOWN")
        for _ in range(3):
            self.key("KEYCODE_DPAD_LEFT")
        self.key("KEYCODE_DPAD_DOWN")
        for _ in range(4):
            if time.monotonic() >= deadline:
                break
            dump = self.snapshot(f"focus_browse_card_{_safe_name(marker)}")
            if _focused_target_matches(dump, compiled):
                self.key("KEYCODE_DPAD_CENTER")
                return
            self.key("KEYCODE_DPAD_RIGHT")
        raise CatalogValidationError(f"Could not focus browse card '{marker}'.")

    def focus_and_activate_matching(
        self,
        patterns: Sequence[str],
        *,
        timeout: float = DEFAULT_TIMEOUT_SECONDS,
        max_steps: int = 10,
    ) -> str:
        """Activate a currently visible action by walking the focused row."""

        compiled = [re.compile(pattern, re.IGNORECASE) for pattern in patterns]
        deadline = time.monotonic() + timeout
        for _ in range(max_steps):
            if time.monotonic() >= deadline:
                break
            dump = self.snapshot("focus_action")
            if _focused_target_matches(dump, compiled):
                self.key("KEYCODE_DPAD_CENTER")
                return "activated"
            self.key("KEYCODE_DPAD_RIGHT")
        raise CatalogValidationError("Could not focus a matching detail action.")

    def focus_and_long_press_marker(
        self,
        marker: str,
        *,
        timeout: float = DEFAULT_TIMEOUT_SECONDS,
    ) -> None:
        """Focus a visible TV surface and hold its activation key."""

        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            dump = self.snapshot(f"focus_long_press_{_safe_name(marker)}")
            if _focused_target_contains(dump, marker):
                self.shell(
                    "input",
                    "keyevent",
                    "--duration",
                    "1400",
                    "KEYCODE_DPAD_CENTER",
                )
                return
            self.key("KEYCODE_DPAD_DOWN")
        raise CatalogValidationError(f"Could not focus marker '{marker}' for long press.")

    def focus_and_activate_browse_action(
        self,
        marker: str,
        *,
        timeout: float = DEFAULT_TIMEOUT_SECONDS,
    ) -> None:
        """Focus and activate an action chip in the modern browse row."""

        compiled = [re.compile(re.escape(marker), re.IGNORECASE)]
        deadline = time.monotonic() + timeout
        # The centered projection of the hero enters the action row at Top Rated
        # on the TV emulator.  Move left through the semantic row until the
        # requested action is focused.
        self.key("KEYCODE_DPAD_DOWN")
        dump = self.snapshot(f"focus_browse_action_{_safe_name(marker)}")
        focused_bounds = _focused_target_bounds(dump)
        if focused_bounds and focused_bounds[2] - focused_bounds[0] > 1000:
            # Direct navigation can leave focus on the top navigation item.  In
            # that state the first Down enters the hero and the second enters
            # the action row.
            self.key("KEYCODE_DPAD_DOWN")
            dump = self.snapshot(f"focus_browse_action_{_safe_name(marker)}")
            focused_bounds = _focused_target_bounds(dump)
        horizontal_direction = (
            "KEYCODE_DPAD_RIGHT"
            if focused_bounds and focused_bounds[0] < 700
            else "KEYCODE_DPAD_LEFT"
        )
        for _ in range(8):
            if time.monotonic() >= deadline:
                break
            if _focused_target_matches(dump, compiled):
                self.key("KEYCODE_DPAD_CENTER")
                return
            self.key(horizontal_direction)
            dump = self.snapshot(f"focus_browse_action_{_safe_name(marker)}")
        raise CatalogValidationError(f"Could not focus browse action '{marker}'.")

    def focus_and_activate_reorder_card(
        self,
        marker: str,
        *,
        timeout: float = DEFAULT_TIMEOUT_SECONDS,
    ) -> None:
        """Focus and select a card in the reorder grid."""

        compiled = [re.compile(re.escape(marker), re.IGNORECASE)]
        deadline = time.monotonic() + timeout
        # Reorder mode initially focuses the Home shell item.  Down reaches the
        # card aligned with that item; the neighboring card is one Left away.
        directions = (
            "KEYCODE_DPAD_DOWN",
            "KEYCODE_DPAD_LEFT",
            "KEYCODE_DPAD_RIGHT",
            "KEYCODE_DPAD_DOWN",
            "KEYCODE_DPAD_UP",
            "KEYCODE_DPAD_LEFT",
            "KEYCODE_DPAD_RIGHT",
        )
        for direction in directions:
            if time.monotonic() >= deadline:
                break
            self.key(direction)
            dump = self.snapshot(f"focus_reorder_card_{_safe_name(marker)}")
            if _focused_target_matches(dump, compiled):
                self.key("KEYCODE_DPAD_CENTER")
                # The click callback updates the Compose selection state
                # asynchronously; let that state reach the card before the
                # movement key is sent by the journey.
                time.sleep(0.4)
                return
        raise CatalogValidationError(f"Could not focus reorder card '{marker}'.")

    def focus_and_activate_reorder_save(self, *, timeout: float = DEFAULT_TIMEOUT_SECONDS) -> None:
        """Leave the selected card and activate the reorder dialog's save action."""

        deadline = time.monotonic() + timeout
        # Center clears the selected-card state.  Up enters the footer rail on
        # Cancel, then Right reaches Save Order.
        self.key("KEYCODE_DPAD_CENTER")
        time.sleep(0.4)
        self.key("KEYCODE_DPAD_UP")
        for _ in range(4):
            if time.monotonic() >= deadline:
                break
            dump = self.snapshot("focus_reorder_save")
            if _focused_target_contains(dump, "Save Order"):
                self.key("KEYCODE_DPAD_CENTER")
                return
            self.key("KEYCODE_DPAD_RIGHT")
        raise CatalogValidationError("Could not focus the reorder Save Order action.")

    def focus_and_activate_dialog_action(
        self,
        patterns: Sequence[str],
        *,
        timeout: float = DEFAULT_TIMEOUT_SECONDS,
        max_steps: int = 8,
    ) -> str:
        """Walk a TV dialog's focused controls to a matching footer/action."""

        compiled = [re.compile(pattern, re.IGNORECASE) for pattern in patterns]
        deadline = time.monotonic() + timeout
        # Dialog body rows can recompose after Remove, leaving focus on an Add
        # control.  Batch the vertical transition to the footer, then probe a
        # small horizontal neighborhood (Cancel -> Reset -> Save Order).  This
        # keeps the path semantic while avoiding a slow dump after every D-pad
        # event on the TV emulator.
        def probe() -> bool:
            if time.monotonic() >= deadline:
                return False
            dump = self.snapshot("focus_dialog_action")
            if _focused_target_matches(dump, compiled):
                self.key("KEYCODE_DPAD_CENTER")
                return True
            return False

        if probe():
            return "activated"
        for _ in range(max_steps):
            self.key("KEYCODE_DPAD_DOWN")
        for _ in range(3):
            self.key("KEYCODE_DPAD_LEFT")
        self.key("KEYCODE_DPAD_DOWN")
        if probe():
            return "activated"
        for _ in range(3):
            self.key("KEYCODE_DPAD_LEFT")
        if probe():
            return "activated"
        for _ in range(4):
            if probe():
                return "activated"
            self.key("KEYCODE_DPAD_RIGHT")
        raise CatalogValidationError("Could not focus a matching dialog action.")

    def focus_and_activate_browse_entry(
        self,
        marker: str = "Browse Full Movie Library",
        *,
        timeout: float = DEFAULT_TIMEOUT_SECONDS,
    ) -> None:
        """Open the full-library browse entry through the TV focus path."""

        compiled = [re.compile(re.escape(marker), re.IGNORECASE)]
        deadline = time.monotonic() + timeout
        # The modern browse hero focuses the first lens after one Down; the
        # full-library entry is three Left transitions from that lens.
        self.key("KEYCODE_DPAD_DOWN")
        for _ in range(3):
            if time.monotonic() >= deadline:
                break
            self.key("KEYCODE_DPAD_LEFT")
        dump = self.snapshot("focus_browse_entry")
        if not _focused_target_matches(dump, compiled):
            raise CatalogValidationError(f"Could not focus browse entry '{marker}'.")
        self.key("KEYCODE_DPAD_CENTER")

    def focus_and_activate_load_more(self, *, timeout: float = DEFAULT_TIMEOUT_SECONDS) -> None:
        """Focus and activate the selected-category Load more card."""

        # A swipe leaves focus on the shell rail.  The first Down enters the
        # last visible grid row; the remaining transitions reach the footer
        # card after the 60-item page.
        for _ in range(7):
            self.key("KEYCODE_DPAD_DOWN")
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            dump = self.snapshot("focus_load_more")
            if _focused_target_contains(dump, "Load more"):
                self.key("KEYCODE_DPAD_CENTER")
                return
            self.key("KEYCODE_DPAD_DOWN")
        raise CatalogValidationError("Could not focus the selected-category Load more card.")

    def open_settings_browsing(self, *, timeout: float = DEFAULT_TIMEOUT_SECONDS) -> None:
        """Select the Settings Browsing category and focus its first row."""

        self.key("KEYCODE_DPAD_DOWN")
        self.key("KEYCODE_DPAD_DOWN")
        self.key("KEYCODE_DPAD_CENTER")
        self.wait_for(
            "settings_browsing_ready",
            required=("Customize Home", "7 shelves"),
            timeout=timeout,
        )
        time.sleep(0.3)
        self.key("KEYCODE_DPAD_RIGHT")

    def set_infinite_scroll(self, enabled: bool, *, timeout: float = DEFAULT_TIMEOUT_SECONDS) -> None:
        """Set the Settings VOD pagination mode through the TV remote path."""

        # Browsing content starts at Live TV Channel Mode.  Infinite scroll is
        # the eighteenth row in that list (0-based index 17).
        for _ in range(17):
            self.key("KEYCODE_DPAD_DOWN")
        dump = self.snapshot("focus_infinite_scroll")
        if not _focused_target_contains(dump, "Infinite scroll"):
            raise CatalogValidationError("Could not focus the Settings Infinite scroll row.")
        values = extract_ui_strings(dump)
        current_enabled = "Load the next page as you scroll near the end." in values
        if current_enabled != enabled:
            self.key("KEYCODE_DPAD_CENTER")
            time.sleep(0.4)
        expected = "Load the next page as you scroll near the end." if enabled else "Show a Load more button for the next page."
        self.wait_for("settings_infinite_scroll_updated", required=("Infinite scroll", expected), timeout=timeout)

    def open_settings_customization(self, *, timeout: float = DEFAULT_TIMEOUT_SECONDS) -> None:
        """Open the Settings-owned Dashboard shelf dialog through TV focus."""

        # Re-entering Settings after changing pagination can preserve the
        # Browsing content focus.  In that case the two Down events below may
        # activate Customize Home immediately, so recognize the already-open
        # dialog before trying to select the row again.
        initial = self.snapshot("settings_customization_initial")
        if "Customize top navigation" in extract_ui_strings(initial):
            return

        # Select the Browsing category through a semantic UIAutomator target,
        # then normalize focus to the shell before stepping into the exact
        # Customize Home row.  This avoids relying on the remembered D-pad
        # position after the pagination journey, where the same key sequence
        # can land on Top navigation instead.
        self.tap_marker("Browsing", timeout=timeout)
        self.wait_for(
            "settings_customization_ready",
            required=("Customize Home", "7 shelves"),
            timeout=timeout,
        )
        for _ in range(40):
            self.key("KEYCODE_DPAD_UP")
        for _ in range(3):
            self.key("KEYCODE_DPAD_DOWN")
        focused = self.snapshot("focus_customize_home")
        if not _focused_target_contains(focused, "Customize Home"):
            raise CatalogValidationError("Could not focus the Settings Customize Home row.")
        self.key("KEYCODE_DPAD_CENTER")

    def navigate(self, route: str, package: str, activity: str) -> None:
        if route not in TOP_LEVEL_DESTINATIONS:
            raise CatalogValidationError(f"Unknown top-level route '{route}'.")
        if route == "home":
            # Recreate the activity so a deep grid/detail surface cannot retain
            # its remembered destination when the explicit launcher intent is
            # delivered to an existing task.
            self.shell("am", "force-stop", package)
            self.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-n", f"{package}/{activity}")
            return
        for _ in range(40):
            self.key("KEYCODE_DPAD_UP")
        for _ in range(10):
            self.key("KEYCODE_DPAD_LEFT")
        for _ in range(TOP_LEVEL_DESTINATIONS[route]):
            self.key("KEYCODE_DPAD_RIGHT")
        self.key("KEYCODE_DPAD_CENTER")


def _safe_name(value: str) -> str:
    return re.sub(r"[^A-Za-z0-9._-]+", "_", value).strip("_") or "marker"


def _focused_target_contains(dump: str, marker: str) -> bool:
    return _focused_target_matches(dump, [re.compile(re.escape(marker), re.IGNORECASE)])


def _focused_target_bounds(dump: str) -> tuple[int, int, int, int] | None:
    try:
        root = ET.fromstring(dump)
    except ET.ParseError as exc:
        raise CatalogValidationError(f"UIAutomator returned invalid XML: {exc}") from exc
    parents = {child: parent for parent in root.iter() for child in parent}
    focused = next((node for node in root.iter("node") if node.attrib.get("focused") == "true"), None)
    if focused is None:
        return None
    target = focused
    while target is not None and target.attrib.get("clickable") != "true":
        target = parents.get(target)
    if target is None:
        return None
    return parse_bounds(target.attrib.get("bounds") or "")


def _focused_target_matches(dump: str, patterns: Sequence[re.Pattern[str]]) -> bool:
    try:
        root = ET.fromstring(dump)
    except ET.ParseError as exc:
        raise CatalogValidationError(f"UIAutomator returned invalid XML: {exc}") from exc
    parents = {child: parent for parent in root.iter() for child in parent}
    focused = next((node for node in root.iter("node") if node.attrib.get("focused") == "true"), None)
    if focused is None:
        return False
    target = focused
    while target is not None and target.attrib.get("clickable") != "true":
        target = parents.get(target)
    if target is None:
        return False
    return any(
        pattern.search(value)
        for node in target.iter("node")
        for value in (
            (node.attrib.get("text") or "").strip(),
            (node.attrib.get("content-desc") or "").strip(),
        )
        for pattern in patterns
    )


def selected_library_pagination_contract(content_type: str) -> dict[str, str]:
    """Return the semantic markers for a selected-library pagination journey."""

    contracts = {
        "movies": {
            "route": "movies",
            "entry_marker": "Browse Full Movie Library",
            "fixture_marker": "Fixture Movie One",
            "loaded_marker": "Pagination Movie 63",
            "page_marker": "Load more (60/63)",
        },
        "series": {
            "route": "series",
            "entry_marker": "Browse Full Series Library",
            "fixture_marker": "Fixture Series One",
            "loaded_marker": "Pagination Series 63",
            "page_marker": "Load more (60/63)",
        },
    }
    try:
        return contracts[content_type]
    except KeyError as exc:
        raise CatalogValidationError(
            f"Unknown selected-library pagination content type '{content_type}'."
        ) from exc


def browse_reorder_contract(content_type: str) -> dict[str, str]:
    """Return the semantic markers for a browse reorder journey."""

    contracts = {
        "movies": {
            "route": "movies",
            "category_marker": "★ Favorites",
            "options_marker": "Reorder Items",
            "mode_marker": "Reordering ★ Favorites",
            "first_marker": "Fixture Movie One",
            "second_marker": "Fixture Movie Two",
        },
        "series": {
            "route": "series",
            "category_marker": "★ Favorites",
            "options_marker": "Reorder Items",
            "mode_marker": "Reordering ★ Favorites",
            "first_marker": "Fixture Series One",
            "second_marker": "Fixture Series Two",
        },
    }
    try:
        return contracts[content_type]
    except KeyError as exc:
        raise CatalogValidationError(
            f"Unknown browse reorder content type '{content_type}'."
        ) from exc


def reorder_move_action(
    current_order: Sequence[str],
    target_order: Sequence[str],
    first_marker: str,
    second_marker: str,
) -> tuple[str, str]:
    """Return the card marker and D-pad direction needed to swap two cards."""

    if len(current_order) != 2 or len(target_order) != 2:
        raise ValueError("reorder validation expects exactly two visible cards")
    if list(current_order) == list(target_order):
        raise ValueError("reorder validation requires different current and target orders")
    if list(current_order) != [first_marker, second_marker] and list(current_order) != [second_marker, first_marker]:
        raise ValueError("reorder validation received unknown current markers")
    if list(target_order) != list(reversed(current_order)):
        raise ValueError("reorder validation expects the target order to be the reverse")

    if list(current_order) == [first_marker, second_marker]:
        return second_marker, "KEYCODE_DPAD_UP"
    return second_marker, "KEYCODE_DPAD_DOWN"


def run_selected_library_pagination(
    client: AdbClient,
    package: str,
    activity: str,
    content_type: str,
    timeout: float,
) -> list[str]:
    """Prove the second page of one selected Catalog library."""

    contract = selected_library_pagination_contract(content_type)
    prefix = f"{content_type}_pagination"
    client.navigate(contract["route"], package, activity)
    client.wait_for(
        f"{prefix}_route",
        required=(
            f"streamvault.destination:{contract['route']}",
            contract["fixture_marker"],
        ),
        timeout=timeout,
    )
    client.focus_and_activate_browse_entry(contract["entry_marker"], timeout=timeout)
    client.wait_for(
        f"{prefix}_library",
        required=("Filters & Sort", contract["fixture_marker"]),
        timeout=timeout,
    )
    for _ in range(20):
        client.shell("input", "swipe", "960", "900", "960", "250", "500")
    client.wait_for(
        f"{prefix}_ready",
        required=(contract["page_marker"],),
        timeout=timeout,
    )
    client.focus_and_activate_load_more(timeout=timeout)
    for _ in range(4):
        client.shell("input", "swipe", "960", "900", "960", "250", "500")
    client.wait_for(
        f"{prefix}_loaded",
        required=(contract["loaded_marker"],),
        forbidden=(contract["page_marker"],),
        timeout=timeout,
    )
    return [
        f"{prefix}_route",
        f"{prefix}_library",
        f"{prefix}_ready",
        f"{prefix}_loaded",
    ]


def ensure_secondary_favorite(
    client: AdbClient,
    package: str,
    activity: str,
    content_type: str,
    timeout: float,
) -> list[str]:
    """Ensure the second fixture item is favorited for a two-card reorder proof."""

    contract = browse_reorder_contract(content_type)
    category_marker = "Fixture Movies" if content_type == "movies" else "Fixture Series"
    prefix = f"{content_type}_second_favorite"
    # A detail Back can restore the Favorites grid as the selected surface.
    # Recreate the activity through Home so the next route starts on the modern
    # preview and exposes its Categories action consistently.
    client.navigate("home", package, activity)
    client.wait_for(
        f"{prefix}_initial_home",
        required=("streamvault.destination:home", "Fixture Movie One"),
        timeout=timeout,
    )
    client.navigate(contract["route"], package, activity)
    client.wait_for(
        f"{prefix}_route",
        required=(
            f"streamvault.destination:{contract['route']}",
            contract["first_marker"],
            contract["second_marker"],
        ),
        timeout=timeout,
    )
    client.focus_and_activate_browse_action("Categories", timeout=timeout)
    client.wait_for(
        f"{prefix}_picker",
        required=("Browse categories", category_marker),
        timeout=timeout,
    )
    client.focus_and_activate_marker(category_marker, timeout=timeout)
    client.wait_for(
        f"{prefix}_category",
        required=(
            f"streamvault.destination:{contract['route']}",
            contract["first_marker"],
            contract["second_marker"],
        ),
        timeout=timeout,
    )
    client.focus_and_activate_browse_card(contract["second_marker"], timeout=timeout)
    detail_required = (
        (contract["second_marker"], "Copy URL")
        if content_type == "movies"
        else (contract["second_marker"], "Season 1")
    )
    client.wait_for(f"{prefix}_detail", required=detail_required, timeout=timeout)
    _ensure_favorite(client, timeout=timeout)
    client.key("KEYCODE_BACK")
    client.wait_for(
        f"{prefix}_after_detail",
        required=(
            f"streamvault.destination:{contract['route']}",
            contract["second_marker"],
        ),
        timeout=timeout,
    )
    client.navigate("home", package, activity)
    client.wait_for(
        f"{prefix}_home",
        required=("streamvault.destination:home", "Fixture Movie One"),
        timeout=timeout,
    )
    return [
        f"{prefix}_initial_home",
        f"{prefix}_route",
        f"{prefix}_picker",
        f"{prefix}_category",
        f"{prefix}_detail",
        f"{prefix}_after_detail",
        f"{prefix}_home",
    ]


def run_browse_reorder(
    client: AdbClient,
    package: str,
    activity: str,
    content_type: str,
    timeout: float,
) -> list[str]:
    """Prove browse reorder changes, persists, and can be restored."""

    contract = browse_reorder_contract(content_type)
    prefix = f"{content_type}_browse_reorder"

    def enter_reorder(stage: str) -> str:
        client.navigate(contract["route"], package, activity)
        client.wait_for(
            f"{prefix}_{stage}_route",
            required=(
                f"streamvault.destination:{contract['route']}",
                contract["first_marker"],
                contract["second_marker"],
            ),
            timeout=timeout,
        )
        client.focus_and_activate_browse_action("Categories", timeout=timeout)
        client.wait_for(
            f"{prefix}_{stage}_picker",
            required=("Browse categories", contract["category_marker"]),
            timeout=timeout,
        )
        client.focus_and_long_press_marker(contract["category_marker"], timeout=timeout)
        client.wait_for(
            f"{prefix}_{stage}_options",
            required=(contract["category_marker"], contract["options_marker"]),
            timeout=timeout,
        )
        client.focus_and_activate_dialog_action((rf"^{re.escape(contract['options_marker'])}$",), timeout=timeout)
        return client.wait_for(
            f"{prefix}_{stage}_mode",
            required=(
                contract["mode_marker"],
                contract["first_marker"],
                contract["second_marker"],
            ),
            timeout=timeout,
        )

    mode_dump = enter_reorder("initial")
    original_order = ordered_reorder_markers(
        mode_dump,
        (contract["first_marker"], contract["second_marker"]),
    )
    valid_orders = [
        [contract["first_marker"], contract["second_marker"]],
        [contract["second_marker"], contract["first_marker"]],
    ]
    if original_order not in valid_orders:
        raise CatalogValidationError(
            f"Unexpected {content_type} reorder order: {', '.join(original_order)}."
        )

    changed_order = valid_orders[1] if original_order == valid_orders[0] else valid_orders[0]
    move_marker, move_direction = reorder_move_action(
        original_order,
        changed_order,
        contract["first_marker"],
        contract["second_marker"],
    )
    client.focus_and_activate_reorder_card(move_marker, timeout=timeout)
    client.key(move_direction)
    client.wait_for_marker_order(
        f"{prefix}_changed",
        (contract["first_marker"], contract["second_marker"]),
        changed_order,
        timeout=timeout,
    )
    client.focus_and_activate_reorder_save(timeout=timeout)
    saved_dump = client.wait_for_marker_order(
        f"{prefix}_saved",
        (contract["first_marker"], contract["second_marker"]),
        changed_order,
        timeout=timeout,
    )
    if contract["mode_marker"] in extract_ui_strings(saved_dump):
        raise CatalogValidationError(f"{content_type} reorder remained in edit mode after Save Order.")

    persisted_dump = enter_reorder("persisted")
    persisted_order = ordered_reorder_markers(
        persisted_dump,
        (contract["first_marker"], contract["second_marker"]),
    )
    if persisted_order != changed_order:
        raise CatalogValidationError(
            f"{content_type} reorder did not persist: expected {', '.join(changed_order)}, "
            f"got {', '.join(persisted_order)}."
        )

    move_marker, move_direction = reorder_move_action(
        changed_order,
        original_order,
        contract["first_marker"],
        contract["second_marker"],
    )
    client.focus_and_activate_reorder_card(move_marker, timeout=timeout)
    client.key(move_direction)
    client.wait_for_marker_order(
        f"{prefix}_restored",
        (contract["first_marker"], contract["second_marker"]),
        original_order,
        timeout=timeout,
    )
    client.focus_and_activate_reorder_save(timeout=timeout)
    restored_saved_dump = client.wait_for_marker_order(
        f"{prefix}_restored_saved",
        (contract["first_marker"], contract["second_marker"]),
        original_order,
        timeout=timeout,
    )
    if contract["mode_marker"] in extract_ui_strings(restored_saved_dump):
        raise CatalogValidationError(f"{content_type} reorder remained in edit mode after restore Save Order.")
    return [
        f"{prefix}_initial_route",
        f"{prefix}_initial_picker",
        f"{prefix}_initial_options",
        f"{prefix}_initial_mode",
        f"{prefix}_changed",
        f"{prefix}_saved",
        f"{prefix}_persisted_mode",
        f"{prefix}_restored",
        f"{prefix}_restored_saved",
    ]


def run_journey(client: AdbClient, package: str, activity: str, timeout: float) -> list[str]:
    client.shell("am", "force-stop", package)
    client.shell("am", "start", "-W", "-n", f"{package}/{activity}")
    client.wait_for(
        "home",
        required=("streamvault.destination:home", "Fixture Movie One"),
        forbidden=("Sync needed",),
        timeout=timeout,
    )
    client.shell("input", "swipe", "960", "900", "960", "320", "500")
    client.wait_for("home_series_shelf", required=("streamvault.destination:home", "Fixture Series One"), timeout=timeout)

    client.navigate("movies", package, activity)
    client.wait_for(
        "movies_browse",
        required=("streamvault.destination:movies", "Fixture Movie One", "Fixture Movie Two"),
        timeout=timeout,
    )
    client.focus_and_activate_browse_entry(timeout=timeout)
    client.wait_for(
        "movies_full_library",
        required=("streamvault.destination:movies", "Filters & Sort", "Fixture Movie One", "Fixture Movie Two"),
        timeout=timeout,
    )
    client.key("KEYCODE_BACK")
    client.wait_for(
        "movies_after_full_library",
        required=("streamvault.destination:movies", "Browse Full Movie Library", "Top Rated", "Newest Movies"),
        timeout=timeout,
    )
    # The selected-library grid remembers its last scroll offset across Back;
    # return it to the top before reusing the card-focus probe for Movie One.
    for _ in range(4):
        client.shell("input", "swipe", "960", "250", "960", "900", "500")
    client.focus_and_activate_browse_card("Fixture Movie One", timeout=timeout)
    client.wait_for("movie_detail", required=("Fixture Movie One", "Play", "Copy URL", "Download", "Cast"), timeout=timeout)
    client.focus_and_activate_matching((r"^Download$",), timeout=timeout)
    _ensure_favorite(client, timeout=timeout)
    client.key("KEYCODE_BACK")
    client.wait_for("movies_after_detail", required=("streamvault.destination:movies", "Fixture Movie One"), timeout=timeout)
    client.navigate("downloads", package, activity)
    client.wait_for_download_completed(
        "movie_download_completed",
        "Fixture Movie One",
        timeout=timeout,
    )
    movie_second_favorite_surfaces = ensure_secondary_favorite(
        client,
        package,
        activity,
        "movies",
        timeout,
    )
    client.navigate("movies", package, activity)
    client.wait_for(
        "movies_before_saved",
        required=("streamvault.destination:movies", "Fixture Movie One", "Fixture Movie Two"),
        timeout=timeout,
    )
    client.tap_marker("Saved")
    client.wait_for("movies_saved", required=("streamvault.destination:movies", "Fixture Movie One", "Saved"), timeout=timeout)

    client.navigate("series", package, activity)
    client.wait_for(
        "series_browse",
        required=("streamvault.destination:series", "Fixture Series One", "Fixture Series Two"),
        timeout=timeout,
    )
    client.focus_and_activate_browse_card("Fixture Series One", timeout=timeout)
    client.wait_for("series_detail", required=("Fixture Series One", "Season 1"), timeout=timeout)
    _ensure_favorite(client, timeout=timeout)
    client.wait_for_any("series_favorite", ("Remove from favourites", "Remove from favorites"), timeout=timeout)
    for _ in range(3):
        client.shell("input", "swipe", "960", "900", "960", "260", "500")
    client.wait_for(
        "series_episodes",
        required=("Episodes (2)", "Fixture Series One - Pilot", "Fixture Series One - Second Signal"),
        timeout=timeout,
    )
    client.key("KEYCODE_BACK")
    client.wait_for("series_after_detail", required=("streamvault.destination:series", "Fixture Series One"), timeout=timeout)

    series_second_favorite_surfaces = ensure_secondary_favorite(
        client,
        package,
        activity,
        "series",
        timeout,
    )
    movie_browse_reorder_surfaces = run_browse_reorder(
        client,
        package,
        activity,
        "movies",
        timeout,
    )
    client.navigate("home", package, activity)
    client.wait_for(
        "home_before_series_reorder",
        required=("streamvault.destination:home", "Fixture Movie One"),
        timeout=timeout,
    )
    series_browse_reorder_surfaces = run_browse_reorder(
        client,
        package,
        activity,
        "series",
        timeout,
    )

    # Detail screens intentionally omit the shell; the preceding Back returns to Series browse
    # before the normal top-navigation path is exercised here.
    client.navigate("search", package, activity)
    client.wait_for_any(
        "search_empty",
        ("Search...", "Search everything", "Search the library"),
        timeout=timeout,
    )
    # SearchInput is already the focused TV control when Search opens; center activates its
    # editable field (a coordinate tap does not reliably switch TV read-only mode).
    client.key("KEYCODE_DPAD_CENTER")
    # Send one character at a time.  API 36 TV occasionally drops an adjacent
    # key when the Compose text field is still switching out of read-only mode.
    for character in "Fixture":
        client.shell("input", "text", character)
        time.sleep(0.1)
    # Commit the TV text field before attempting to scroll the result column.  Without an IME
    # action, DPAD/swipe input remains owned by the editable control and the result rows stay
    # below the viewport.
    client.key("KEYCODE_ENTER")
    client.wait_for(
        "search_fixture",
        required=("5 results", "Live TV 1", "Movies 2", "Series 2"),
        timeout=timeout,
    )
    for _ in range(3):
        client.shell("input", "swipe", "960", "900", "960", "260", "500")
    client.wait_for(
        "search_fixture_content",
        required=("Fixture Movie One", "Fixture Series One"),
        timeout=timeout,
    )
    client.navigate("settings", package, activity)
    client.wait_for(
        "settings_route",
        required=("streamvault.destination:settings",),
        timeout=timeout,
    )
    client.open_settings_browsing(timeout=timeout)
    client.set_infinite_scroll(False, timeout=timeout)
    run_selected_library_pagination(client, package, activity, "movies", timeout)
    # Recreate the activity between deep selected-library grids so the Series
    # route starts from a deterministic shell focus position.
    client.navigate("home", package, activity)
    client.wait_for(
        "home_before_series_pagination",
        required=("streamvault.destination:home", "Fixture Movie One"),
        timeout=timeout,
    )
    run_selected_library_pagination(client, package, activity, "series", timeout)
    # After appending the second page, focus can remain inside the deep grid
    # and repeated DPAD_UP presses do not reliably reach the shell rail.  Reset
    # the top-level surface through the production activity entry point before
    # exercising the Settings route again.
    client.navigate("home", package, activity)
    client.wait_for(
        "home_after_pagination",
        required=("streamvault.destination:home", "Fixture Movie One"),
        timeout=timeout,
    )
    client.navigate("settings", package, activity)
    client.wait_for(
        "settings_route_after_pagination",
        required=("streamvault.destination:settings",),
        timeout=timeout,
    )
    client.open_settings_browsing(timeout=timeout)
    client.set_infinite_scroll(True, timeout=timeout)
    # Re-enter the Settings destination so the customization helper starts
    # from the category rail rather than the Infinite scroll content row.
    client.navigate("settings", package, activity)
    client.wait_for(
        "settings_route_before_customization",
        required=("streamvault.destination:settings",),
        timeout=timeout,
    )
    client.open_settings_customization(timeout=timeout)
    client.wait_for(
        "dashboard_customization",
        required=("Customize Home", "Visible on Home", "Cancel", "Save Order"),
        timeout=timeout,
    )
    # The dialog initially focuses the first enabled shelf's Remove action.
    # Remove it, then cancel through the footer to prove the draft is not persisted.
    client.key("KEYCODE_DPAD_CENTER")
    client.wait_for(
        "dashboard_customization_removed",
        required=("Recent Channels", "Save Order"),
        forbidden=("Favorite Channels",),
        timeout=timeout,
    )
    client.focus_and_activate_dialog_action((r"^Cancel$",), timeout=timeout)
    client.wait_for(
        "dashboard_customization_cancelled",
        required=("streamvault.destination:settings", "Customize Home", "7 shelves"),
        forbidden=("Visible on Home",),
        timeout=timeout,
    )

    # Repeat the edit, save it, then reset and save the default order.  The row
    # count is the durable semantic signal for both save operations.
    client.key("KEYCODE_DPAD_CENTER")
    client.wait_for("dashboard_customization_resave", required=("Visible on Home", "Save Order"), timeout=timeout)
    client.key("KEYCODE_DPAD_CENTER")
    client.focus_and_activate_dialog_action((r"^Save Order$",), timeout=timeout)
    client.wait_for(
        "dashboard_customization_saved",
        required=("streamvault.destination:settings", "Customize Home", "6 shelves"),
        forbidden=("Visible on Home",),
        timeout=timeout,
    )
    client.key("KEYCODE_DPAD_CENTER")
    client.wait_for("dashboard_customization_reset", required=("Visible on Home", "Save Order"), timeout=timeout)
    client.focus_and_activate_dialog_action((r"^Reset$",), timeout=timeout)
    client.focus_and_activate_dialog_action((r"^Save Order$",), timeout=timeout)
    client.wait_for(
        "dashboard_customization_restored",
        required=("streamvault.destination:settings", "Customize Home", "7 shelves"),
        forbidden=("Visible on Home",),
        timeout=timeout,
    )
    return [
        "home",
        "movies_browse",
        "movies_full_library",
        "movies_after_full_library",
        "movie_detail",
        "movie_download_completed",
        "movies_before_saved",
        *movie_second_favorite_surfaces,
        "movies_saved",
        "series_browse",
        "series_detail",
        *series_second_favorite_surfaces,
        *movie_browse_reorder_surfaces,
        "home_before_series_reorder",
        *series_browse_reorder_surfaces,
        "search_fixture",
        "search_fixture_content",
        "settings_route",
        "settings_browsing_ready",
        "settings_infinite_scroll_updated",
        "movies_pagination_route",
        "movies_pagination_library",
        "movies_pagination_ready",
        "movies_pagination_loaded",
        "series_pagination_route",
        "series_pagination_library",
        "series_pagination_ready",
        "series_pagination_loaded",
        "home_before_series_pagination",
        "home_after_pagination",
        "settings_route_after_pagination",
        "settings_route_before_customization",
        "settings_customization_ready",
        "dashboard_customization",
        "dashboard_customization_cancelled",
        "dashboard_customization_saved",
        "dashboard_customization_restored",
    ]


def _has_marker(client: AdbClient, patterns: Sequence[str]) -> bool:
    dump = client.snapshot("favorite_probe")
    values = extract_ui_strings(dump)
    return any(re.search(pattern, value, re.IGNORECASE) for pattern in patterns for value in values)


def _ensure_favorite(client: AdbClient, *, timeout: float) -> None:
    remove_patterns = (r"Remove from favourites", r"Remove from favorites")
    add_patterns = (r"Add to favourites", r"Add to favorites")
    if _has_marker(client, remove_patterns):
        return
    if not _has_marker(client, add_patterns):
        raise CatalogValidationError("Detail screen did not expose a favorite toggle.")
    client.focus_and_activate_matching(add_patterns, timeout=timeout)
    client.wait_for_any("favorite_toggle", remove_patterns, timeout=timeout)


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", help="Path to adb.exe; defaults to local.properties or E:\\androidSdk")
    parser.add_argument("--serial", help="ADB serial; otherwise use the first connected device")
    parser.add_argument("--package", default=DEFAULT_PACKAGE)
    parser.add_argument("--activity", default=DEFAULT_ACTIVITY)
    parser.add_argument("--output-directory", default="build/catalog-validation")
    parser.add_argument("--timeout", type=float, default=DEFAULT_TIMEOUT_SECONDS)
    args = parser.parse_args(argv)

    root = Path(__file__).resolve().parents[1]
    output_directory = (root / args.output_directory).resolve()
    report = {
        "package": args.package,
        "serial": args.serial,
        "outputDirectory": str(output_directory),
        "passed": False,
    }
    try:
        adb = resolve_adb(root, args.adb)
        client = AdbClient(adb, args.serial, output_directory)
        client.check_device()
        report["serial"] = client.serial
        report["adb"] = str(adb)
        report["surfaces"] = run_journey(client, args.package, args.activity, args.timeout)
        report["passed"] = True
    except (CatalogValidationError, AssertionError, subprocess.TimeoutExpired) as exc:
        report["failure"] = str(exc)
        print(f"Catalog connected validation failed: {exc}", file=sys.stderr)
    finally:
        output_directory.mkdir(parents=True, exist_ok=True)
        (output_directory / "report.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2))
    return 0 if report["passed"] else 2


if __name__ == "__main__":
    raise SystemExit(main())
