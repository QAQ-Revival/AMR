#!/usr/bin/env python3
"""Regenerates app/src/main/assets/catalog/operators.json from Kengxxiao/ArknightsGameData.

Usage: python tools/update_catalog.py [--source <dir with character_table.json and skin_table.json>]
Without --source the two tables are downloaded from GitHub.
"""
import argparse
import json
import re
import sys
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

BASE = "https://raw.githubusercontent.com/Kengxxiao/ArknightsGameData/master/zh_CN/gamedata/excel/"
OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets/catalog/operators.json"
OPERATOR = re.compile(r"^char_\d+_[a-z0-9]+$", re.I)
PROFESSIONS = {"PIONEER", "WARRIOR", "TANK", "SNIPER", "CASTER", "MEDIC", "SUPPORT", "SPECIAL"}


def load(source, name):
    if source:
        return json.loads((Path(source) / name).read_text(encoding="utf-8"))
    with urllib.request.urlopen(BASE + name, timeout=120) as response:
        return json.loads(response.read().decode("utf-8"))


def rarity(value):
    if isinstance(value, int):
        return value + 1
    match = re.search(r"(\d+)", str(value or ""))
    return int(match.group(1)) if match else 0


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--source")
    args = parser.parse_args()
    characters = load(args.source, "character_table.json")
    skins = load(args.source, "skin_table.json").get("charSkins", {})

    by_char = {}
    for skin in skins.values():
        char_id = skin.get("charId") or ""
        if not OPERATOR.match(char_id):
            continue
        display = skin.get("displaySkin") or {}
        by_char.setdefault(char_id, []).append({
            "id": skin.get("skinId") or "",
            "name": display.get("skinName") or "",
            "group": display.get("skinGroupName") or "",
            "illust": skin.get("illustId") or "",
            "dyn": skin.get("dynIllustId") or "",
            "portrait": skin.get("portraitId") or "",
            "avatar": skin.get("avatarId") or "",
            "building": skin.get("buildingId") or "",
        })

    operators = []
    for char_id, item in characters.items():
        if not OPERATOR.match(char_id):
            continue
        # Reserve operators and the squad lent in the story cannot be obtained, but they have
        # artwork and models like any other. Summons and devices are left out by their class.
        if item.get("profession") not in PROFESSIONS:
            continue
        entry = {
            "id": char_id,
            "name": item.get("name") or char_id,
            "en": item.get("appellation") or "",
            "rarity": rarity(item.get("rarity")),
            "profession": item.get("profession") or "",
            "branch": item.get("subProfessionId") or "",
            "skins": sorted(by_char.get(char_id, []), key=lambda s: (s["name"] != "", s["id"])),
        }
        operators.append(entry)
    operators.sort(key=lambda o: (-o["rarity"], o["id"]))

    OUT.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "schema": 1,
        "generatedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "operators": operators,
    }
    OUT.write_text(json.dumps(payload, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    print(f"{len(operators)} operators, {sum(len(o['skins']) for o in operators)} skins -> {OUT}")


if __name__ == "__main__":
    sys.exit(main())
