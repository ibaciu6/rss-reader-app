# Design decisions

Inspiration: generic mobile-reader patterns (as in Inoreader's app, supplied
by Ionut for reference only — not decompiled, no code/assets/branding copied):
drawer with folders + unread counts, Unread as home, article cards with
source/time/excerpt, full-screen article view, star, mark-all-read, search.

Choices:
- Data: rss-generator `feeds.opml` is the single source for folders/feeds;
  per-feed XML parsed natively (RSS + Atom). No server/account needed.
- State: SQLite cache keyed by item GUID (identity GUIDs keep read/starred
  stable across refresh). Gist sync later, mirroring web reader, off default.
- Stack: framework-only Kotlin like rss-player-app (no AndroidX), so the
  same build.sh / auto-release / Obtainium pipeline applies unchanged.
- Theme: Catppuccin Mocha fixed default (Ionut preference); theme picker later.
- Package `ro.ibaciu.reader`, repo `rss-reader-app`, semver VERSION+CHANGELOG.
- Roadmap: images in cards, swipe read/star, density/layout options,
  background refresh + notifications, gist sync, Watch action for movie
  items (deep-link rss-player-app), themes.
