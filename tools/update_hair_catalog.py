"""Update app/src/main/assets/hair_catalog.json, the list of hairs and outfits a pack can replace.

usage: python update_hair_catalog.py [<master data folder>]

Always refreshes the Korean names from the bundled translation data. With a folder holding the game's
master data (Costume.json, Hair.json and Character.json), it also adds the hairs and outfits the
catalog does not have yet. Existing entries keep their names and IDs.
"""
import json
import pathlib
import sys
from collections import Counter

ASSETS = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets"
CATALOG = ASSETS / "hair_catalog.json"
TRANSLATIONS = ASSETS / "hoshimi-local/local-files/masterTrans"


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def korean_names(table):
    """Master ID -> Korean name."""
    data = read(TRANSLATIONS / f"{table}.json")["data"]
    return {key[:-len("|name")]: value for key, value in data.items() if key.endswith("|name") and value}


def hair_kind(asset, sd_asset):
    if sd_asset.startswith("ornament_hair"):
        return "accessory"
    return "style" if asset.split("-")[1] in ("hair", "base") else "costume"


def add_new_entries(catalog, folder):
    codes = {c["id"]: c["assetId"] for c in read(folder / "Character.json")}
    hairs = {h["id"]: h for h in read(folder / "Hair.json")}
    known = {c["code"] for c in catalog["characters"]}
    outfit_ids = {o["id"] for o in catalog["outfits"]}
    hair_assets = {h["asset"] for h in catalog["hairs"]}
    added = 0

    for hair in hairs.values():
        asset = hair["hairAssetId"]
        code = codes.get(hair["characterId"])
        # A hair of another character is listed with its owner.
        if asset in hair_assets or code not in known or not asset.startswith(f"{code}-"):
            continue
        entry = {"asset": asset, "character": code, "nameEn": "", "nameJa": hair["name"],
                 "kind": hair_kind(asset, hair["sdHairAssetId"])}
        if entry["kind"] == "accessory":
            entry["parent"] = asset[:-1] + "0"
        catalog["hairs"].append(entry)
        hair_assets.add(asset)
        added += 1

    for costume in read(folder / "Costume.json"):
        code = codes.get(costume["characterId"])
        default_hair = hairs.get(costume["defaultHairId"])
        if costume["id"] in outfit_ids or code not in known or not default_hair:
            continue
        entry = {"id": costume["id"], "character": code, "nameEn": "", "nameJa": costume["name"],
                 "body": costume["bodyAssetId"], "hair": default_hair["hairAssetId"], "icon": costume["sdAssetId"]}
        if costume["sdAssetId"] != costume["bodyAssetId"]:
            entry["chibi"] = costume["sdAssetId"]
        catalog["outfits"].append(entry)
        added += 1

    if added:
        catalog["hairs"].sort(key=lambda h: h["asset"])
        catalog["outfits"].sort(key=lambda o: o["id"])
        for field in ("body", "hair"):
            counts = Counter(o[field] for o in catalog["outfits"])
            for outfit in catalog["outfits"]:
                if counts[outfit[field]] > 1:
                    outfit[f"{field}Shared"] = True
    return added


def add_korean_names(catalog):
    characters, hairs, costumes = (korean_names(t) for t in ("Character", "Hair", "Costume"))
    outfits = catalog["outfits"]
    for outfit in outfits:
        outfit["nameKo"] = costumes.get(outfit["id"], "")
    # Names a hair shares with an outfit are translated the same way.
    by_japanese = {o["nameJa"]: o["nameKo"] for o in outfits if o["nameKo"]}
    for hair in catalog["hairs"]:
        hair["nameKo"] = hairs.get(f"hair-{hair['asset']}") or by_japanese.get(hair["nameJa"], "")
    for character in catalog["characters"]:
        character["nameKo"] = characters.get(f"char-{character['code']}", "")

    for name in ("characters", "hairs", "outfits"):
        missing = [e.get("code") or e.get("asset") or e.get("id") for e in catalog[name] if not e["nameKo"]]
        for entry in catalog[name]:
            if not entry["nameKo"]:
                del entry["nameKo"]
        print(f"{name}: {len(catalog[name])}, without a Korean name: {len(missing)} {missing[:12]}")


def main():
    catalog = read(CATALOG)
    if len(sys.argv) > 1:
        print("added:", add_new_entries(catalog, pathlib.Path(sys.argv[1])))
    add_korean_names(catalog)
    CATALOG.write_text(json.dumps(catalog, ensure_ascii=False, separators=(",", ":")) + "\n",
                       encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
