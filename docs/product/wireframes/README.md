# Wireframes and tokens sheet

`tokens-sheet.png` is a rendered preview only. `design/tokens.json` is the source of truth for every token value;
if the two differ, the JSON wins and the PNG is stale.

Re-render it (lossless, truecolour, no palette quantisation; the file must stay at or below 1 MB, `scripts/guards.sh` check 5):

1. Serve the repository root: `python3 -m http.server 8765`. The page loads Roboto and Material Symbols from Google Fonts, so the browser needs network access to fonts.googleapis.com and fonts.gstatic.com; without it the render will not match.
2. Open `http://localhost:8765/docs/product/wireframes/wireframes.html?screen=tokens` in Chromium with a viewport
   1180 CSS px wide, device scale factor 1, and take a full-page screenshot as PNG (Playwright:
   `chromium.launch()`, `newPage({ viewport: { width: 1180, height: 800 }, deviceScaleFactor: 1 })`,
   `screenshot({ path: 'docs/product/wireframes/tokens-sheet.png', fullPage: true })`).
3. Optional: lossless recompression only (maximum zlib level); never reduce colours.

The per-screen PNGs (`01-...` to `127-...`) come from the same page with `?screen=05&theme=dark` and similar, 816 CSS px
wide at device scale factor 2. 46 to 52 are for M3 (owner-approved 2026-12-24, 8029096135).
54 to 56 are the partial-read notice (M2-269); 56 is drawn at 200 % font scale.
57 to 71 (the log of changes, for M3) are owner-approved (2026-12-25, M3-O9, 8060436741); 58, 59, 62, 69 and 70 are drawn taller than a phone (`tall`), 70 at 200 % font scale.
72 to 86 (My order, M2-270.1) are owner-approved (M2-O5, 8062555976); 82 to 84 (Undo of a move) are for M3, and 85 and 86 are drawn at 200 % font scale.
87 to 114 (packing lists and trips, M4-03) are for M4 (owner-approved 2026-12-25, M4-O2, 8073670572); 110 to 112 are drawn at 200 % font scale, 111 and 112 taller than a phone (`tall`).
115 to 127 (the icon for changes waiting to be sent, and the Offline bar that moves no row, M2-412, issue #1942) are owner-approved (M2-O11, 8247124975 on #1841), but for choice B (120) and the arrow of 127, which were not chosen; 06, 33, 50, 66, 81, 100 and 101 still draw the Offline bar at the top, where it was before (on the open list, Lists, Archived lists and the log of changes it lies at the bottom, 119 and 121), and 06 draws it with waiting changes, which online the sign says now (115); 122 to 124 are drawn at 200 % font scale.
