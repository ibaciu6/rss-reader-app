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

- Feed list + folders come from rss-generator's `feeds.opml`; articles are
  fetched from each feed XML and cached in SQLite. Read/starred state is
  local and survives refresh (identity GUIDs). Gist sync is planned, off.
- Long-press an article to star/unstar, swipe right to mark read,
  swipe left to star. ✓✓ marks the current view read. Pull down to
  refresh (progress shown per feed).
- ⚙ Options: Card/List/Compact layout (thumbnails/posters, Play and
  Trailer chips on movie cards), unread-only, newest/oldest sort —
  global and sticky across feeds. Article toolbar: star, share, open
  original, A-/A+ font size (sticky), prev/next, Play/Trailer.
- Fire TV remote: D-pad Up/Down jumps between articles (selected card
  has a mauve ring), OK opens, Left/MENU opens nav, hold MENU for the
  virtual pointer (OK taps, BACK exits). In an article D-pad scrolls
  and Left/Right move to the previous/next article. BACK shows the feed sidebar (from article or list);
  BACK in the sidebar closes it and an immediate second BACK exits.
  Pointer mode BACK exits the pointer first.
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
