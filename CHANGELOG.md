# Changelog

## [0.9.6] - 2026-12-30
- BACK shows the feed sidebar instead of exiting: at the root
  list and in an open article, BACK opens the sidebar (the
  article underneath stays open); with the sidebar open, BACK
  collapses only the sidebar and leaves the pane underneath
  untouched. No "BACK again to exit". Image viewer, pointer
  mode and search clearing keep their BACK layer. (Fixes the
  0.9.2-0.9.5 behaviour where root BACK exited and article
  BACK closed the article.)

## [0.9.5] - 2026-12-30
- Options fixes: the Theme label no longer wraps vertically
  ("Catppuccin Mocha" was crushing it) — label and drop-down now
  share each row by bounded weights and ellipsize inside them, so
  long labels/values (Background refresh, folder names) cannot
  squeeze each other. Options stays open until Close is tapped:
  picking a value, changing theme (rebuilds and reopens Options),
  or opening an action's sub-dialog returns to Options. Close is
  now a styled "✕ Close" button in a themed footer instead of the
  stock grey dialog button bar.

## [0.9.4] - 2026-12-30
- Options redesigned: grouped sections (View / Reading /
  Background / Library / Data) with an icon per row, and every
  value setting is now a drop-down showing its current value —
  layout, group, unread only, sort, theme, article font, listen
  speed, scroll-marks-read, background refresh, unmetered only,
  image cache cap, widget folder/shows. No more tap-to-cycle;
  choices apply immediately and stay sticky/global. Actions
  (rules, feeds, OPML, backup, notify/offline folders) keep a ›
  row with a summary.
- Article top buttons redesigned: large icon+label buttons
  (64dp) wrapped over two rows of five on phones (one row on
  wide/Fire TV) instead of one crammed row of small buttons;
  Tags/Highlight/Image row enlarged to match. Coloured
  Play/Trailer buttons under the poster unchanged.

## [0.9.3] - 2026-12-30
- Same changes as 0.9.2 below (which failed to compile in CI and
  was never released): List default layout with drop-down, poster
  + coloured Play/Trailer buttons under it like Inoreader, and
  single-layer BACK. Compile fix: qualify layoutMode inside the
  Spinner block (ViewGroup.getLayoutMode shadowed the field).

## [0.9.2] - 2026-12-30
- List is now the default layout (one-time migration from the old
  Card default; afterwards the chosen layout stays sticky), with a
  layout drop-down (Card / List / Compact / Magazine) beside the
  status line and a matching chooser in Options.
- Movie/episode items look like Inoreader: poster first, then large
  coloured ▶ Play / Trailer buttons under the poster, smaller
  coloured Magnet / IMDb / TMDb / EpGuides under those, then the
  synopsis. Exactly one poster (the in-body copy is stripped).
- BACK closes exactly one layer: with the feed sidebar open it
  collapses only the sidebar (an article underneath stays open);
  in an article it closes only the article; at the root it exits.
  The "BACK again to exit" double-press is gone.

## [0.9.1] - 2026-12-24
- Fix Play/Trailer/Magnet/IMDb/TMDb/EpGuides buttons: rss-generator
  now emits them as PNGs with the label only in the img alt text, so
  extraction reads the alt (guarded by the feeds/buttons/ src).
  Native buttons and card chips return; dead PNGs no longer leak
  into the article body.

## [0.9.0] - 2026-12-22
- Tranche 3 (all, generic patterns): tags (article toolbar/long-press,
  sidebar section with counts), saved searches (💾 by the search box,
  scoped to current folder/feed/tag), highlights & notes (select text
  or use excerpt, sidebar section, share export, long-press to delete).
- Local keyword rules: auto-star / auto-tag / mute (hidden from
  Unread, reversible, Undo) / notify, applied on refresh and in
  background refresh. Muted view in the sidebar.
- In-app feed management: add by URL (validated by fetch/parse),
  rename, move to folder, reorder, delete. App DB is the source of
  truth (seeded once from OPML); OPML export via share and explicit
  re-sync from rss-generator OPML in Options.
- Phone home-screen widget: unread count + latest titles, folder /
  unread-only config (widget setup or Options); updates on refresh.
- Image viewer: tap hero or 🖼 Image, pinch zoom + pan, share, save
  to Pictures/RSS Reader (Android 10+).
- Offline controls: image-cache cap (16/32/64/128MB), clear cache,
  per-folder image prefetch. Backup export/import as local JSON
  (read/starred/muted/tags/searches/highlights/rules/feeds/settings)
  via share sheet / file picker. No account, no cloud.
- DB migrated to v2 in place; read/starred state preserved.

## [0.6.0] - 2026-12-22
- Tranche 2 (all): grouping by feed/date with collapsible headers;
  mark unread (long-press/article toolbar) and Undo for swipe-read,
  mark-all-read and scroll-marking; Magazine layout (hero + grid,
  2 columns phone, 3-4 Fire TV); opt-in scroll-marks-read.
- Themes: Catppuccin Mocha (default), Midnight OLED, Slate, Light.
- Listen (text-to-speech) in the article toolbar with speed option;
  media Play/Pause toggles it on Fire TV, BACK stops it.
- Background refresh off/1h/3h/6h with unmetered-only option and
  quiet notifications only for folders opted in (Options).
- Play opens rss-player-app when installed, browser fallback.
- All settings global/sticky across feeds.

## [0.4.2] - 2026-12-22
- Article toolbar fits the screen: compact weighted icon actions
  (back/star/original/share/A-/A+/prev/next), no cut-off buttons;
  Play/Trailer and Magnet/IMDb/TMDb/EpGuides as native button rows.
- Generated Play/Trailer/IMDb/TMDb/EpGuides/Magnet anchors stripped
  from the article body (no duplicate concatenated links).
- Hero/body images hidden/collapsed until loaded (no empty blocks).
- BACK intercept shows the feed sidebar from article/list; BACK in
  the sidebar closes it, an immediate second BACK exits.

## [0.4.1] - 2026-12-22
- Fix broken card layout: weighted text column inside vertical cards
  inflated items to full screen (title/meta below the fold); card image
  height bounded, title/meta capped. Compact fixed-height toolbar with
  48dp icon buttons and ellipsised title.

## [0.4.0] - 2026-12-22
- Tranche 1 reader features: card thumbnails/posters with Play/Trailer
  chips on movie cards; swipe right = mark read, left = star (D-pad
  equivalents kept); Card/List/Compact layout, unread-only and
  newest/oldest sort in Options, all global/sticky; article toolbar
  star/share/open original/A-/A+ font (sticky)/prev/next plus
  Play/Trailer buttons; pull-to-refresh with per-feed progress and
  empty/error states.

## [0.3.2] - 2026-12-22
- Build fix: include ImageLoader.kt in build.sh sources.

## [0.3.1] - 2026-12-22
- Article images now load (Fire TV + phone): Html.ImageGetter with
  async download, memory cache, downsampling, placeholder, hero image,
  relative/protocol-relative URL resolution, cleartext feed images.

## [0.3.0] - 2026-12-21
- Fire TV D-pad selection fixed: the selected article card itself is
  highlighted (mauve ring) and D-pad Up/Down jumps item to item
  (Page/FF/RW jump 10, OK/Right opens, Left opens nav, Up from the
  first item reaches the top bar). Selection survives refresh/render.
- BACK intercept like rss-player-app: remote keys are handled in
  dispatchKeyEvent before the focused view, layered pointer > nav >
  article > search > top bar > exit, so BACK never gets swallowed
  by the search field or article links.
- Virtual pointer like rss-player-app: hold MENU (or nav/top-bar
  Pointer) for a D-pad cursor, OK taps, BACK/MENU exits, edge-scroll.
- Article: D-pad scrolls, Left/Right previous/next article, OK opens
  original, STAR stars (also stars the selected list item).

## [0.2.0] - 2026-12-21
- Fire TV / Android TV: leanback launcher + banner, touchscreen not
  required, D-pad focus highlight (mauve ring), MENU toggles nav,
  D-pad scrolls article, Play/Pause refreshes list.
- Obtainium config updated for Android + Fire TV.

## [0.1.0] - 2026-12-20
- Initial scaffold: OPML folders/feeds, RSS/Atom parsing, SQLite cache,
  Unread default, All/Starred/folder/feed views, search, mark-all-read,
  article view, long-press star, Catppuccin Mocha.
- Obtainium/GitHub Releases distribution, auto-release on VERSION bump.
