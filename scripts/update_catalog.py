#!/usr/bin/env python3
"""Weekly catalog refresher for Yuan-jia.

Updates stars / license / latest_release / downloads for apps already listed in
app/assets/catalog.json. Does not add/remove apps or categories, and never
rewrites description / notes / tv_friendly / id.
Also keeps latest_release.version_name (APK android:versionName) in sync via
HTTP Range reads when downloads change or the field is missing.

Usage:
  python3 scripts/update_catalog.py --dry-run
  python3 scripts/update_catalog.py --dry-run --report /tmp/report.json
  python3 scripts/update_catalog.py            # write catalog if changed
  python3 scripts/update_catalog.py --apply-git  # also commit (CI)
"""

from __future__ import annotations

import argparse
import html
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from apk_meta import choose_download, read_url

ROOT = Path(__file__).resolve().parents[1]
CATALOG_PATH = ROOT / "app" / "assets" / "catalog.json"
MANIFEST_PATH = ROOT / "app" / "AndroidManifest.xml"
REPO_SLUG = "Ayideyia/Yuan-jia"

GH_DOWNLOAD_RE = re.compile(
    r"^https://github\.com/([^/]+)/([^/]+)/releases/download/([^/]+)/(.+)$"
)
VERSION_IN_TEXT_RE = re.compile(
    r"v?\d+(?:\.\d+)+(?:[-._]?(?:alpha|beta|rc|pre|dev|snapshot)[0-9.]*)?",
    re.IGNORECASE,
)
TAG_PREFIX_RE = re.compile(
    r"^([A-Za-z][A-Za-z0-9]*(?:-[A-Za-z][A-Za-z0-9]*)*)-v?\d"
)

USER_AGENT = "Yuan-jia-catalog-updater/1.0 (+https://github.com/Ayideyia/Yuan-jia)"

# App-name overrides when downloads are not on GitHub Releases.
SPECIAL_APPS = {
    "VLC for Android": {
        "owner": "videolan",
        "repo": "vlc-android",
        "kind": "vlc",
    },
    "Kodi": {
        "owner": "xbmc",
        "repo": "xbmc",
        "kind": "kodi",
    },
}


@dataclass
class Change:
    name: str
    fields: dict[str, Any] = field(default_factory=dict)
    kept_reason: str | None = None
    errors: list[str] = field(default_factory=list)


class GitHubClient:
    def __init__(self, token: str | None):
        self.token = token
        self._repo_cache: dict[str, dict[str, Any]] = {}
        self._releases_cache: dict[str, list[dict[str, Any]]] = {}

    def _request(self, url: str, accept: str = "application/vnd.github+json") -> Any:
        headers = {
            "Accept": accept,
            "User-Agent": USER_AGENT,
        }
        if self.token:
            headers["Authorization"] = f"Bearer {self.token}"
        if "api.github.com" in url:
            headers["X-GitHub-Api-Version"] = "2022-11-28"
        req = urllib.request.Request(url, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                body = resp.read()
                link = resp.headers.get("Link", "")
                return body, link
        except urllib.error.HTTPError as e:
            detail = e.read().decode("utf-8", errors="replace")[:300]
            raise RuntimeError(f"HTTP {e.code} for {url}: {detail}") from e

    def get_json(self, url: str) -> Any:
        body, _ = self._request(url)
        return json.loads(body.decode("utf-8"))

    def get_text(self, url: str) -> str:
        body, _ = self._request(url, accept="text/html,application/xhtml+xml,*/*")
        return body.decode("utf-8", errors="replace")

    def repo(self, owner: str, repo: str) -> dict[str, Any]:
        key = f"{owner}/{repo}"
        if key not in self._repo_cache:
            self._repo_cache[key] = self.get_json(
                f"https://api.github.com/repos/{owner}/{repo}"
            )
        return self._repo_cache[key]

    def releases(self, owner: str, repo: str) -> list[dict[str, Any]]:
        key = f"{owner}/{repo}"
        if key in self._releases_cache:
            return self._releases_cache[key]
        out: list[dict[str, Any]] = []
        url = f"https://api.github.com/repos/{owner}/{repo}/releases?per_page=100"
        while url:
            body, link = self._request(url)
            chunk = json.loads(body.decode("utf-8"))
            if not isinstance(chunk, list):
                raise RuntimeError(f"Unexpected releases payload for {key}")
            out.extend(chunk)
            url = _next_link(link)
            # Soft cap: 10 pages is enough for catalog refresh.
            if len(out) >= 1000:
                break
        self._releases_cache[key] = out
        return out


def _next_link(link_header: str) -> str | None:
    if not link_header:
        return None
    for part in link_header.split(","):
        part = part.strip()
        if 'rel="next"' in part:
            m = re.search(r"<([^>]+)>", part)
            if m:
                return m.group(1)
    return None


def resolve_token() -> str | None:
    for key in ("GITHUB_TOKEN", "GH_TOKEN"):
        val = os.environ.get(key)
        if val:
            return val
    try:
        return subprocess.check_output(
            ["gh", "auth", "token"], text=True, stderr=subprocess.DEVNULL
        ).strip() or None
    except (subprocess.CalledProcessError, FileNotFoundError):
        return None


def read_app_version_name(manifest: Path = MANIFEST_PATH) -> str:
    text = manifest.read_text(encoding="utf-8")
    m = re.search(r'android:versionName="([^"]+)"', text)
    if not m:
        raise RuntimeError(f"android:versionName not found in {manifest}")
    return m.group(1)


def release_tag_for_version(version_name: str) -> str:
    return version_name if version_name.startswith("v") else f"v{version_name}"


def dump_catalog(data: dict[str, Any], path: Path) -> None:
    text = json.dumps(data, ensure_ascii=False, indent=2)
    path.write_text(text, encoding="utf-8")



def assign_latest_release(
    app: dict[str, Any],
    *,
    version: str,
    published_at: str,
    prerelease: bool,
    version_name: str | None = None,
) -> dict[str, Any]:
    """Replace latest_release while preserving version_name unless a new one is given."""
    old = dict(app.get("latest_release") or {})
    vn = version_name if version_name is not None else old.get("version_name")
    new_lr: dict[str, Any] = {
        "version": version,
        "published_at": published_at,
        "prerelease": prerelease,
    }
    if isinstance(vn, str) and vn:
        new_lr["version_name"] = vn
    app["latest_release"] = new_lr
    return new_lr


def ensure_apk_version_name(
    app: dict[str, Any],
    change: Change,
    previous_downloads: dict[str, str],
) -> None:
    """Fill or refresh latest_release.version_name from the APK that matches app id.

    Re-reads only when downloads changed or version_name is missing. Uses HTTP
    Range so the weekly job does not download full APKs.
    """
    lr = dict(app.get("latest_release") or {})
    downloads = dict(app.get("downloads") or {})
    existing = lr.get("version_name")
    downloads_changed = downloads != previous_downloads
    if isinstance(existing, str) and existing and not downloads_changed:
        # Keep key order stable.
        assign_latest_release(
            app,
            version=lr.get("version", ""),
            published_at=lr.get("published_at", ""),
            prerelease=bool(lr.get("prerelease", False)),
            version_name=existing,
        )
        return

    package_id = app.get("id")
    if not isinstance(package_id, str) or not package_id:
        change.errors.append("missing app id; skipped version_name")
        return
    if not downloads:
        change.errors.append("no downloads; skipped version_name")
        return

    def probe_pkg(url: str) -> str:
        pkg, _ver = read_url(url)
        return pkg

    try:
        key, url = choose_download(downloads, package_id=package_id, probe=probe_pkg)
        pkg, ver = read_url(url)
    except Exception as e:  # noqa: BLE001
        change.errors.append(f"version_name: {e}")
        # Preserve previous value if any.
        if isinstance(existing, str) and existing:
            assign_latest_release(
                app,
                version=lr.get("version", ""),
                published_at=lr.get("published_at", ""),
                prerelease=bool(lr.get("prerelease", False)),
                version_name=existing,
            )
        return

    if pkg != package_id:
        change.errors.append(
            f"version_name: chosen {key} package {pkg} != id {package_id}"
        )
        if isinstance(existing, str) and existing:
            assign_latest_release(
                app,
                version=lr.get("version", ""),
                published_at=lr.get("published_at", ""),
                prerelease=bool(lr.get("prerelease", False)),
                version_name=existing,
            )
        return

    if existing != ver:
        change.fields["version_name"] = {"old": existing, "new": ver, "download_key": key}
    assign_latest_release(
        app,
        version=lr.get("version", ""),
        published_at=lr.get("published_at", ""),
        prerelease=bool(lr.get("prerelease", False)),
        version_name=ver,
    )


def parse_repo_from_downloads(downloads: dict[str, str]) -> tuple[str, str, str] | None:
    """Return (owner, repo, current_tag) from the first GitHub download URL."""
    for url in downloads.values():
        m = GH_DOWNLOAD_RE.match(url)
        if m:
            return m.group(1), m.group(2), m.group(3)
    return None


def infer_tag_prefix(tag: str) -> str | None:
    """e.g. tv-player-v0.17.0 -> 'tv-player-v'; phone-v0.17.0 -> 'phone-v'."""
    m = TAG_PREFIX_RE.match(tag)
    if not m:
        return None
    # Only treat as a line prefix when the tag is not a plain version.
    if re.match(r"^v?\d", tag):
        return None
    prefix_name = m.group(1)
    # Keep the separator style used by the tag: '-v' vs '-'
    after = tag[len(prefix_name) :]
    if after.startswith("-v"):
        return prefix_name + "-v"
    if after.startswith("-"):
        return prefix_name + "-"
    return None


def version_tokens(tag: str, version: str, filenames: list[str]) -> list[str]:
    tokens: set[str] = set()

    def add(raw: str | None) -> None:
        if not raw:
            return
        tokens.add(raw)
        if raw.startswith("v") and len(raw) > 1 and raw[1].isdigit():
            tokens.add(raw[1:])
        elif re.match(r"^\d", raw):
            tokens.add("v" + raw)
        # SmartTube-style trailing channel letter: 32.80s -> 32.80
        if re.match(r"^\d+(?:\.\d+)+[A-Za-z]$", raw):
            tokens.add(raw[:-1])
        for m in VERSION_IN_TEXT_RE.finditer(raw):
            tokens.add(m.group(0))
            g = m.group(0)
            if g.startswith("v") and len(g) > 1:
                tokens.add(g[1:])
            else:
                tokens.add("v" + g)

    add(tag)
    add(version)
    for fn in filenames:
        # Only harvest version-like substrings from filenames — never the whole
        # filename (that would make OpenShelf.apk a "version token").
        for m in VERSION_IN_TEXT_RE.finditer(fn):
            add(m.group(0))

    # Prefer longer replacements first.
    return sorted({t for t in tokens if t}, key=len, reverse=True)


def fingerprint(filename: str, tokens: list[str]) -> tuple[str, ...]:
    base = filename
    lower_name = base.lower()
    if lower_name.endswith(".apk"):
        base = base[:-4]
    for tok in tokens:
        if not tok:
            continue
        # Case-sensitive first (filenames usually match tag case), then ci.
        if tok in base:
            base = base.replace(tok, "\x00")
        else:
            idx = base.lower().find(tok.lower())
            if idx >= 0:
                base = base[:idx] + "\x00" + base[idx + len(tok) :]
    parts = re.split(r"[\x00\-_.]+", base.lower())
    return tuple(p for p in parts if p)


def identity_fingerprint(filename: str, tag: str, version: str) -> tuple[str, ...]:
    """Filename identity with version text and bare build numbers removed.

    Flutter-style assets such as HentaiPark-0.15.6-87-android-arm64-v8a.apk
    keep a build number that is not part of the release tag. Exact renaming
    misses the next tag; this fingerprint still matches when that number is
    the only extra change. An empty result is not an identity.
    """
    tokens = [t for t in version_tokens(tag, version, [filename]) if is_versionish(t)]
    return tuple(part for part in fingerprint(filename, tokens) if not part.isdigit())


def date_only(iso: str | None) -> str | None:
    if not iso:
        return None
    return iso[:10]


def license_spdx(repo_json: dict[str, Any]) -> str | None:
    lic = repo_json.get("license") or {}
    spdx = lic.get("spdx_id")
    if not spdx or spdx == "NOASSERTION":
        return None
    return spdx


def is_versionish(token: str) -> bool:
    """True for pure version tokens like 1.2.3 / v1.2.3-beta.1 / 32.80s.

    Rejects compound release tags such as tv-player-v0.18.0 so replacing a
    numeric version never injects the component prefix into the filename.
    """
    if not token:
        return False
    if VERSION_IN_TEXT_RE.fullmatch(token):
        return True
    return bool(re.fullmatch(r"v?\d+(?:\.\d+)+[A-Za-z]?", token))


def expected_apk_names(
    old_name: str,
    old_tag: str,
    old_version: str,
    new_tag: str,
    new_version: str,
) -> list[str]:
    """Build candidate asset names by replacing version tokens in the old filename.

    If the old filename carries no version token, keep the exact filename. This
    avoids colliding unversioned assets (OpenShelf.apk) with versioned siblings
    (OpenShelf-0.14.0.apk) in the same release.
    """
    old_vars = [t for t in version_tokens(old_tag, old_version, [old_name]) if is_versionish(t)]
    new_vars = [t for t in version_tokens(new_tag, new_version, []) if is_versionish(t)]
    # Longest version token present in the filename wins (avoids replacing the
    # "1.4" inside "v1.4" and producing Alder-vv1.5.apk).
    ov = next((t for t in old_vars if t and t in old_name), None)
    if ov is None:
        return [old_name]

    names: list[str] = []
    # Prefer new tokens that share the same leading-"v" style as the old token.
    styled = [t for t in new_vars if t.startswith("v") == ov.startswith("v")]
    ordered_new = styled + [t for t in new_vars if t not in styled]
    for nv in ordered_new:
        names.append(old_name.replace(ov, nv))
    if old_name not in names:
        names.append(old_name)
    return list(dict.fromkeys(names))


def match_downloads(
    old_downloads: dict[str, str],
    old_tag: str,
    old_version: str,
    new_tag: str,
    new_version: str,
    assets: list[dict[str, Any]],
) -> dict[str, str] | None:
    """Map each old download key to a new asset URL. All keys must match."""
    by_name = {
        a["name"]: a
        for a in assets
        if isinstance(a.get("name"), str)
        and a["name"].lower().endswith(".apk")
        and a.get("browser_download_url")
    }
    if not by_name:
        return None

    mapped: dict[str, str] = {}
    used: set[str] = set()
    for key, old_url in old_downloads.items():
        m = GH_DOWNLOAD_RE.match(old_url)
        old_name = m.group(4) if m else Path(urllib.parse.urlparse(old_url).path).name
        expected = expected_apk_names(
            old_name, old_tag, old_version, new_tag, new_version
        )
        asset = None
        for name in expected:
            if name in by_name and name not in used:
                asset = by_name[name]
                break
        if asset is None:
            # Build numbers and versionCodes change independently of the tag.
            # Accept one unused asset whose remaining name is identical.
            ident = identity_fingerprint(old_name, old_tag, old_version)
            if ident:
                hits = [
                    item
                    for item in by_name.values()
                    if item["name"] not in used
                    and identity_fingerprint(item["name"], new_tag, new_version) == ident
                ]
                if len(hits) == 1:
                    asset = hits[0]
        if asset is None:
            return None
        used.add(asset["name"])
        mapped[key] = asset["browser_download_url"]
    return mapped


def select_github_release(
    app_name: str,
    owner: str,
    repo: str,
    current_tag: str,
    current_version: str,
    current_prerelease: bool,
    current_published_at: str,
    downloads: dict[str, str],
    releases: list[dict[str, Any]],
) -> tuple[dict[str, Any], dict[str, str]] | None:
    """Pick the newest release on the same line whose APKs remaps all keys."""
    tag_prefix = infer_tag_prefix(current_tag)
    filenames = []
    for url in downloads.values():
        m = GH_DOWNLOAD_RE.match(url)
        if m:
            filenames.append(m.group(4))

    wants_smarttube_stable = any("_stable_" in fn for fn in filenames)
    wants_smarttube_beta = any("_beta_" in fn for fn in filenames) and not wants_smarttube_stable

    candidates: list[dict[str, Any]] = []
    for rel in releases:
        if rel.get("draft"):
            continue
        tag = rel.get("tag_name") or ""
        assets = rel.get("assets") or []
        apk_names = [
            a["name"]
            for a in assets
            if isinstance(a.get("name"), str) and a["name"].lower().endswith(".apk")
        ]
        if not apk_names:
            continue

        if tag_prefix and not tag.startswith(tag_prefix):
            continue

        if wants_smarttube_stable:
            if not any("_stable_" in n for n in apk_names):
                continue
            # SmartTube marks every GitHub release as prerelease; ignore the flag.
        elif wants_smarttube_beta:
            if not any("_beta_" in n for n in apk_names):
                continue
        else:
            # Follow the catalog's GitHub prerelease bit, not the name "beta".
            if (not current_prerelease) and rel.get("prerelease"):
                continue
            if current_prerelease and not rel.get("prerelease"):
                # Stay on prerelease line if that is what the catalog chose.
                # (Currently unused; all catalog entries are prerelease=false.)
                pass

        candidates.append(rel)

    # Newest first.
    candidates.sort(key=lambda r: r.get("published_at") or "", reverse=True)

    current_published = (current_published_at or "")[:10] or None
    current_rel = next((r for r in releases if r.get("tag_name") == current_tag), None)
    if current_rel and current_rel.get("published_at"):
        # Prefer the precise release timestamp date when the tag still exists.
        current_published = current_rel["published_at"][:10]

    for rel in candidates:
        tag = rel["tag_name"]
        rel_day = (rel.get("published_at") or "")[:10]
        if (
            current_published
            and tag != current_tag
            and rel_day
            and rel_day < current_published
        ):
            # Never downgrade to an older release day.
            continue
        version = tag  # catalog uses the release tag as version for GitHub apps
        mapped = match_downloads(
            downloads, current_tag, current_version, tag, version, rel.get("assets") or []
        )
        if mapped is None:
            continue
        return rel, mapped
    return None


def update_vlc(app: dict[str, Any], gh: GitHubClient, change: Change) -> None:
    meta = SPECIAL_APPS["VLC for Android"]
    try:
        repo = gh.repo(meta["owner"], meta["repo"])
        stars = int(repo["stargazers_count"])
        lic = license_spdx(repo)
        if stars != app["stars"]:
            change.fields["stars"] = {"old": app["stars"], "new": stars}
            app["stars"] = stars
        if lic and lic != app["license"]:
            change.fields["license"] = {"old": app["license"], "new": lic}
            app["license"] = lic
    except Exception as e:  # noqa: BLE001
        change.errors.append(f"repo metadata: {e}")

    try:
        index = gh.get_text("https://download.videolan.org/pub/videolan/vlc-android/")
    except Exception as e:  # noqa: BLE001
        change.errors.append(f"vlc index: {e}")
        change.kept_reason = "VLC download index unreachable; kept release/downloads"
        return

    versions = sorted(
        set(re.findall(r'href="(\d+\.\d+\.\d+)/"', index)),
        key=lambda v: tuple(int(x) for x in v.split(".")),
        reverse=True,
    )
    downloads = dict(app.get("downloads") or {})
    if not downloads:
        change.kept_reason = "VLC has no downloads; skipped"
        return

    # Derive filename template from current URLs.
    sample_url = next(iter(downloads.values()))
    sample_name = Path(urllib.parse.urlparse(sample_url).path).name
    old_ver = app["latest_release"]["version"]

    chosen = None
    chosen_files: dict[str, str] = {}
    for ver in versions:
        # Probe one known arch directory listing via constructed names.
        files: dict[str, str] = {}
        ok = True
        for key, old_url in downloads.items():
            old_name = Path(urllib.parse.urlparse(old_url).path).name
            # Replace old version token in filename and path.
            new_name = old_name.replace(old_ver, ver)
            if new_name == old_name and old_ver not in old_name:
                # Fallback: regex replace version-looking segment.
                new_name = VERSION_IN_TEXT_RE.sub(ver, old_name, count=1)
            new_url = f"https://download.videolan.org/pub/videolan/vlc-android/{ver}/{new_name}"
            if not _url_exists(new_url):
                ok = False
                break
            files[key] = new_url
        if ok:
            chosen = ver
            chosen_files = files
            break

    if not chosen:
        change.kept_reason = "No VLC version directory remapped all APK keys; kept release"
        return

    if chosen != old_ver or chosen_files != downloads:
        # published_at: try Last-Modified of one APK; else keep old date on same ver.
        published = app["latest_release"]["published_at"]
        if chosen != old_ver:
            published = _last_modified_date(next(iter(chosen_files.values()))) or published
        old_lr = dict(app["latest_release"])
        new_lr = assign_latest_release(
            app,
            version=chosen,
            published_at=published,
            prerelease=False,
        )
        if new_lr != old_lr:
            change.fields["latest_release"] = {"old": old_lr, "new": dict(new_lr)}
        if chosen_files != downloads:
            change.fields["downloads"] = {
                "old": downloads,
                "new": chosen_files,
            }
            app["downloads"] = chosen_files


def update_kodi(app: dict[str, Any], gh: GitHubClient, change: Change) -> None:
    meta = SPECIAL_APPS["Kodi"]
    try:
        repo = gh.repo(meta["owner"], meta["repo"])
        stars = int(repo["stargazers_count"])
        lic = license_spdx(repo)
        if stars != app["stars"]:
            change.fields["stars"] = {"old": app["stars"], "new": stars}
            app["stars"] = stars
        if lic and lic != app["license"]:
            change.fields["license"] = {"old": app["license"], "new": lic}
            app["license"] = lic
    except Exception as e:  # noqa: BLE001
        change.errors.append(f"repo metadata: {e}")

    arch_dirs = {
        "arm64-v8a": "arm64-v8a",
        "armeabi-v7a": "arm",
        "x86": "x86",
        "x86_64": "x86_64",
    }
    try:
        listing = gh.get_text("https://mirrors.kodi.tv/releases/android/arm64-v8a/")
    except Exception as e:  # noqa: BLE001
        change.errors.append(f"kodi index: {e}")
        change.kept_reason = "Kodi mirror unreachable; kept release/downloads"
        return

    # Stable: kodi-21.3-Omega-arm64-v8a.apk (no _rc/_beta/_alpha before arch)
    stable_re = re.compile(
        r'href="(kodi-(\d+(?:\.\d+)*)-([A-Za-z]+)-arm64-v8a\.apk)"',
        re.IGNORECASE,
    )
    stables = []
    for m in stable_re.finditer(listing):
        fname, ver, codename = m.group(1), m.group(2), m.group(3)
        stables.append((ver, codename, fname))

    def ver_key(v: str) -> tuple[int, ...]:
        return tuple(int(x) for x in v.split("."))

    stables.sort(key=lambda t: ver_key(t[0]), reverse=True)
    if not stables:
        change.kept_reason = "No stable Kodi APK found on mirror; kept release"
        return

    ver, codename, _ = stables[0]
    version_label = f"{ver} {codename}"
    downloads = dict(app.get("downloads") or {})
    new_downloads: dict[str, str] = {}
    ok = True
    for key, old_url in downloads.items():
        arch = key
        sub = arch_dirs.get(arch)
        if not sub:
            ok = False
            break
        # Map arch in filename.
        arch_in_name = {
            "arm64-v8a": "arm64-v8a",
            "armeabi-v7a": "armeabi-v7a",
            "x86": "x86",
            "x86_64": "x86_64",
        }[arch]
        fname = f"kodi-{ver}-{codename}-{arch_in_name}.apk"
        new_url = f"https://mirrors.kodi.tv/releases/android/{sub}/{fname}"
        if not _url_exists(new_url):
            ok = False
            break
        new_downloads[key] = new_url

    if not ok:
        change.kept_reason = "Kodi newest stable missing some arch APKs; kept release"
        return

    old_ver = app["latest_release"]["version"]
    if version_label != old_ver or new_downloads != downloads:
        published = app["latest_release"]["published_at"]
        if version_label != old_ver:
            published = _last_modified_date(next(iter(new_downloads.values()))) or published
        old_lr = dict(app["latest_release"])
        new_lr = assign_latest_release(
            app,
            version=version_label,
            published_at=published,
            prerelease=False,
        )
        if new_lr != old_lr:
            change.fields["latest_release"] = {"old": old_lr, "new": dict(new_lr)}
        if new_downloads != downloads:
            change.fields["downloads"] = {"old": downloads, "new": new_downloads}
            app["downloads"] = new_downloads


def _url_exists(url: str) -> bool:
    headers = {"User-Agent": USER_AGENT}
    # Prefer HEAD; some mirrors dislike it — fall back to ranged GET.
    for method in ("HEAD", "GET"):
        req = urllib.request.Request(url, headers=headers, method=method)
        if method == "GET":
            req.add_header("Range", "bytes=0-0")
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                return 200 <= resp.status < 300 or resp.status == 206
        except urllib.error.HTTPError as e:
            if e.code in (403, 405) and method == "HEAD":
                continue
            return False
        except Exception:  # noqa: BLE001
            return False
    return False


def _last_modified_date(url: str) -> str | None:
    headers = {"User-Agent": USER_AGENT}
    req = urllib.request.Request(url, headers=headers, method="HEAD")
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            lm = resp.headers.get("Last-Modified")
            if not lm:
                return None
            # e.g. Wed, 14 Oct 2026 12:00:00 GMT
            dt = datetime.strptime(lm, "%a, %d %b %Y %H:%M:%S %Z").replace(
                tzinfo=timezone.utc
            )
            return dt.date().isoformat()
    except Exception:  # noqa: BLE001
        return None


def update_github_app(app: dict[str, Any], gh: GitHubClient, change: Change) -> None:
    downloads = dict(app.get("downloads") or {})
    parsed = parse_repo_from_downloads(downloads)
    if not parsed:
        change.kept_reason = "No GitHub download URL to infer repo; kept release"
        return
    owner, repo, current_tag = parsed
    current_version = app["latest_release"]["version"]
    current_prerelease = bool(app["latest_release"].get("prerelease"))

    try:
        repo_json = gh.repo(owner, repo)
        stars = int(repo_json["stargazers_count"])
        lic = license_spdx(repo_json)
        if stars != app["stars"]:
            change.fields["stars"] = {"old": app["stars"], "new": stars}
            app["stars"] = stars
        if lic and lic != app["license"]:
            change.fields["license"] = {"old": app["license"], "new": lic}
            app["license"] = lic
    except Exception as e:  # noqa: BLE001
        change.errors.append(f"repo metadata: {e}")

    try:
        releases = gh.releases(owner, repo)
    except Exception as e:  # noqa: BLE001
        change.errors.append(f"releases: {e}")
        change.kept_reason = "GitHub releases unreachable; kept release/downloads"
        return

    selected = select_github_release(
        app["name"],
        owner,
        repo,
        current_tag,
        current_version,
        current_prerelease,
        app["latest_release"].get("published_at") or "",
        downloads,
        releases,
    )
    if not selected:
        change.kept_reason = (
            "No newer/same-line release remapped all download keys; kept release/downloads"
        )
        return

    rel, mapped = selected
    new_tag = rel["tag_name"]
    published = date_only(rel.get("published_at")) or app["latest_release"]["published_at"]
    # Preserve catalog prerelease semantics for SmartTube stable etc.
    if any("_stable_" in (GH_DOWNLOAD_RE.match(u).group(4) if GH_DOWNLOAD_RE.match(u) else "")
           for u in downloads.values()):
        new_prerelease = False
    else:
        new_prerelease = bool(rel.get("prerelease")) if current_prerelease else False
        # If catalog had prerelease=false, keep false even when tag name contains beta.
        if not current_prerelease:
            new_prerelease = False

    old_lr = dict(app["latest_release"])
    new_lr = assign_latest_release(
        app,
        version=new_tag,
        published_at=published,
        prerelease=new_prerelease,
    )
    if new_lr != old_lr:
        change.fields["latest_release"] = {"old": old_lr, "new": dict(new_lr)}
    if mapped != downloads:
        change.fields["downloads"] = {"old": downloads, "new": mapped}
        app["downloads"] = mapped
    if not change.fields.get("latest_release") and not change.fields.get("downloads"):
        # stars/license may still have changed
        pass


def refresh_catalog(data: dict[str, Any], gh: GitHubClient) -> list[Change]:
    changes: list[Change] = []
    for category in data["categories"]:
        for app in category["apps"]:
            change = Change(name=app["name"])
            previous_downloads = dict(app.get("downloads") or {})
            try:
                if app["name"] in SPECIAL_APPS:
                    kind = SPECIAL_APPS[app["name"]]["kind"]
                    if kind == "vlc":
                        update_vlc(app, gh, change)
                    elif kind == "kodi":
                        update_kodi(app, gh, change)
                else:
                    update_github_app(app, gh, change)
            except Exception as e:  # noqa: BLE001
                change.errors.append(str(e))
                change.kept_reason = "Unhandled error; kept original release fields"
            try:
                ensure_apk_version_name(app, change, previous_downloads)
            except Exception as e:  # noqa: BLE001
                change.errors.append(f"version_name: {e}")
            if change.fields or change.kept_reason or change.errors:
                changes.append(change)
            # Be polite to API / mirrors
            time.sleep(0.05)
    return changes


def validate_structure(old: dict[str, Any], new: dict[str, Any]) -> list[str]:
    errors: list[str] = []
    if list(new.keys()) != ["categories"]:
        errors.append(f"root keys changed: {list(new.keys())}")
    old_cats = old["categories"]
    new_cats = new["categories"]
    if len(old_cats) != len(new_cats):
        errors.append("category count changed")
        return errors
    for oc, nc in zip(old_cats, new_cats):
        if oc.get("id") != nc.get("id"):
            errors.append(f"category id changed: {oc.get('id')} -> {nc.get('id')}")
        if list(nc.keys()) != ["id", "apps"]:
            errors.append(f"category {nc.get('id')} keys: {list(nc.keys())}")
        if len(oc["apps"]) != len(nc["apps"]):
            errors.append(f"app count changed in {oc.get('id')}")
            continue
        for oa, na in zip(oc["apps"], nc["apps"]):
            if oa["name"] != na["name"]:
                errors.append(f"app order/name changed: {oa['name']} -> {na['name']}")
            for frozen in ("description", "notes", "tv_friendly", "id"):
                if oa.get(frozen) != na.get(frozen):
                    errors.append(f"{oa['name']}.{frozen} changed")
            extra = set(na.keys()) - set(oa.keys())
            missing = set(oa.keys()) - set(na.keys())
            if extra:
                errors.append(f"{oa['name']} added fields {sorted(extra)}")
            if missing:
                errors.append(f"{oa['name']} missing fields {sorted(missing)}")
            if set(oa.get("downloads", {})) != set(na.get("downloads", {})):
                errors.append(f"{oa['name']} download keys changed")
            lr_keys = list(na.get("latest_release", {}).keys())
            if lr_keys != ["version", "published_at", "prerelease", "version_name"]:
                errors.append(f"{oa['name']} latest_release keys {lr_keys}")
            if not na.get("latest_release", {}).get("version_name"):
                errors.append(f"{oa['name']} latest_release.version_name missing")
    return errors


def git_commit_if_changed(message: str) -> bool:
    subprocess.check_call(["git", "add", "app/assets/catalog.json"], cwd=ROOT)
    dirty = subprocess.call(["git", "diff", "--cached", "--quiet"], cwd=ROOT) != 0
    if not dirty:
        return False
    subprocess.check_call(["git", "commit", "-m", message], cwd=ROOT)
    return True


def upload_release_asset(tag: str, catalog: Path) -> None:
    subprocess.check_call(
        ["gh", "release", "upload", tag, str(catalog), "--clobber", "--repo", REPO_SLUG],
        cwd=ROOT,
    )


def release_exists(tag: str) -> bool:
    return (
        subprocess.call(
            ["gh", "release", "view", tag, "--repo", REPO_SLUG],
            cwd=ROOT,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        == 0
    )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Do not write catalog, commit, or upload release assets",
    )
    parser.add_argument(
        "--output",
        type=Path,
        help="Write refreshed catalog JSON here (even with --dry-run)",
    )
    parser.add_argument(
        "--report",
        type=Path,
        help="Write JSON change report to this path",
    )
    parser.add_argument(
        "--apply-git",
        action="store_true",
        help="Commit catalog changes on the current branch (CI)",
    )
    parser.add_argument(
        "--upload-release",
        action="store_true",
        help="Upload catalog.json to the current app version release with --clobber",
    )
    parser.add_argument(
        "--catalog",
        type=Path,
        default=CATALOG_PATH,
        help="Path to catalog.json",
    )
    args = parser.parse_args()

    raw = args.catalog.read_text(encoding="utf-8")
    original = json.loads(raw)
    data = json.loads(raw)  # deep copy via round-trip

    version_name = read_app_version_name()
    tag = release_tag_for_version(version_name)
    print(f"App versionName={version_name} -> release tag {tag}")

    token = resolve_token()
    if not token:
        print("WARNING: no GitHub token; unauthenticated API limits apply", file=sys.stderr)
    gh = GitHubClient(token)

    changes = refresh_catalog(data, gh)
    struct_errors = validate_structure(original, data)
    if struct_errors:
        print("STRUCTURE VALIDATION FAILED:", file=sys.stderr)
        for e in struct_errors:
            print(f"  - {e}", file=sys.stderr)
        return 2

    changed_apps = [c for c in changes if c.fields]
    kept_apps = [c for c in changes if c.kept_reason and not c.fields]
    new_text = json.dumps(data, ensure_ascii=False, indent=2)
    file_changed = new_text != raw

    report = {
        "app_version_name": version_name,
        "release_tag": tag,
        "file_changed": file_changed,
        "changed_app_count": len(changed_apps),
        "changed_apps": [
            {"name": c.name, "fields": c.fields, "errors": c.errors} for c in changed_apps
        ],
        "kept_or_skipped": [
            {"name": c.name, "reason": c.kept_reason, "errors": c.errors}
            for c in changes
            if c.kept_reason
        ],
        "errors": [
            {"name": c.name, "errors": c.errors} for c in changes if c.errors
        ],
        "structure_ok": True,
    }

    print(f"Apps with field updates: {len(changed_apps)}")
    for c in changed_apps:
        print(f"  * {c.name}: {', '.join(c.fields.keys())}")
        for field_name, delta in c.fields.items():
            if field_name in ("stars", "license"):
                print(f"      {field_name}: {delta['old']} -> {delta['new']}")
            elif field_name == "latest_release":
                o, n = delta["old"], delta["new"]
                print(
                    f"      latest_release: {o['version']} ({o['published_at']}) -> "
                    f"{n['version']} ({n['published_at']}) prerelease={n['prerelease']}"
                )
            elif field_name == "downloads":
                old_d, new_d = delta["old"], delta["new"]
                for k in old_d:
                    if old_d[k] != new_d.get(k):
                        print(f"      downloads[{k}]:")
                        print(f"        old: {old_d[k]}")
                        print(f"        new: {new_d[k]}")
            elif field_name == "version_name":
                print(
                    f"      version_name: {delta.get('old')} -> {delta.get('new')}"
                    + (f" (key={delta.get('download_key')})" if delta.get("download_key") else "")
                )
    if kept_apps:
        print(f"Apps kept release/downloads ({len(kept_apps)}):")
        for c in kept_apps:
            print(f"  - {c.name}: {c.kept_reason}")

    out_path = args.output
    if not args.dry_run:
        if file_changed:
            dump_catalog(data, args.catalog)
            print(f"Wrote {args.catalog}")
        else:
            print("Catalog unchanged; not writing")
    elif out_path:
        dump_catalog(data, out_path)
        print(f"Dry-run wrote candidate catalog to {out_path}")

    if args.report:
        args.report.write_text(
            json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )
        print(f"Wrote report {args.report}")

    # GitHub Actions output
    gh_out = os.environ.get("GITHUB_OUTPUT")
    if gh_out:
        with open(gh_out, "a", encoding="utf-8") as fh:
            fh.write(f"catalog_changed={'true' if file_changed else 'false'}\n")
            fh.write(f"release_tag={tag}\n")
            fh.write(f"app_version_name={version_name}\n")

    if args.dry_run:
        print("Dry-run complete (no commit, no release upload)")
        return 0

    if args.apply_git and file_changed:
        msg = (
            f"chore(catalog): weekly data refresh for {tag}\n\n"
            f"Updated metadata for {len(changed_apps)} app(s)."
        )
        if git_commit_if_changed(msg):
            print("Committed catalog update")
            # Push is left to the workflow (with permissions / branch rules).
        else:
            print("Nothing to commit")

    if args.upload_release and file_changed:
        if release_exists(tag):
            upload_release_asset(tag, args.catalog)
            print(f"Uploaded catalog.json to release {tag}")
        else:
            print(
                f"WARNING: release {tag} does not exist; skipped asset upload "
                "(will not create a release)",
                file=sys.stderr,
            )
    elif args.upload_release and not file_changed:
        print("Catalog unchanged; skipped release upload")

    return 0


if __name__ == "__main__":
    sys.exit(main())
