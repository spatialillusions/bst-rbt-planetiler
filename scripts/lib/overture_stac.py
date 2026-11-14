"""Resolve a regional subset of the exact frozen building objects through the release's STAC."""
from concurrent.futures import ThreadPoolExecutor, as_completed
import hashlib
import json
import os
from pathlib import Path
import tempfile
from urllib.parse import unquote, urljoin
from urllib.request import urlopen


def cached_json(url: str, destination: Path):
    if destination.exists():
        return json.loads(destination.read_text(encoding="utf-8"))
    destination.parent.mkdir(parents=True, exist_ok=True)
    with urlopen(url, timeout=40) as response:
        payload = response.read()
    document = json.loads(payload)
    with tempfile.NamedTemporaryFile(dir=destination.parent, delete=False, suffix=".tmp") as temporary:
        temporary.write(payload)
        temporary_path = Path(temporary.name)
    os.replace(temporary_path, destination)
    return document


def select_objects(root: Path, catalog, bounds):
    release = catalog["overtureRelease"]
    base_url = f"https://stac.overturemaps.org/{release}/buildings/building/collection.json"
    cache = root / "test-data/prepared/overture-stac" / release
    collection = cached_json(base_url, cache / "collection.json")
    links = [urljoin(base_url, link["href"]) for link in collection["links"] if link["rel"] == "item"]
    entries = [entry for entry in catalog["entries"] if entry["format"] == "geoparquet" and entry.get("product","buildings/building") == "buildings/building"]
    expected = {unquote(entry["url"]): entry for entry in entries}
    if len(links) != len(entries):
        raise ValueError("Pinned catalog/STAC object counts differ")
    west, south, east, north = bounds
    selected, found = [], set()
    with ThreadPoolExecutor(max_workers=16) as pool:
        jobs = {pool.submit(cached_json, url, cache / "items" / (hashlib.sha256(url.encode()).hexdigest() + ".json")): url for url in links}
        for index, future in enumerate(as_completed(jobs), 1):
            item = future.result()
            asset = item.get("assets", {}).get("aws", {})
            href = unquote(asset.get("href", ""))
            if href not in expected:
                raise ValueError(f"STAC asset is outside the pinned catalog: {href}")
            if href in found:
                raise ValueError("Duplicate asset in STAC collection")
            found.add(href)
            entry = expected[href]
            if asset.get("file:size") and asset["file:size"] != entry["expectedBytes"]:
                raise ValueError("STAC asset size differs from frozen catalog")
            bbox = item.get("bbox")
            if bbox is None:
                selected.append(entry)
            else:
                left, bottom, right, top = bbox if len(bbox) == 4 else [bbox[0], bbox[1], bbox[3], bbox[4]]
                if right >= west and left <= east and top >= south and bottom <= north:
                    selected.append(entry)
            if index % 64 == 0:
                print(f"STAC {index}/{len(links)} items checked; {len(selected)} currently intersect", flush=True)
    if len(found) != len(entries) or not selected:
        raise ValueError("STAC selection is incomplete or unexpectedly empty")
    return sorted(selected, key=lambda entry: entry["id"])
