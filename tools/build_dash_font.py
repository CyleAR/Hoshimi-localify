"""Builds dashfont.bundle, the font that draws U+2E3A and U+2E3B (long dashes).

Pretendard has neither glyph. The bundle is a copy of the koreanfont bundle whose font only contains two bars with
the shape they have in the unmodified game (SourceSansPro-Regular, drawn by the game at 1.5x).

usage: python build_dash_font.py <koreanfont> <dashfont.bundle>
needs: UnityPy 1.10, fonttools
"""
import io
import sys

import UnityPy
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen

NAME = "HoshimiDash"
POINT_SIZE = 80
PADDING = 18  # (padding + 1) / point size is close to the 8/34 of Solis-MK5, so outlines match
ATLAS_WIDTH, ATLAS_HEIGHT = 512, 128
DASHES = {0x2E3A: ("twoemdash", 1500), 0x2E3B: ("threeemdash", 2200)}  # advance in SourceSansPro
SCALE = 1.5


def bar(left, bottom, right, top):
    pen = TTGlyphPen(None)
    pen.moveTo((left, bottom))
    pen.lineTo((left, top))
    pen.lineTo((right, top))
    pen.lineTo((right, bottom))
    pen.closePath()
    return pen.glyph()


def build_font():
    s = lambda v: round(v * SCALE)
    glyphs = {".notdef": TTGlyphPen(None).glyph()}
    metrics = {".notdef": (500, 0)}
    for name, advance in DASHES.values():
        glyphs[name] = bar(s(41), s(223), s(advance - 41), s(280))
        metrics[name] = (s(advance), s(41))
    fb = FontBuilder(1000, isTTF=True)
    fb.setupGlyphOrder(list(glyphs))
    fb.setupCharacterMap({cp: name for cp, (name, _) in DASHES.items()})
    fb.setupGlyf(glyphs)
    fb.setupHorizontalMetrics(metrics)
    fb.setupHorizontalHeader(ascent=880, descent=-120)
    fb.setupNameTable({"familyName": NAME, "styleName": "Regular"})
    fb.setupOS2(sTypoAscender=880, sTypoDescender=-120, usWinAscent=880, usWinDescent=120)
    fb.setupPost()
    out = io.BytesIO()
    fb.save(out)
    return out.getvalue()


def main(source, target):
    env = UnityPy.load(source)
    font_data = build_font()
    for obj in env.objects:
        kind = obj.type.name
        if kind not in ("Font", "MonoBehaviour", "Material", "Texture2D", "AssetBundle"):
            continue
        tree = obj.read_typetree()
        if kind == "Font":
            tree["m_Name"] = NAME
            tree["m_FontData"] = list(font_data)
            tree["m_FontNames"] = [NAME]
        elif kind == "MonoBehaviour":
            assert not tree["m_GlyphTable"] and not tree["m_CharacterTable"]
            tree["m_Name"] = NAME + " SDF"
            # TMP looks fonts and materials up by these hashes, so they must differ from the Korean font.
            tree["hashCode"], tree["materialHashCode"] = 0x2E3A, 0x2E3B
            tree["m_AtlasWidth"], tree["m_AtlasHeight"], tree["m_AtlasPadding"] = ATLAS_WIDTH, ATLAS_HEIGHT, PADDING
            tree["m_FreeGlyphRects"] = [{"m_X": 0, "m_Y": 0, "m_Width": ATLAS_WIDTH - 1, "m_Height": ATLAS_HEIGHT - 1}]
            face = tree["m_FaceInfo"]
            face["m_FamilyName"], face["m_StyleName"], face["m_UnitsPerEM"] = NAME, "Regular", 1000
            face["m_PointSize"], face["m_Scale"] = POINT_SIZE, 1.0
            face["m_LineHeight"], face["m_AscentLine"], face["m_DescentLine"] = 80.0, 70.4, -9.6
        elif kind == "Material" and tree["m_Name"].endswith("SDF Material"):
            tree["m_Name"] = NAME + " SDF Material"
            values = {"_GradientScale": PADDING + 1.0, "_TextureWidth": float(ATLAS_WIDTH),
                      "_TextureHeight": float(ATLAS_HEIGHT)}
            props = tree["m_SavedProperties"]
            props["m_Floats"] = [(k, values.get(k, v)) for k, v in props["m_Floats"]]
        elif kind == "Texture2D" and tree["m_Name"].endswith("SDF Atlas"):
            tree["m_Name"] = NAME + " SDF Atlas"
        elif kind == "AssetBundle":
            tree["m_Name"] = tree["m_AssetBundleName"] = "dashfont"
            tree["m_Container"] = [(path.replace("pretendardjp-semibold", NAME.lower()), info)
                                   for path, info in tree["m_Container"]]
        obj.save_typetree(tree)

    # Unity refuses to load two bundles that contain a file with the same name.
    bundle = env.file
    for old in list(bundle.files):
        assert old.startswith("CAB-"), old
        bundle.files["CAB-" + "da5f" * 8] = bundle.files.pop(old)
    with open(target, "wb") as f:
        f.write(bundle.save(packer="lz4"))


if __name__ == "__main__":
    main(*sys.argv[1:3])
