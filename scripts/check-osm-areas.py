"""Require every direct way member of retained polygon/boundary relations.

Unlike osmium check-refs (nodes in ways), this catches partial area relations.
Nested subarea/admin-centre relation members are not polygon rings.
"""
import argparse
import json
import osmium
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]


def matches(value, choices):
    return value is not None and ("__any__" in choices or value in choices)


def relevant(tags, rules):
    for rule in rules:
        if not any(matches(tags.get(key), choices) for key, choices in rule["mapping"].items()):
            continue
        rejected = False
        for kind, filters in rule["filters"].items():
            any_match = any(matches(tags.get(key), choices) for key, choices in filters.items())
            if kind == "reject" and any_match or kind == "require" and not any_match:
                rejected = True
        if not rejected:
            return True
    return False


def check(path):
    ways = set()
    missing = []
    ignored_missing = 0
    rules = json.loads((ROOT / "config/osm-area-rules.json").read_text(encoding="utf-8"))
    area_relations = 0
    for item in osmium.FileProcessor(str(path), entities=osmium.osm.WAY | osmium.osm.RELATION):
        if item.is_way():
            ways.add(item.id)
        elif item.tags.get("type") in ("multipolygon", "boundary"):
            area_relations += 1
            required = relevant(item.tags, rules)
            for member in item.members:
                if member.type == "w" and member.ref not in ways:
                    if required:
                        missing.append({"relation": item.id, "way": member.ref, "role": member.role})
                    else:
                        ignored_missing += 1
    return {"status": "complete" if not missing else "incomplete", "areaRelations": area_relations,
            "ways": len(ways), "missingRequiredWayMembers": len(missing), "missingIgnoredWayMembers": ignored_missing, "examples": missing[:50]}


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("input", type=Path)
    args = parser.parse_args()
    result = check(args.input)
    Path(str(args.input) + ".area-check.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result))
    raise SystemExit(0 if result["status"] == "complete" else 1)
