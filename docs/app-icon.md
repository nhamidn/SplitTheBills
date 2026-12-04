# Shared Android and iOS app icon

The icon shows one bill split into two receipt halves. Warm white and mint contrast with
the deep teal background. The lightning-shaped gap communicates splitting; there is no
small text, currency symbol, embedded corner mask, or baked shadow.

## Android source artwork

The source of truth is `app/src/main/res/drawable/`:

- `ic_launcher_background.xml`: full-bleed, opaque `#173F36` background.
- `ic_launcher_foreground.xml`: `#F7FAF5` and `#78DDAF` receipt halves. Line items are transparent cutouts.
- `ic_launcher_monochrome.xml`: identical paths in white, preserving the cutouts for themed launchers.

All layers are XML vectors on a 108 × 108 viewport. The symbol is centered inside the
66 dp adaptive safe area. `mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml`
reference these layers, allowing launchers to choose circle, squircle, or other masks.
The app's minimum API is 24; `mipmap-anydpi/` supplies XML vector fallbacks for API 24–25.
The old Android Studio launcher WebP assets have been removed.

After editing the vector layers, regenerate the fallbacks and check monochrome parity:

```sh
python3 scripts/sync_launcher_vectors.py
./gradlew :app:processDebugResources
```

## Matching iOS assets

The sibling `SplitTheBills-IOS` checkout renders these exact paths and colors using
`scripts/sync_android_icon.py` (Python standard library plus `rsvg-convert` from librsvg).
It crops the adaptive layers to their central 72 × 72 viewport, matching Android's visible
artwork while retaining a full-bleed square background. The result is a 1024 × 1024 RGB PNG
with no alpha channel in `AppIcon.appiconset`, plus `design/AndroidAppIcon.svg` for scalable
source artwork. iOS applies the rounded corner mask. No extra padding or rounded corners
are embedded in the PNG. The SVG can also be used for future layered Icon Composer assets.

```sh
cd ../SplitTheBills-IOS
python3 scripts/sync_android_icon.py
```

The same command also exports the store listing icons:

| Store | File | Export |
| --- | --- | --- |
| Google Play | Android `store-assets/google-play-icon-512.png` | 512 × 512, 32-bit sRGB PNG, fully opaque alpha, below 1024 KB |
| App Store | iOS `store-assets/app-store-icon-1024.png` | 1024 × 1024, sRGB PNG, no alpha channel |

Both use the same artwork with full square backgrounds and no baked corner mask or shadow.
See [Google Play's listing icon specifications](https://developer.android.com/distribute/google-play/resources/icon-design-specifications)
and [Apple's icon specifications](https://developer.apple.com/design/human-interface-guidelines/app-icons#Specifications).

Both resource compilations and small-size/mask previews are part of verification. Follow
[Android's adaptive icon requirements](https://developer.android.com/develop/ui/compose/system/icon_design_adaptive)
and [Apple's app icon guidance](https://developer.apple.com/design/human-interface-guidelines/app-icons)
when changing the artwork or appearance variants.
