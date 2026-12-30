# RSS Reader

Mobile (Android) reader for the [rss-generator](https://github.com/ibaciu6/rss-generator)
feeds. Catppuccin Mocha, Unread-first, folders/feeds with unread counts,
starred, search, mark-all-read, offline cache. Package `ro.ibaciu.reader`.

[![Add to Obtainium](https://img.shields.io/badge/Add%20to-Obtainium-blue)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/ibaciu6/rss-reader-app)

## Install

Android + Fire TV (leanback, D-pad). GitHub Releases + Obtainium only — no Play Store / F-Droid.
Add `https://github.com/ibaciu6/rss-reader-app` in Obtainium, or sideload
the APK from Releases. Updates install over previous versions (same signing
key for every release — never lose/rotate it).

## How it works

- Feed list + folders are seeded once from rss-generator's `feeds.opml`
  into the app DB, then managed in-app (add by URL, rename, move,
  reorder, delete; OPML export/re-sync in Options). Articles are
  fetched from each feed XML and cached in SQLite. Read/starred state is
  local and survives refresh (identity GUIDs).
- Long-press an article for read/star/tag/highlight/mute, swipe right to mark
  read, swipe left to star. ✓✓ marks the current view read. Swipe,
  mark-all and scroll-marking show an Undo bar (5s). Pull down to
  refresh (progress shown per feed).
- Layout drop-down beside the status line (List by default;
  Card/List/Compact/Magazine, also in ⚙ Options; thumbnails/posters,
  Play and Trailer chips on movie cards). Movie/episode articles
  show the poster, then large coloured ▶ Play/Trailer buttons under
  it and smaller coloured Magnet/IMDb/TMDb/EpGuides under those.
- ⚙ Options: grouped icon rows (View / Reading / Background /
  Library / Data); every value setting is a drop-down showing its
  current value — grouping by feed/date, unread-only, newest/oldest
  sort, opt-in scroll-marks-read, themes (Catppuccin Mocha,
  Midnight OLED, Slate, Light), article font, listen speed,
  background refresh (off/1h/3h/6h, unmetered option, notifications
  only for opted-in folders), image cache cap, widget — global and
  sticky across feeds, no tap-to-cycle. Article top buttons are
  large icon+label buttons over two rows on phones: back, star,
  open original, share, A-/A+ font size (sticky), read/unread,
  listen (text-to-speech), prev/next; Play (opens rss-player-app
  when installed)/Trailer stay coloured under the poster.
- Fire TV remote: D-pad Up/Down jumps between articles (selected card
  has a mauve ring), OK opens, Left/MENU opens nav, hold MENU for the
  virtual pointer (OK taps, BACK exits). In an article D-pad scrolls
  and Left/Right move to the previous/next article. BACK never
  exits: sidebar closed (root or article) → shows the sidebar,
  article underneath stays open; sidebar open → collapses only
  the sidebar. Pointer mode BACK exits the pointer first.
- Original implementation; UI patterns are generic reader conventions
  (drawer, unread counts, cards). No third-party code/assets/branding.

## Release process

Bump `VERSION` + `CHANGELOG.md`, merge to `main` — GitHub builds, tags
`vX.Y.Z` and publishes the APK release automatically. Tag push and manual
dispatch also work. Requires repo secret `DEBUG_KEYSTORE_BASE64` (the
signing keystore, base64; never commit it).

## Build

`bash build.sh` (aapt2/kotlinc/d8, expects `toolchain/`) or Gradle /
Android Studio with the included Gradle files. Framework-only Kotlin,
no AndroidX dependencies. Apache-2.0, see LICENSE.

## Library, rules, widget (v0.9.0)

- Tags, saved searches (💾 next to search, scoped), highlights/notes
  with share export — sidebar sections with counts.
- Keyword rules (auto-star/tag/mute/notify) applied on refresh;
  muted articles hide from Unread and can be unmuted (Undo supported).
- Home-screen widget (unread + latest, folder/unread config), image
  viewer with pinch zoom/pan + save/share, offline image-cache cap /
  clear / per-folder prefetch, and local JSON backup export/import.
