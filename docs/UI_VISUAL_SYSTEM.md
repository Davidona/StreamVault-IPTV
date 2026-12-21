# Browse visual system

Browse UI uses `BrowseVisualStyle`, `BrowseColors`, and `BrowseShapes` from `core:ui`. The original `AppPalette` remains the source of theme identity. Classic Blue, M3 Purple, and Light keep their existing accents and theme IDs; browsing derives canvas depth, surface tones, focus color, and readable foregrounds from each palette.

The application navigation root enables this style for browsing. Settings, parental settings, and the player root retain the original theme. Live-only player chrome opts into the browse style separately. Keep the composition tree stable when switching styles so remembered navigation and focus state survive.

| Element | Treatment |
| --- | --- |
| Controls and artwork | 10 dp corners |
| Panels and navigation bar | 16 dp corners, subtle outline |
| Hero surfaces | 20 dp corners, restrained theme tint |
| Remote focus | 2 dp accent ring, 1.035 scale where scaling is appropriate |
| Media artwork | Crop to fill; themed monogram fallback |
| Solid accent actions | `browsePrimaryButtonColors()` or `contentOnColor()` |
| Metadata | Theme-derived ink tested against emphasized surfaces at 4.5:1 contrast |
| Video preview placeholders | White ink on the black video canvas in every theme |

Keep navigation order, category ordering, screen structure, card dimensions, and callbacks with their existing owners. Style changes should not move features or change focus routing.

Use `browseBackdrop()` for ambient screen backgrounds and `browsePanel()` for layered panels. Browse text and surfaces should read from `BrowseColors`; compatibility imports under `design.browse` expose the older color names. Shared widgets use `LocalBrowseVisuals` to retain their original rendering in settings and VOD controls. Avoid changing the global `AppColors` palette to restyle a single screen.

Add future theme presets through `AppTheme` and `AppPalette`. The browse system derives its styling without a separate widget implementation for each preset. Primary ink adapts to the accent luminance; translucent selection surfaces use the theme's normal text colors instead.

## Phone layouts

A phone, and a tablet held upright, get their own layouts. They use the same palettes, type scale, shapes, surfaces, badges and button hierarchy as the television; only the idiom changes. A television and a tablet on its side keep the layouts described above.

The layout is decided once per window by `AppLayout` (`core/ui/.../layout/AppLayout.kt`) and read with `currentAppLayout()`. `Tv` wins over any window size. `PhonePortrait` is a window narrower than 600 dp or taller than it is wide; `PhoneLandscape` is a wider window shorter than 480 dp; `Wide` is everything else that is not a television and keeps the television layout. A screen has a small gate in its existing file and its phone UI in a `*Phone.kt` file next to it, so the television code path does not change.

| Television | Phone | Why |
| --- | --- | --- |
| Floating pill navigation bar at the top | Bottom bar with icon and label and the same selected pill; an 80 dp rail on the start edge when the phone is on its side; the remaining destinations in a "More" sheet | Thumb reach |
| Focus ring and 1.035 scale | Pressed state: pressed colours and a 0.97 scale. Nothing takes focus under a finger; the ring returns with the first key press from a keyboard or controller | Touch has no focus but needs feedback |
| Selected item shown by focus position | A persistent state: selected container plus a check, bar or icon | Selection must survive without focus |
| Centred dialog for a menu or picker | Bottom sheet upright, end side sheet on its side, same panel gradient, 20 dp corners | Reach, no fixed widths |
| Centred dialog for a confirmation | Centred alert with 24 dp margins | Same role |
| Side panel in the player | Bottom sheet upright, end side sheet on its side | Same |
| Long-press OK | Long-press, plus a visible overflow button on the item | Discoverability |
| Menu key and colour keys | Buttons in the screen's top bar or the item's action sheet | No such keys |
| Pick up with OK, move with the D-pad | Up and down buttons on the row (and drag handles where the list supports dragging) | No arrow keys |
| Hero split beside artwork | Full-width artwork with the copy stacked below or over a scrim | Width |
| Category rail beside content | Chip row above the content, with a full category sheet | Width |
| 56 dp gutters, 32 dp section gaps | 16 dp gutters (24 dp on its side and on a tablet), 24 dp section gaps | Density |
| Player overlays on a full-screen video | Upright: video band on top with a page below (channel list, guide, episodes). On its side: full-screen video with touch controls and gestures | A phone is held upright |

Phone rules that go beyond the table:

- Every touch target is at least 48 dp. TV Material buttons and surfaces do not centre their content in extra height, so the minimum height goes on the content (`phoneCenteredButtonContent`, used by `TvButton`), not on the surface.
- Text is at least 12 sp: phone code uses `labelMedium` as its smallest style, never `labelSmall`.
- Spacing comes from `LocalAppSpacing`, which carries phone values in phone layouts.
- One filled `brand` primary per screen, sheet or dialog; secondary actions are filled `surfaceElevated`; nothing has a stroke at rest.
- Scrolling phone content goes through `FocusSafeLazyColumn`, `FocusSafeLazyRow` or `PhoneScrollColumn`, like the television lists, so it gets the edge fade and keeps a focused field in view.
- Shared phone pieces: `PhoneScaffold`, `PhoneTopBar`, `AppActionSheet`, the phone presentation of `PremiumDialog`, `AppAlertDialog` and `PinEntryDialog`, and `ReorderableColumn`.
- A setting or row that only makes sense with a remote (colour-button shortcuts, refresh-rate matching, QR pairing from a phone, the close-app button) is hidden in phone layouts, not removed.
