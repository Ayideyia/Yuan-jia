#!/usr/bin/env python3
"""Update the previous GitHub Release's catalog.json with this app's new version.

When a new Yuan-jia tag is published, old clients still fetch
  releases/download/v{theirVersionName}/catalog.json
so that file must advertise the newest store APK. This script:

  * finds the release immediately before the new tag
  * downloads that release's catalog.json (or starts from the repo catalog)
  * updates only the Yuan-jia / 开源应用商店 entry (version + download URL),
    inserting it at the front of the first category when missing
  * leaves every other app untouched

Local verification (no upload):

  python3 scripts/patch_previous_catalog.py \\
      --new-tag v0.0.4 \\
      --catalog-in /tmp/old-catalog.json \\
      --catalog-out /tmp/patched.json \\
      --dry-run

CI upload (clobber previous release asset only):

  python3 scripts/patch_previous_catalog.py --new-tag \"$TAG\" --upload
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import tempfile
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[1]
REPO_SLUG = "Ayideyia/Yuan-jia"
SELF_NAME = "开源应用商店"
SELF_DESCRIPTION = (
    "Android TV 上的 GitHub 开源应用目录。"
    "可以浏览、下载并安装开源应用的 Release 安装包。"
)
SELF_DOWNLOAD_MARK = "github.com/Ayideyia/Yuan-jia/releases/"
def dump_catalog(data: dict[str, Any], path: Path) -> None:
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")


def is_self_app(app: dict[str, Any]) -> bool:
    if app.get("name") == SELF_NAME:
        return True
    downloads = app.get("downloads") or {}
    for url in downloads.values():
        if isinstance(url, str) and SELF_DOWNLOAD_MARK in url and ".apk" in url.lower():
            return True
    return False


def tag_to_version_name(tag: str) -> str:
    return tag[1:] if tag.startswith("v") or tag.startswith("V") else tag


def version_to_tag(version: str) -> str:
    return version if version.startswith("v") else f"v{version}"


def apk_url_for_tag(tag: str) -> str:
    tag = version_to_tag(tag)
    return f"https://github.com/{REPO_SLUG}/releases/download/{tag}/yuanjia-release.apk"


def parse_version_tuple(tag_or_version: str) -> tuple[int, ...] | None:
    raw = tag_or_version[1:] if tag_or_version[:1] in "vV" else tag_or_version
    if not re.fullmatch(r"\d+(?:\.\d+)*", raw):
        return None
    return tuple(int(p) for p in raw.split("."))


def gh_json(args: list[str]) -> Any:
    out = subprocess.check_output(
        ["gh", *args, "--repo", REPO_SLUG],
        text=True,
    )
    return json.loads(out)


def list_release_tags() -> list[str]:
    data = gh_json(
        [
            "release",
            "list",
            "--limit",
            "100",
            "--json",
            "tagName,isDraft,isPrerelease,publishedAt",
        ]
    )
    tags: list[str] = []
    for item in data:
        if item.get("isDraft"):
            continue
        tag = item.get("tagName") or ""
        if parse_version_tuple(tag) is not None:
            tags.append(version_to_tag(tag) if not str(tag).startswith("v") else tag)
    return tags


def previous_tag(new_tag: str, tags: list[str] | None = None) -> str | None:
    new_tag = version_to_tag(new_tag)
    new_tuple = parse_version_tuple(new_tag)
    if new_tuple is None:
        raise SystemExit(f"Unsupported tag format: {new_tag}")
    found: list[tuple[tuple[int, ...], str]] = []
    for tag in tags if tags is not None else list_release_tags():
        t = parse_version_tuple(tag)
        if t is None:
            continue
        if t < new_tuple:
            found.append((t, version_to_tag(tag) if not tag.startswith("v") else tag))
    if not found:
        return None
    found.sort()
    return found[-1][1]


def self_entry_template(version_name: str, published_at: str, stars: int = 1) -> dict[str, Any]:
    tag = version_to_tag(version_name)
    return {
        "name": SELF_NAME,
        "description": SELF_DESCRIPTION,
        "stars": stars,
        "tv_friendly": True,
        "latest_release": {
            "version": version_name,
            "published_at": published_at,
            "prerelease": False,
        },
        "downloads": {"universal": apk_url_for_tag(tag)},
    }


def patch_catalog(
    data: dict[str, Any],
    *,
    new_version_name: str,
    published_at: str | None = None,
) -> bool:
    """Mutate catalog in place. Returns True when a change was made."""
    if published_at is None:
        published_at = datetime.now(timezone.utc).date().isoformat()
    version_name = tag_to_version_name(new_version_name)
    download = apk_url_for_tag(version_name)

    categories = data.get("categories") or []
    for category in categories:
        apps = category.get("apps") or []
        for app in apps:
            if not is_self_app(app):
                continue
            before = json.dumps(app, ensure_ascii=False, sort_keys=True)
            lr = dict(app.get("latest_release") or {})
            lr["version"] = version_name
            lr["published_at"] = published_at
            lr["prerelease"] = False
            app["latest_release"] = lr
            downloads = dict(app.get("downloads") or {})
            if not downloads:
                downloads = {"universal": download}
            else:
                for key, url in list(downloads.items()):
                    if isinstance(url, str) and SELF_DOWNLOAD_MARK in url:
                        downloads[key] = download
                if not any(
                    isinstance(u, str) and SELF_DOWNLOAD_MARK in u
                    for u in downloads.values()
                ):
                    downloads["universal"] = download
            app["downloads"] = downloads
            after = json.dumps(app, ensure_ascii=False, sort_keys=True)
            return before != after

    # Missing: insert at the front of the first category.
    if not categories:
        data["categories"] = [{"id": "影音", "apps": []}]
        categories = data["categories"]
    first = categories[0]
    apps = list(first.get("apps") or [])
    # Prefer stars from an existing self entry in the repo catalog when inserting.
    stars = 1
    apps.insert(0, self_entry_template(version_name, published_at, stars=stars))
    first["apps"] = apps
    return True


def download_release_catalog(tag: str, dest: Path) -> bool:
    dest.parent.mkdir(parents=True, exist_ok=True)
    try:
        subprocess.check_call(
            [
                "gh",
                "release",
                "download",
                tag,
                "-p",
                "catalog.json",
                "-D",
                str(dest.parent),
                "--clobber",
                "--repo",
                REPO_SLUG,
            ],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
    except subprocess.CalledProcessError:
        return False
    # gh writes to dest.parent / catalog.json
    written = dest.parent / "catalog.json"
    if written != dest and written.exists():
        written.replace(dest)
    return dest.exists()


def upload_release_catalog(tag: str, catalog: Path) -> None:
    subprocess.check_call(
        [
            "gh",
            "release",
            "upload",
            tag,
            str(catalog),
            "--clobber",
            "--repo",
            REPO_SLUG,
        ]
    )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--new-tag", required=True, help="Newly published tag, e.g. v0.0.4")
    parser.add_argument(
        "--previous-tag",
        help="Override previous release tag (default: highest semver below --new-tag)",
    )
    parser.add_argument(
        "--catalog-in",
        type=Path,
        help="Existing previous catalog JSON (skip download)",
    )
    parser.add_argument(
        "--catalog-out",
        type=Path,
        help="Write patched catalog here",
    )
    parser.add_argument(
        "--published-at",
        help="ISO date for latest_release.published_at (default: today UTC)",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Do not upload to GitHub",
    )
    parser.add_argument(
        "--upload",
        action="store_true",
        help="Upload patched catalog.json to the previous release with --clobber",
    )
    args = parser.parse_args()

    new_tag = version_to_tag(args.new_tag)
    prev = args.previous_tag
    if not prev:
        if args.catalog_in and not args.upload:
            prev = "(local-file)"
        else:
            prev = previous_tag(new_tag)
            if not prev:
                print(f"No previous release before {new_tag}; nothing to patch")
                return 0
    if prev != "(local-file)":
        prev = version_to_tag(prev)
        print(f"Previous release: {prev}")

    if args.catalog_in:
        raw = args.catalog_in.read_text(encoding="utf-8")
        data = json.loads(raw)
    else:
        with tempfile.TemporaryDirectory() as tmp:
            dest = Path(tmp) / "catalog.json"
            if not download_release_catalog(prev, dest):
                # Fall back to repo catalog so we can still insert ourselves.
                fallback = ROOT / "app" / "assets" / "catalog.json"
                print(
                    f"WARNING: {prev} has no catalog.json; starting from {fallback}",
                    file=sys.stderr,
                )
                data = json.loads(fallback.read_text(encoding="utf-8"))
            else:
                data = json.loads(dest.read_text(encoding="utf-8"))

    changed = patch_catalog(
        data,
        new_version_name=new_tag,
        published_at=args.published_at,
    )
    out = args.catalog_out
    if out is None and (args.upload or not args.dry_run):
        out = Path(tempfile.mkdtemp()) / "catalog.json"
    if out is not None:
        dump_catalog(data, out)
        print(f"Wrote {out}")

    if not changed:
        print("Catalog already advertised this version for the store app")
    else:
        print(
            f"Patched self entry to version={tag_to_version_name(new_tag)} "
            f"apk={apk_url_for_tag(new_tag)}"
        )

    if args.upload and not args.dry_run:
        if prev == "(local-file)":
            raise SystemExit("Cannot --upload without a real --previous-tag")
        assert out is not None
        upload_release_catalog(prev, out)
        print(f"Uploaded catalog.json to release {prev}")
    elif args.dry_run:
        print("Dry-run complete (no upload)")

    return 0


if __name__ == "__main__":
    sys.exit(main())
