#!/usr/bin/env python3
"""Update every earlier GitHub Release's catalog.json with this app's new version.

When a new Yuan-jia tag is published, old clients still fetch
  releases/download/v{theirVersionName}/catalog.json
so each earlier release catalog must advertise the newest store APK. This script:

  * finds every release whose version is below the new tag
  * downloads each of those catalog.json files
  * updates only the Yuan-jia / 开源应用商店 entry (version + download URL +
    id + APK version_name), placing it as the first item of the 工具 category
  * leaves every other app untouched
  * skips an earlier release that has no catalog.json, instead of publishing
    the current repo catalog onto it

Local verification (no upload):

  python3 scripts/patch_previous_catalog.py \\
      --new-tag v0.0.4 \\
      --catalog-in /tmp/old-catalog.json \\
      --catalog-out /tmp/patched.json \\
      --dry-run

CI upload (clobber catalog.json on every earlier release that already has one):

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

from apk_meta import read_local

ROOT = Path(__file__).resolve().parents[1]
REPO_SLUG = "Ayideyia/Yuan-jia"
SELF_NAME = "开源应用商店"
SELF_DESCRIPTION = (
    "Android TV 上的 GitHub 开源应用目录。"
    "可以浏览、下载并安装开源应用的 Release 安装包。"
)
SELF_DOWNLOAD_MARK = "github.com/Ayideyia/Yuan-jia/releases/"
SELF_ID = "tv.yuanjia"
SELF_APK_CANDIDATES = (
    ROOT / "build" / "yuanjia-release.apk",
    ROOT / "build" / "yuanjia-debug.apk",
)


def resolve_self_version_name(
    *,
    apk_path: Path | None = None,
    fallback: str | None = None,
) -> str:
    """Prefer the APK built in this CI run; else fallback (usually the new tag name)."""
    if apk_path is not None and not apk_path.is_file():
        raise RuntimeError(f"--self-apk not found: {apk_path}")
    candidates: list[Path] = []
    if apk_path is not None:
        candidates.append(apk_path)
    candidates.extend(SELF_APK_CANDIDATES)
    for path in candidates:
        if path.is_file():
            pkg, ver = read_local(path)
            if pkg != SELF_ID:
                raise RuntimeError(f"{path} package is {pkg}, expected {SELF_ID}")
            if not ver:
                raise RuntimeError(f"{path} has empty versionName")
            return ver
    if fallback:
        return fallback
    raise RuntimeError(
        "No local Yuan-jia APK found for version_name; pass --self-apk or build first"
    )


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


def previous_tags(new_tag: str, tags: list[str] | None = None) -> list[str]:
    """Every release tag older than new_tag, oldest first."""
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
    found.sort()
    return [tag for _, tag in found]


def self_entry_template(
    version_name: str,
    published_at: str,
    stars: int = 1,
    *,
    apk_version_name: str | None = None,
) -> dict[str, Any]:
    tag = version_to_tag(version_name)
    vn = apk_version_name or tag_to_version_name(version_name)
    return {
        "id": SELF_ID,
        "name": SELF_NAME,
        "description": SELF_DESCRIPTION,
        "stars": stars,
        "tv_friendly": True,
        "latest_release": {
            "version": version_to_tag(version_name),
            "published_at": published_at,
            "prerelease": False,
            "version_name": vn,
        },
        "downloads": {"universal": apk_url_for_tag(tag)},
    }


def advertised_version(new_tag: str, existing: Any) -> str:
    """Keep a leading v when the catalog entry already uses one, and use v when inserting."""
    tag = version_to_tag(new_tag)
    if isinstance(existing, str) and existing and existing[0] not in "vV":
        return tag_to_version_name(tag)
    return tag


def patch_catalog(
    data: dict[str, Any],
    *,
    new_version_name: str,
    published_at: str | None = None,
    apk_version_name: str | None = None,
) -> bool:
    """Mutate catalog in place. Returns True when a change was made."""
    if published_at is None:
        published_at = datetime.now(timezone.utc).date().isoformat()
    version_name = tag_to_version_name(new_version_name)
    download = apk_url_for_tag(version_name)
    apk_vn = apk_version_name or version_name

    categories = data.get("categories") or []
    before_catalog = json.dumps(data, ensure_ascii=False, sort_keys=True)
    for category in categories:
        apps = category.get("apps") or []
        for index, app in enumerate(apps):
            if not is_self_app(app):
                continue
            lr = dict(app.get("latest_release") or {})
            new_lr = {
                "version": advertised_version(new_version_name, lr.get("version")),
                "published_at": published_at,
                "prerelease": False,
                "version_name": apk_vn,
            }
            app["latest_release"] = new_lr
            # Always ensure id is tv.yuanjia and leads the object.
            body = {k: v for k, v in app.items() if k != "id"}
            app.clear()
            app["id"] = SELF_ID
            app.update(body)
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
            apps.pop(index)
            category["apps"] = apps
            place_self_in_tools(data, app)
            after_catalog = json.dumps(data, ensure_ascii=False, sort_keys=True)
            return before_catalog != after_catalog

    # Missing: insert as the first item of 工具.
    place_self_in_tools(
        data,
        self_entry_template(
            version_name,
            published_at,
            stars=1,
            apk_version_name=apk_vn,
        ),
    )
    return True


def place_self_in_tools(data: dict[str, Any], app: dict[str, Any]) -> None:
    """Put the store entry at the front of the 工具 category."""
    categories = data.get("categories")
    if not isinstance(categories, list):
        categories = []
        data["categories"] = categories
    tools = None
    for category in categories:
        if isinstance(category, dict) and category.get("id") == "工具":
            tools = category
            break
    if tools is None:
        tools = {"id": "工具", "apps": []}
        categories.append(tools)
    apps = list(tools.get("apps") or [])
    apps.insert(0, app)
    tools["apps"] = apps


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
        help="Patch only this earlier release (default: every release below --new-tag)",
    )
    parser.add_argument(
        "--catalog-in",
        type=Path,
        help="Existing catalog JSON to patch locally (skip download)",
    )
    parser.add_argument(
        "--catalog-out",
        type=Path,
        help="Write the patched catalog here (only with --catalog-in or one earlier release)",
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
        help="Upload patched catalog.json to each earlier release that already has one",
    )
    parser.add_argument(
        "--self-apk",
        type=Path,
        help="Local Yuan-jia APK to read android:versionName from (default: build/yuanjia-release.apk)",
    )
    args = parser.parse_args()

    new_tag = version_to_tag(args.new_tag)
    apk_vn = resolve_self_version_name(
        apk_path=args.self_apk,
        fallback=tag_to_version_name(new_tag),
    )
    print(f"Store APK versionName={apk_vn}")
    if args.catalog_in:
        targets = ["(local-file)"]
    elif args.previous_tag:
        targets = [version_to_tag(args.previous_tag)]
    else:
        targets = previous_tags(new_tag)
        if not targets:
            print(f"No earlier release before {new_tag}; nothing to patch")
            return 0

    if args.catalog_out and len(targets) != 1:
        raise SystemExit("--catalog-out needs --catalog-in or a single earlier release")

    print("Earlier releases: " + ", ".join(targets))
    for prev in targets:
        if prev == "(local-file)":
            data = json.loads(args.catalog_in.read_text(encoding="utf-8"))
        else:
            with tempfile.TemporaryDirectory() as tmp:
                dest = Path(tmp) / "catalog.json"
                if not download_release_catalog(prev, dest):
                    print(f"Skip {prev}: no catalog.json on that release")
                    continue
                data = json.loads(dest.read_text(encoding="utf-8"))

        changed = patch_catalog(
            data,
            new_version_name=new_tag,
            published_at=args.published_at,
            apk_version_name=apk_vn,
        )
        out = args.catalog_out
        if out is None:
            out = Path(tempfile.mkdtemp()) / "catalog.json"
        dump_catalog(data, out)
        print(f"Wrote {out} for {prev}")

        if not changed:
            print(f"{prev}: store app already advertised {version_to_tag(new_tag)}")
        else:
            print(
                f"{prev}: patched store app to {version_to_tag(new_tag)} "
                f"apk={apk_url_for_tag(new_tag)}"
            )

        if args.upload and not args.dry_run:
            if prev == "(local-file)":
                raise SystemExit("Cannot --upload without a real release tag")
            if changed:
                upload_release_catalog(prev, out)
                print(f"Uploaded catalog.json to release {prev}")
            else:
                print(f"No upload for {prev}")
        elif args.dry_run:
            print(f"Dry-run: no upload for {prev}")

    return 0


if __name__ == "__main__":
    sys.exit(main())
