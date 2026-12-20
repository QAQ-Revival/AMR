"""Build the offline resource index from Kengxxiao/ArknightsGameData zh_CN/gamedata.

python tools/update_resources.py path/to/zh_CN/gamedata
Requires excel/ and story/{activities,obt}/. story_atlases.json maps Texture2D path IDs to names
from Android avg/imgs bundles (BundleInspector.summarize). Atlas numbers are not
chapter numbers. Only identifiers and display names go into the app.
"""
import argparse
import json
import re
from collections import defaultdict
from pathlib import Path

TOOLS = Path(__file__).resolve().parent
OUT = TOOLS.parent / "app/src/main/assets/catalog/resources.json"
PORTRAIT = re.compile(r'\[(?:Character|CharSlot|CharacterCutin)\s*\(([^\]\n]+)', re.I)
NAMES = re.compile(r'\bname[12]?\s*=\s*"((?:avg(?:new)?|char|npc)_[\w-]+)(?:[#$][^"]*)?"', re.I)
PICTURE = re.compile(r'\bimage\s*=\s*"([\w-]+)"', re.I)


def chapter(n):
    digits = "〇一二三四五六七八九"
    if n == 0:
        return "序章"
    if n >= 100:
        return f"第{n}章"
    tens, units = divmod(n, 10)
    prefix = (digits[tens] if tens > 1 else "") + ("十" if tens else "")
    return "第" + prefix + (digits[units] if units else "") + "章"


def build(root):
    def table(name):
        return json.loads((root / "excel" / (name + ".json")).read_text(encoding="utf-8"))

    operators = json.loads((OUT.parent / "operators.json").read_text(encoding="utf-8"))["operators"]
    names = {op["id"].split("_")[2]: op["name"] for op in operators}
    titles, scripts = {}, {}
    for key, group in table("story_review_table").items():
        title = group["name"]
        if group["entryType"] == "MAINLINE":
            title = chapter(int(key.split("_")[1])) + " · " + title
        if key.startswith("story_") and key.split("_")[1] in names:
            title = names[key.split("_")[1]] + " · " + title
        titles[key] = title
        for record in group["infoUnlockDatas"]:
            if record["storyTxt"]:
                scripts[record["storyTxt"].lower()] = key

    for key, group in table("roguelike_topic_table")["topics"].items():
        titles[key] = group["name"]
    display = table("display_meta_table")
    for path, item in display["storyVariantData"].items():
        if item["storyId"] in scripts:
            scripts[path.lower()] = scripts[item["storyId"]]
    for folder in ("roguelike", "rogue"):
        for path in (root / "story/obt" / folder).rglob("*.txt"):
            script = path.relative_to(root / "story").with_suffix("").as_posix().lower()
            match = re.search(r"rogue_?(\d+)(?:\D|$)", script)
            if match:
                key = "rogue_" + match[1]
                if key in titles:
                    scripts[script] = key

    portraits, pictures = defaultdict(set), defaultdict(set)
    for script, group in scripts.items():
        text = (root / "story" / (script + ".txt")).read_text(encoding="utf-8-sig")
        text = "\n".join(line for line in text.splitlines() if line.lstrip().startswith("["))
        for command in PORTRAIT.findall(text):
            for name in NAMES.findall(command):
                portraits[name.lower()].add(group)
        for name in PICTURE.findall(text):
            pictures[name.lower()].add(group)

    # Multiple chapters can reuse a whole background or a single picture from an atlas.
    # Keep object IDs for shared atlases so a known mod delta can narrow the list.
    albums, textures = {}, {}
    for atlas, images in json.loads((TOOLS / "story_atlases.json").read_text(encoding="utf-8")).items():
        hits = {group for image in images.values() for group in pictures.get(image, ())}
        if hits:
            albums[atlas] = sorted(hits)
        if len(hits) > 1:
            textures[atlas] = images

    home = display["homeBackgroundData"]
    audio = table("audio_data")
    tracks = {m["bank"]: m["name"] for m in audio["musics"]}
    music = {}
    for bank in audio["bgmBanks"]:
        if tracks.get(bank["name"], "").strip():
            for path in (bank["intro"], bank["loop"]):
                if path:
                    stem = re.sub(r"_(intro|loop)$", "", Path(path).name.lower())
                    music[stem] = tracks[bank["name"]]
    return {
        "titles": titles,
        "portraits": {k: sorted(v) for k, v in portraits.items()},
        "pictures": {k: sorted(v) for k, v in pictures.items()},
        "albums": albums,
        "textures": textures,
        "enemies": {k: e["name"] for k, e in table("enemy_handbook_table")["enemyData"].items() if e["name"]},
        "backgrounds": {bg["bgId"]: bg["bgName"] for bg in home["homeBgDataList"]},
        "themes": {theme["id"]: theme["tmName"] for theme in home["themeList"]},
        "cards": {k: s["name"] for k, s in display["nameCardV2Data"]["skinData"].items()},
        "music": music,
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("gamedata", type=Path)
    result = build(parser.parse_args().gamedata)
    with OUT.open("w", encoding="utf-8", newline="\n") as out:
        json.dump(result, out, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
        out.write("\n")
    print({key: len(values) for key, values in result.items()})
