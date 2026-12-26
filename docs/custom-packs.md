# Custom Hair and Outfit Packs

This page explains how to make a custom hair or outfit pack for the Hoshimi Localify module app. It assumes you can already edit Unity models and bundles. It does not teach the game or the app.

For the app itself, see [README.md](../README.md). The pack format, and this page, come from [HoshimiLocalify-en](https://github.com/Project-Hoshimi/HoshimiLocalify-en).

## 1. What a pack can do

A pack replaces an existing hairstyle or an existing outfit. It cannot add a new hairstyle or outfit to the game.

There are two pack types:

- **Hair pack** (`"type": "hair"`): replaces a hairstyle (a style hair or a costume hair). It has one main model and any number of accessory versions, within the zip's limit of 64 entries. It may also have a chibi.
- **Outfit pack** (`"type": "outfit"`): replaces an outfit. It has one body model and an optional hair model. It may also have a chibi.

Both types can carry icons.

One pack is for one character. All models in a pack belong to the character's pack and can only be assigned to that character's hairstyles or outfits.

Packs live only in the app on the phone. They are not part of this repository.

## 2. Pack layout

A pack is a zip file. `pack.json` must be at the root of the zip. It must be named exactly `pack.json`.

Every other file listed in `pack.json` must also be in the zip. The zip must not contain any other files.

File and folder names inside the zip are free, as long as each path follows the path rules in section 4. The app does not keep your zip names; it stores files under names built from your model IDs.

Example folder tree:

```
my-pack.zip
├── pack.json
├── models/
│   ├── star_braids.unity3d
│   └── star_clip.unity3d
├── icons/
│   ├── star_braids.png
│   └── star_clip.png
└── chibi/
    ├── texture.unity3d
    ├── atlas.unity3d
    └── skeleton.unity3d
```

Include only the files your `pack.json` lists.

## 3. pack.json

`pack.json` is UTF-8 JSON. Unknown fields are ignored. A leading byte order mark is allowed.

Use `"formatVersion": 2`. Version 1 is still accepted for old hair packs, but it cannot set `type`, cannot use outfits, and cannot use a chibi.

### Top-level fields

| Field | Required | Allowed values | Meaning |
|---|---|---|---|
| `formatVersion` | Yes | `1` or `2` | Manifest version. Use `2`. |
| `id` | Yes | `[a-z0-9-]{1,64}` | Pack ID. Importing a pack with the same ID replaces the old one. |
| `name` | Yes | Non-blank text | Pack name shown in the app. |
| `author` | No | Text | Author name shown in the app. Blank is treated as absent. |
| `character` | Yes | `[a-z]{2,8}`, known in the catalog | Character code from `hair_catalog.json`. |
| `models` | Yes | Array | Flat list of models. Used by both hair and outfit packs. |
| `type` | Version 2: yes; version 1: no | `"hair"` or `"outfit"` | Pack type. Version 1 is always `"hair"`. |
| `chibi` | No | Object | Chibi definition, for hair and outfit packs. Version 1 cannot use it. |

### Model fields (`models` array)

Models have no target field. The user chooses the target in the app.

| Field | Required | Allowed values | Meaning |
|---|---|---|---|
| `id` | Yes | `[a-z0-9-]{1,64}`, unique inside the pack | Model ID, used for slots and replacement. |
| `name` | Yes | Non-blank text | Model name shown in the app. |
| `role` | Yes | Hair pack: `"main"`, `"accessory"`. Outfit pack: `"body"`, `"hair"` | What the model is for. |
| `file` | Yes | Safe zip path | The model bundle file. |
| `icon` | No | Safe zip path | PNG icon for this model. Outfit packs may set it only on the body model. |

Role rules:

- A hair pack must have exactly one `"main"` model. `"accessory"` models are optional.
- An outfit pack must have exactly one `"body"` model and at most one `"hair"` model. No other roles are allowed.

### Chibi fields (`chibi` object)

| Field | Required | Allowed values | Meaning |
|---|---|---|---|
| `target` | Hair pack: yes; outfit pack: not allowed | A hairstyle asset of the same character | The hairstyle the chibi is for. The chibi of an outfit pack follows the outfit the user chooses. |
| `texture` | Yes | Safe zip path | Chibi texture bundle. |
| `atlas` | Yes | Safe zip path | Chibi atlas bundle. |
| `skeleton` | Yes | Safe zip path | Chibi skeleton bundle. |

In a hair pack, the `target` must start with the character code followed by `-`, match `[a-z0-9]+(?:-[a-z0-9]+)*`, and be a style or costume hair of that character in the catalog. It is not an accessory.

### Example 1: hair pack with one accessory version and icons

`pack.json`:

```json
{
  "formatVersion": 2,
  "id": "smr-star-braids",
  "name": "Star Braids",
  "author": "Made Up",
  "character": "smr",
  "type": "hair",
  "models": [
    {
      "id": "main",
      "name": "Star Braids",
      "role": "main",
      "file": "models/star_braids.unity3d",
      "icon": "icons/star_braids.png"
    },
    {
      "id": "star-clip",
      "name": "Star Clip",
      "role": "accessory",
      "file": "models/star_clip.unity3d",
      "icon": "icons/star_clip.png"
    }
  ]
}
```

Zip files:

```
pack.json
models/star_braids.unity3d
models/star_clip.unity3d
icons/star_braids.png
icons/star_clip.png
```

### Example 2: hair pack with a chibi

`pack.json`:

```json
{
  "formatVersion": 2,
  "id": "smr-twin-tails-chibi",
  "name": "Twin Tails with Chibi",
  "character": "smr",
  "type": "hair",
  "models": [
    {
      "id": "main",
      "name": "Twin Tails",
      "role": "main",
      "file": "models/twin_tails.unity3d"
    }
  ],
  "chibi": {
    "target": "smr-hair-20",
    "texture": "chibi/texture.unity3d",
    "atlas": "chibi/atlas.unity3d",
    "skeleton": "chibi/skeleton.unity3d"
  }
}
```

Zip files:

```
pack.json
models/twin_tails.unity3d
chibi/texture.unity3d
chibi/atlas.unity3d
chibi/skeleton.unity3d
```

### Example 3: outfit pack with body and hair

`pack.json`:

```json
{
  "formatVersion": 2,
  "id": "smr-sea-outfit",
  "name": "Sea Outfit",
  "character": "smr",
  "type": "outfit",
  "models": [
    {
      "id": "body",
      "name": "Sea Outfit Body",
      "role": "body",
      "file": "models/body.unity3d",
      "icon": "icons/body.png"
    },
    {
      "id": "hair",
      "name": "Sea Outfit Hair",
      "role": "hair",
      "file": "models/hair.unity3d"
    }
  ]
}
```

Zip files:

```
pack.json
models/body.unity3d
models/hair.unity3d
icons/body.png
```

### Example 4: outfit pack with a chibi

The chibi has no `target`.

`pack.json`:

```json
{
  "formatVersion": 2,
  "id": "smr-sea-outfit-chibi",
  "name": "Sea Outfit with Chibi",
  "character": "smr",
  "type": "outfit",
  "models": [
    {
      "id": "body",
      "name": "Sea Outfit Body",
      "role": "body",
      "file": "models/body.unity3d"
    }
  ],
  "chibi": {
    "texture": "chibi/texture.unity3d",
    "atlas": "chibi/atlas.unity3d",
    "skeleton": "chibi/skeleton.unity3d"
  }
}
```

Zip files:

```
pack.json
models/body.unity3d
chibi/texture.unity3d
chibi/atlas.unity3d
chibi/skeleton.unity3d
```

## 4. Rules and limits

These checks run when you import a pack. Sizes are measured on the unpacked bytes. Sizes written in zip headers are ignored.

Zip and files:

- The file must be a valid zip.
- At most **64** zip entries. The app counts folders as entries too, even though the message says files.
- Every unpacked file together must be at most **200 MB**.
- `pack.json` must exist and be at most **1 MB**.
- Each model file must be at most **32 MB**.
- Each chibi file must be at most **8 MB**.
- Each icon must be at most **2 MB**.
- Every path in the zip must be relative and use `/` between segments. Empty segments are not allowed. `.` and `..` are not allowed. Backslash, colon, and control characters are not allowed.
- The same path cannot appear twice in the zip.
- Every path listed in `pack.json` for a model, icon, or chibi must exist in the zip.
- No other file may be in the zip.
- No path may be used twice in `pack.json`, including across models, icons, and chibi.
- Two model or chibi files with identical content are rejected, even inside the same pack.
- A model or chibi file with the same content as a file in another installed pack is rejected on import. Unity cannot open the same bundle twice.
- Every model and chibi file must start with the `UnityFS` header.
- Every icon must be a valid PNG whose header size is from **1 to 1024** pixels wide and from **1 to 1024** pixels high. The app fully decodes it.

Manifest:

- `formatVersion` must be **1** or **2**.
- Pack `id` and every model `id` must match `[a-z0-9-]{1,64}`.
- Model IDs must be unique inside the pack.
- Pack `name` and every model `name` must not be blank.
- `character` must match `[a-z]{2,8}` and must exist in the catalog.
- Version 1 must not have `type` or `chibi`.
- Version 2 must have `type`, and it must be `"hair"` or `"outfit"`.
- Hair packs: only `main` and `accessory` roles; exactly **one** `main` model.
- Outfit packs: only `body` and `hair` roles; exactly **one** `body` model; at most **one** `hair` model.
- Outfit packs: only the `body` model may have an icon.
- Chibi of a hair pack: the target must start with `<character>-`, match `[a-z0-9]+(?:-[a-z0-9]+)*`, and be a style or costume hair of the character in the catalog.
- Chibi of an outfit pack: `target` is not allowed.
- The three chibi files must be distinct.
- All three chibi files are required if `chibi` is present.

## 5. Finding character codes and chibi targets

The catalog is in `app/src/main/assets/hair_catalog.json`. It is one line of JSON. Open it in an editor or read it with a script.

Its top-level fields are `formatVersion`, `characters`, `hairs`, and `outfits`. `nameEn` can be empty and `nameKo` can be missing; the app then shows another name.

- `characters` lists each character with `code`, `nameEn`, `nameJa`, and `nameKo`. Use `code` for the pack's `character` field.
- `hairs` lists hairstyles and accessories. Each entry has `asset`, `character`, `nameEn`, `nameJa`, `nameKo`, and `kind`.
  - `"kind": "style"` is a standalone hairstyle.
  - `"kind": "costume"` is a hair that belongs to a costume. A hair pack can target it too.
  - `"kind": "accessory"` is an extra hair piece for a style. It has a `parent` field naming the style. Accessories are not targets; they are the slots an accessory model fills.
- `outfits` lists outfits an outfit pack can replace. Each entry has `id`, `character`, `nameEn`, `nameJa`, `nameKo`, `body`, `hair`, and `icon`. `body`, `hair`, and `icon` are asset names used for game file paths. `bodyShared` and `hairShared` are optional; `true` means another outfit uses the same body or hair asset. `chibi` is the asset name of the outfit's chibi; it is only listed when it differs from `body`.

For example, the real catalog has:

```json
{"code":"smr","nameEn":"Okuyama Sumire","nameJa":"奥山すみれ"}
```

```json
{"asset":"smr-hair-20","character":"smr","nameEn":"Frill Twins","nameJa":"フリルツイン","kind":"style"}
{"asset":"smr-hair-21","character":"smr","nameEn":"Flower Wreath","nameJa":"フラワーリース","kind":"accessory","parent":"smr-hair-20"}
```

and an outfit:

```json
{"id":"cos-smr-ggyt-00","character":"smr","nameEn":"Gyogyotto Style","nameJa":"魚魚っとスタイル","body":"smr-ggyt-00","hair":"smr-ggyt-00","icon":"smr-ggyt-00"}
```

For the chibi target of a hair pack, choose a `style` or `costume` entry of the same character, such as `smr-hair-20`. Do not choose an accessory.

## 6. How targets work

The user chooses the target in the app. `pack.json` does not choose it.

For a hair pack, the target list shows the character's styles first, then the character's costume hairs. Accessories are not targets.

- With accessory slots: the chosen hairstyle gets the pack's main model. The style's accessory slots are filled with the pack's accessory models in pack order. Extra accessory slots stay original. Extra accessory models are unused. The user can reassign each accessory slot to another accessory model of the pack or back to Original. The main model cannot be put on an accessory slot. A model can be used on only one slot at a time.
- With no accessory slots: the app shows the target's model choice from all models in the pack. Any model in the pack can be chosen for the hairstyle. Usually this is the main model.
- In both cases the pack must have at least one model and the chosen target must have a model.
- Several costumes can share one costume hair. Replacing it changes the hair of all of them.

For an outfit pack, the target list shows the character's outfits. The body model always goes on the outfit's body asset. The hair model is optional.

- If other outfits share the hairstyle (`hairShared` is `true`), the pack's hair model is not used. The app shows: "The pack's hair is not used, because other outfits share this hairstyle."
- If other outfits share the body (`bodyShared` is `true`), replacing the body changes those outfits too. The app shows: "Other outfits that use the same model change too."
- If the pack has a chibi and other outfits use the same chibi, replacing it changes those outfits too. The app shows: "Other outfits that use the same chibi change too."

### Chibi

The chibi of a hair pack is used only when the chosen target is exactly the chibi's `target` hairstyle. On any other target, the hairstyle uses the pack's models but the chibi stays original.

It covers its target hairstyle and all of that style's accessory versions, because they are skins in the same skeleton. The chibi does not follow reassigned accessory slots. If the user reassigns an accessory, the app warns: "The chibi's accessories do not follow this choice."

The chibi of an outfit pack is used on every outfit the user chooses. It is replaced even when the pack's hair model is left out because the hairstyle is shared.

An outfit's chibi includes its own head. The game shows that head only with the outfit's default hairstyle. With any other hairstyle it shows the chibi of that hairstyle instead, which an outfit pack does not change.

### Conflicts between packs

Two packs conflict when they would replace the same game file.

- A pack cannot be switched on if another enabled pack already replaces any of the same game files. The app shows which hairstyle is already replaced by which pack.
- If the target is changed while the pack is enabled and another enabled pack claims it, the new choice is saved but the pack is switched off.
- In a conflict, the later pack contributes no files. The game file list takes the earlier pack and skips the conflicting pack.
- At app start, enabled packs are checked again. An invalid assignment is cleared and the pack is switched off. A later enabled pack with a conflicting file is switched off.
- Importing a pack whose model or chibi file is already in another installed pack fails. Remove the other pack first.
- A disabled pack does not conflict with anything. An inactive chibi (target not chosen) claims no chibi files.
- Two outfit packs with a chibi also conflict when their outfits only share the chibi.

### Re-importing a pack with the same ID

When a pack with an installed ID is imported again, the app asks before replacing. The old assignment is kept where possible:

- The old target is kept if it is still valid for the new pack.
- Slots are kept for models that still exist in the new pack, while the old target is valid.
- The old enabled state is kept.
- If the kept assignment is no longer valid, the target and slots are cleared and the pack is switched off.
- If the kept assignment conflicts with an enabled pack, the assignment is kept but the pack is switched off.

For updates of a hair pack, keep the model IDs the same, above all the main model's. If the model used on the target hairstyle is gone, the target and slots are cleared and the pack is switched off. If an accessory model is gone, its slot goes back to Original. Outfit packs keep their target even if the model IDs change.

### File limit sent to the game

The app sends a file list to the game. The game accepts at most **200** files in that list. Each game path is at most **128** characters. These limits concern the generated game list, not zip names. Models, icons, and active chibi files of all enabled packs count.

If there are more than 200 files, the app sends no list and shows: "Too many pack files". The game then keeps the packs it had before. Switch some packs off to get under the limit.

## 7. Making the model files

These facts come from testing with the game. The app does not check them. Where stated, the game checks them.

- Each model is an Android Unity AssetBundle with exactly **one** main asset. That asset is a GameObject prefab. Its name must follow the rule in the game: the file name stem, without folders and extension, must be `mdl_chr_<something>_hair` or `mdl_chr_<something>_body`, where `<something>` is not empty. The part must match its role: `_hair` for `main`/`accessory` models and for an outfit's `hair` model; `_body` for an outfit's `body` model. The game checks this. The name does not have to match the hairstyle or outfit it replaces.
- Start from an official model of the same character. That keeps bones, scripts, and shaders compatible. The bundles of the tested game version were built with Unity **2022.3.57f1**.
- Every bundle needs its own internal name (CAB name). If two loaded bundles share one, Unity refuses the second and the original appears. A model that keeps an official bundle's name can stop that official model from loading.
- Each accessory version is a complete hair model, not just the accessory.
- The mesh tangent channel holds the outline normals, not tangents. Its `w` is 0. Without them, outlines and shading look wrong.
- Textures use the alpha channel as data. Do not premultiply colour by alpha. Build each channel's mipmaps separately. Otherwise specks appear and change with the distance.
- Recalculate the bounds of changed meshes and bones. Otherwise parts can disappear at the screen edge.

The app only checks the `UnityFS` header, file size, and manifest fields. Other model problems appear when the game loads the bundle.

## 8. Making a chibi

A chibi consists of three AssetBundles:

1. texture (`texture`)
2. atlas text (`atlas`)
3. skeleton (`skeleton`)

Use the Spine **3.8** format of the original game.

Keep the names of regions, slots, skins, and animations.

Names of the assets inside the bundles, with exactly one asset per bundle:

- Hair pack: exactly as in the official files of that hairstyle.
- Outfit pack: `spi_sd_chr_cos_<name>` for the texture, `spi_sd_chr_cos_<name>.atlas` for the atlas, and `spi_sd_chr_cos_<name>.skl` for the skeleton. `<name>` consists of lowercase letters, digits, and hyphens. The game checks this. The name does not have to match the outfit it replaces.
- The page name in the atlas text must be the texture's asset name plus `.png`.

Use straight alpha.

Give each bundle its own internal name (CAB name). Do not reuse official internal names.

The chibi of a hair pack covers the hairstyle and all its accessory versions, because the accessory versions are skins in the same skeleton.

The three files belong together. If one is missing, the game uses the original chibi. If one file of an outfit's chibi cannot be opened or has a wrong asset name, the game uses the original chibi too. If a file cannot be loaded later, the game uses the original files from then on, until it is restarted. Parts that were already loaded are not undone, so the chibi can look wrong until then.

## 9. Icons

Icons are PNG files within the limits in section 4: at most 2 MB, at most 1024 × 1024 pixels. Official icons are 256 × 256 pixels with a transparent background.

- A hair pack can give an icon to each model. When that model is used on a hairstyle, the icon replaces that hairstyle's icon.
- An outfit pack can give an icon only to its body model. It replaces the outfit's icon.
- The app also uses the main model's icon in the pack list.

## 10. Testing on the phone

1. Turn on debug mode, open the **Outfit Packs** page in the app, tap **Import pack**, and choose your zip.
2. Tap **Change** and choose the hairstyle or outfit.
3. Switch the pack on with **Use this pack**.
4. Fully close the game and reopen it.

Check the hairstyle or outfit, its accessories, its chibi, and its icon in the game.

Do not take photos in the game while testing on the official server. Photos are uploaded as pictures and would show the custom hair or outfit.

Problem messages shown by the app are below. Words in angle brackets, such as &lt;file&gt; or &lt;pack&gt;, stand for the actual name.

| Message | Likely cause |
|---|---|
| This file is not a zip file. | The file is empty, not a zip, or the import did not pick a zip. |
| The zip file is damaged or uses unsafe file names. | The zip is truncated or damaged, or an entry name is not valid UTF-8. |
| The pack contains an unsafe file path: &lt;file&gt; | A path inside the zip uses `..`, `.`, an empty segment, an absolute path, a backslash, a colon, or a control character. |
| The pack uses this file more than once: &lt;file&gt; | The same zip path appears twice, or a path is listed twice in `pack.json`. |
| The pack contains more than 64 files. | The zip has more than 64 entries, including folders. |
| This file in the pack is too large: &lt;file&gt; (models up to 32 MB, icons up to 2 MB) | A model is over 32 MB, a chibi file is over 8 MB, an icon is over 2 MB, or `pack.json` is over 1 MB. |
| The unpacked pack is larger than 200 MB. | All unpacked files together exceed 200 MB. |
| This is not a pack: pack.json is missing. | `pack.json` is not at the zip root or has another name. |
| The pack description (pack.json) is not valid. | `pack.json` is not valid UTF-8 JSON, misses a required field, has an unknown `type` or `role`, uses the role `body` or `hair` in a hair pack, uses `type` or `chibi` in version 1, misses `type` in version 2, or misses the chibi `target` in a hair pack. |
| This pack was made for a newer app version. Update Hoshimi Localify. | `formatVersion` is not 1 or 2. |
| The pack contains an invalid ID: "&lt;ID&gt;" | A pack or model ID does not match `[a-z0-9-]{1,64}`. |
| Two models in the pack have the same ID: &lt;ID&gt; | Two models use the same `id`. |
| The pack or one of its models has no name. | The pack name or a model name is blank. |
| The pack contains an invalid character code: "&lt;character&gt;" | `character` does not match `[a-z]{2,8}`. |
| This pack is for a character the app does not know: &lt;character&gt; | `character` is not in `hair_catalog.json`. |
| A pack must have exactly one main model. | A hair pack has zero or more than one `main` model. |
| A file is missing from the pack: &lt;file&gt; | A listed model, icon, or chibi file is not inside the zip. |
| The pack contains a file that pack.json does not list: &lt;file&gt; | The zip contains an extra file not used by `pack.json`. |
| This file is not a Unity model: &lt;file&gt; | A model or chibi file does not start with `UnityFS`. |
| This icon is not a valid PNG of up to 1024 × 1024 pixels: &lt;file&gt; | The icon is not a PNG, is larger than 1024 pixels in a dimension, or cannot be decoded. |
| The pack contains the same model twice: &lt;file&gt; | Two model or chibi files have identical content. |
| The model "&lt;model&gt;" is already installed with the pack "&lt;pack&gt;". The game cannot open the same model twice. Remove that pack first. | A model or chibi file has the same content as a file in another installed pack. |
| "&lt;target&gt;" is already replaced by the pack "&lt;pack&gt;". Switch that pack off or choose another target. | The pack cannot be switched on because another enabled pack replaces one of the same game files. |
| Choose what this pack replaces first (Change). | The pack is switched on before choosing a target. |
| The chibi of an outfit pack must not have a target. It always follows the chosen outfit. | An outfit pack's `chibi` object has a `target`. |
| The chibi target is not a hairstyle of this character: &lt;target&gt; | The chibi `target` is invalid or not a style/costume hair of the character. |
| An outfit pack must have one body model and at most one hair model, and no other models. | An outfit pack has wrong roles, zero or several body models, or several hair models. |
| Only the body model of an outfit pack can have an icon: &lt;file&gt; | The outfit pack's hair model has an icon. |
| Something went wrong: &lt;details&gt; | Another unexpected error, such as a storage problem. |

Problems found only in the game are written to the phone's log. Search it for these texts:

- `[ModelReplace]` (log tag `HoshimiLocal-Native`): a model or chibi could not be used.
- `[HairPacks]` (log tag `HoshimiLocalify`): the pack files could not be copied into the game.

When the game cannot use a replacement model, it shows the original model.

## 11. Sharing

Packs are not part of this project. Do not add models, textures, or icons made from game files to this repository or to its issues.

Pack changes are visible only on the user's phone. However, photos taken in the game are uploaded as pictures and show custom hair or outfit changes. Keep this in mind before sharing photos.
