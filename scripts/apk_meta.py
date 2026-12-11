#!/usr/bin/env python3
"""Read packageName / versionName from an APK via local file or HTTP Range.

Fetches only the zip EOCD, central directory, and AndroidManifest.xml entry,
then runs aapt dump badging on a tiny zip that contains that one file.
"""

from __future__ import annotations

import re
import struct
import subprocess
import tempfile
import urllib.error
import urllib.request
import zlib
from pathlib import Path
from typing import Callable

USER_AGENT = "Yuan-jia-catalog-updater/1.0 (+https://github.com/Ayideyia/Yuan-jia)"
AAPT_CANDIDATES = [
    Path("/mnt/bot/box/tools/android-sdk/build-tools/35.0.0/aapt"),
    Path("/usr/local/lib/android/sdk/build-tools/35.0.0/aapt"),
    Path("/usr/lib/android-sdk/build-tools/35.0.0/aapt"),
]
PACKAGE_RE = re.compile(
    r"package: name='([^']*)'(?:.*versionName='([^']*)')?",
    re.DOTALL,
)

# Download keys to avoid when a better main/TV build exists.
SKIP_KEY_PARTS = (
    "legacy",
    "allstorage",
    "guard",
    "root",
    "lite",
    "phone",
    "mobile",
    "rescue",
    "screensaver",
)


def find_aapt() -> Path:
    for path in AAPT_CANDIDATES:
        if path.is_file():
            return path
    import os

    home = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if home:
        bt = Path(home) / "build-tools"
        if bt.is_dir():
            versions = sorted(bt.iterdir(), reverse=True)
            for ver in versions:
                cand = ver / "aapt"
                if cand.is_file():
                    return cand
    raise FileNotFoundError("aapt not found")


def _u16(data: bytes, off: int) -> int:
    return struct.unpack_from("<H", data, off)[0]


def _u32(data: bytes, off: int) -> int:
    return struct.unpack_from("<I", data, off)[0]


def _http_range(url: str, start: int, end: int, timeout: int = 60) -> bytes:
    """Inclusive byte range GET. end is inclusive."""
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    req.add_header("Range", f"bytes={start}-{end}")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            data = resp.read()
            if resp.status not in (200, 206):
                raise IOError(f"HTTP {resp.status} for range {start}-{end}")
            return data
    except urllib.error.HTTPError as e:
        raise IOError(f"HTTP {e.code} for range {start}-{end}") from e


def _http_size(url: str, timeout: int = 60) -> int:
    headers = {"User-Agent": USER_AGENT}
    # Prefer HEAD Content-Length; fall back to Range probe.
    req = urllib.request.Request(url, headers=headers, method="HEAD")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            cl = resp.headers.get("Content-Length")
            if cl and cl.isdigit():
                return int(cl)
    except Exception:
        pass
    req = urllib.request.Request(url, headers=headers)
    req.add_header("Range", "bytes=0-0")
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        cr = resp.headers.get("Content-Range") or ""
        # bytes 0-0/12345
        if "/" in cr:
            total = cr.rsplit("/", 1)[-1]
            if total.isdigit():
                return int(total)
        cl = resp.headers.get("Content-Length")
        if cl and cl.isdigit() and resp.status == 200:
            return int(cl)
    raise IOError(f"cannot determine size for {url}")


def _find_eocd(tail: bytes) -> int:
    # EOCD signature 0x06054b50; comment length at +20 must fit the buffer.
    for i in range(len(tail) - 22, -1, -1):
        if _u32(tail, i) == 0x06054B50 and i + 22 + _u16(tail, i + 20) == len(tail):
            return i
    raise IOError("EOCD not found")


def _read_manifest_bytes(read_at: Callable[[int, int], bytes], size: int) -> bytes:
    scan = min(size, 65557)
    tail = read_at(size - scan, size - 1)
    eocd = _find_eocd(tail)
    cd_size = _u32(tail, eocd + 12)
    cd_off = _u32(tail, eocd + 16)
    if cd_size <= 0 or cd_off >= size:
        raise IOError("bad central directory")
    cd = read_at(cd_off, cd_off + cd_size - 1)
    p = 0
    while p + 46 <= len(cd) and _u32(cd, p) == 0x02014B50:
        method = _u16(cd, p + 10)
        comp_size = _u32(cd, p + 20)
        raw_size = _u32(cd, p + 24)
        name_len = _u16(cd, p + 28)
        extra_len = _u16(cd, p + 30)
        comment_len = _u16(cd, p + 32)
        local_off = _u32(cd, p + 42)
        name = cd[p + 46 : p + 46 + name_len].decode("utf-8", errors="replace")
        if name == "AndroidManifest.xml":
            # local header + name + extra + data
            header = read_at(local_off, local_off + 29)
            if _u32(header, 0) != 0x04034B50:
                raise IOError("bad local header")
            loc_name = _u16(header, 26)
            loc_extra = _u16(header, 28)
            data_off = local_off + 30 + loc_name + loc_extra
            packed = read_at(data_off, data_off + comp_size - 1)
            if method == 0:
                raw = packed
            elif method == 8:
                raw = zlib.decompress(packed, -15)
            else:
                raise IOError(f"unsupported method {method}")
            if len(raw) != raw_size:
                # allow inflate without exact size check if close
                pass
            return raw
        p += 46 + name_len + extra_len + comment_len
    raise IOError("AndroidManifest.xml not found")


def _manifest_from_file(path: Path) -> bytes:
    size = path.stat().st_size

    def read_at(start: int, end: int) -> bytes:
        with path.open("rb") as fh:
            fh.seek(start)
            return fh.read(end - start + 1)

    return _read_manifest_bytes(read_at, size)


def _manifest_from_url(url: str) -> bytes:
    size = _http_size(url)

    def read_at(start: int, end: int) -> bytes:
        return _http_range(url, start, end)

    return _read_manifest_bytes(read_at, size)


def _aapt_from_manifest(manifest: bytes, aapt: Path | None = None) -> tuple[str, str]:
    aapt = aapt or find_aapt()
    # Build a stored-only zip with AndroidManifest.xml
    name = b"AndroidManifest.xml"
    local = struct.pack(
        "<IHHHHHIIIHH",
        0x04034B50,
        20,
        0,
        0,  # stored
        0,
        0,
        0,  # crc ignored by aapt for dump in practice; set below
        len(manifest),
        len(manifest),
        len(name),
        0,
    )
    crc = zlib.crc32(manifest) & 0xFFFFFFFF
    local = struct.pack(
        "<IHHHHHIIIHH",
        0x04034B50,
        20,
        0,
        0,
        0,
        0,
        crc,
        len(manifest),
        len(manifest),
        len(name),
        0,
    )
    local_off = 0
    cd = struct.pack(
        "<IHHHHHHIIIHHHHHII",
        0x02014B50,
        20,
        20,
        0,
        0,
        0,
        0,
        crc,
        len(manifest),
        len(manifest),
        len(name),
        0,
        0,
        0,
        0,
        0,
        local_off,
    )
    eocd = struct.pack(
        "<IHHHHIIH",
        0x06054B50,
        0,
        0,
        1,
        1,
        len(cd) + len(name),
        len(local) + len(name) + len(manifest),
        0,
    )
    blob = local + name + manifest + cd + name + eocd
    with tempfile.TemporaryDirectory() as tmp:
        apk = Path(tmp) / "m.apk"
        apk.write_bytes(blob)
        proc = subprocess.run(
            [str(aapt), "dump", "badging", str(apk)],
            capture_output=True,
            text=True,
            errors="replace",
        )
        out = (proc.stdout or "") + "\n" + (proc.stderr or "")
    m = re.search(r"package: name='([^']*)'.*versionName='([^']*)'", out)
    if not m:
        # try line-based
        for line in out.splitlines():
            if line.startswith("package:"):
                m2 = re.search(r"name='([^']*)'", line)
                m3 = re.search(r"versionName='([^']*)'", line)
                if m2 and m3:
                    return m2.group(1), m3.group(1)
        raise IOError(f"aapt did not print package/versionName: {out[:300]}")
    return m.group(1), m.group(2)


def read_local(path: Path | str) -> tuple[str, str]:
    manifest = _manifest_from_file(Path(path))
    return _aapt_from_manifest(manifest)


def read_url(url: str) -> tuple[str, str]:
    manifest = _manifest_from_url(url)
    return _aapt_from_manifest(manifest)


def key_skipped(key: str) -> bool:
    low = key.lower()
    return any(part in low for part in SKIP_KEY_PARTS)


def score_download_key(key: str) -> tuple[int, int, str]:
    """Lower is better."""
    if key_skipped(key):
        return (900, 0, key)
    low = key.lower()
    if low.startswith("tv_"):
        tier = 0
    elif low == "standard_universal":
        tier = 1
    elif low in ("universal", "standard"):
        tier = 2
    elif "arm64" in low:
        tier = 3
    elif "armeabi" in low or "armv7" in low:
        tier = 4
    else:
        tier = 5
    # Prefer exact known names slightly
    return (tier, len(key), key)


def choose_download(
    downloads: dict[str, str],
    *,
    package_id: str | None = None,
    probe: Callable[[str], str] | None = None,
) -> tuple[str, str]:
    """Pick (key, url). If package_id and probe are set, require package match."""
    items = [(k, u) for k, u in downloads.items() if isinstance(u, str) and u.lower().endswith(".apk")]
    if not items:
        raise ValueError("no apk downloads")
    items.sort(key=lambda ku: score_download_key(ku[0]))
    if package_id is None or probe is None:
        return items[0]
    errors: list[str] = []
    for key, url in items:
        try:
            pkg = probe(url)
        except Exception as e:  # noqa: BLE001
            errors.append(f"{key}: {e}")
            continue
        if pkg == package_id:
            return key, url
    # Fall back to best non-skipped even if probe failed
    for key, url in items:
        if not key_skipped(key):
            return key, url
    raise ValueError("no matching download: " + "; ".join(errors[:3]))


if __name__ == "__main__":
    import sys

    if len(sys.argv) < 2:
        print("usage: apk_meta.py <apk-or-url>", file=sys.stderr)
        sys.exit(2)
    target = sys.argv[1]
    if target.startswith("http://") or target.startswith("https://"):
        pkg, ver = read_url(target)
    else:
        pkg, ver = read_local(target)
    print(f"{pkg} {ver}")
