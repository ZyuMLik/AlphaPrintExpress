#!/usr/bin/env python3
# Compatible with Python 3.6.9+
import argparse
import json
import sys
from collections import Counter
from pathlib import Path

EXPECTED_CATEGORIES = [
    "Полиграфия",
    "Мир животных",
    "Космос",
    "Наука и природа",
    "История изобретений",
]

def load_json(path):
    with open(str(path), "r", encoding="utf-8") as handle:
        return json.load(handle)

def main():
    parser = argparse.ArgumentParser(
        description="Build the APE Professor Shakti facts v1.3 candidate seed."
    )
    parser.add_argument("--base", required=True, help="Path to v1.2 seed JSON")
    parser.add_argument("--additions", required=True, help="Path to v1.3 additions JSON")
    parser.add_argument("--output", required=True, help="New v1.3 seed output path")
    parser.add_argument("--force", action="store_true", help="Allow replacing the output file")
    args = parser.parse_args()

    base_path = Path(args.base)
    additions_path = Path(args.additions)
    output_path = Path(args.output)

    if not base_path.is_file():
        print("ERROR: base seed not found: {}".format(base_path))
        return 2
    if not additions_path.is_file():
        print("ERROR: additions file not found: {}".format(additions_path))
        return 2
    if output_path.exists() and not args.force:
        print("ERROR: output already exists; choose another path or pass --force")
        return 2

    base = load_json(base_path)
    additions_doc = load_json(additions_path)

    if base.get("schema_version") != 1 or additions_doc.get("schema_version") != 1:
        print("ERROR: unsupported schema_version")
        return 2

    base_facts = base.get("facts", [])
    additions = additions_doc.get("additions", [])

    if len(base_facts) != 120:
        print("ERROR: expected 120 facts in v1.2 base, got {}".format(len(base_facts)))
        return 2
    if len(additions) != 40:
        print("ERROR: expected 40 additions, got {}".format(len(additions)))
        return 2

    required_fields = ("id", "category", "text", "source_url", "reviewed_on")
    for index, fact in enumerate(base_facts + additions):
        missing = [field for field in required_fields if not fact.get(field)]
        if missing:
            print("ERROR: fact #{} is missing fields: {}".format(index + 1, ", ".join(missing)))
            return 2

    all_facts = base_facts + additions
    ids = [fact["id"] for fact in all_facts]
    if len(ids) != len(set(ids)):
        print("ERROR: duplicate fact IDs detected")
        return 2

    counts = Counter(fact["category"] for fact in all_facts)
    if sorted(counts.keys()) != sorted(EXPECTED_CATEGORIES):
        print("ERROR: unexpected categories: {}".format(dict(counts)))
        return 2
    for category in EXPECTED_CATEGORIES:
        if counts[category] != 32:
            print("ERROR: category '{}' has {}, expected 32".format(category, counts[category]))
            return 2

    output_doc = dict(base)
    output_doc["status"] = "draft"
    output_doc["created_at"] = "2026-11-21"
    output_doc["facts"] = all_facts

    output_path.parent.mkdir(parents=True, exist_ok=True)
    with open(str(output_path), "w", encoding="utf-8") as handle:
        json.dump(output_doc, handle, ensure_ascii=False, indent=2)
        handle.write("\n")

    check = load_json(output_path)
    if check.get("facts", [])[:len(base_facts)] != base_facts:
        print("ERROR: the original 120 facts changed during merge")
        return 2
    if len(check.get("facts", [])) != 160:
        print("ERROR: output count is not 160")
        return 2

    print("JSON: PASS")
    print("BASE 120: PRESERVED")
    print("NEW ADDITIONS: 40")
    print("TOTAL: 160")
    for category in EXPECTED_CATEGORIES:
        print("{}: {}".format(category, counts[category]))
    print("OUTPUT: {}".format(output_path))
    print("STATUS: draft; not connected to APE")
    return 0

if __name__ == "__main__":
    sys.exit(main())
