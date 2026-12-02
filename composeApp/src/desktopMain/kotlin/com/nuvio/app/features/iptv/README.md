# IPTV / Live TV

The desktop Live TV section lives here. TV (`nuvio-hotfix-beta4`) and mobile
(`nuvio-mobile`) have their own copies — do not edit those to fix desktop.

## Editing these files safely

`IptvDesktopScreen.kt` is large and holds the whole screen. **Never rewrite it with a
line-oriented PowerShell pipeline.** `Get-Content` without `-Raw` returns a line array, and
`Set-Content -NoNewline` joins it with no separator, flattening the file into one line and
destroying every `//` comment's terminator. That happened once and cost a long recovery.

Use the `edit_file` tool for changes, or if PowerShell is unavoidable:

```powershell
$path = '...\IptvDesktopScreen.kt'
$text = Get-Content $path -Raw          # -Raw is mandatory
$text = $text -replace 'old', 'new'
Set-Content $path $text -NoNewline -Encoding utf8
```

Verify afterwards: `(Get-Content $path).Count` should stay in the thousands, not 1.

## Layout

- `IptvDesktopScreen.kt` — screen entry, state, dialogs, shared UI pieces
  (`ChannelLogo`, `InfoCard`, `ProgressStrip`, `RecordStrip`, `ProgressLine`).
- `IptvLiveTab.kt` — the Live tab body: player + info panel, EPG grid, playlist rail.
- `IptvEpgGrid.kt` — shared EPG row/ruler/block rendering, used by the Live tab and the
  Guide tab so they cannot drift apart.
- `IptvEpgGeometry.kt` — timeline maths and responsive sizing (`EpgGeometry`,
  `EpgLiveLayout`). Pure, unit-tested.
- `EpgLookup.kt` — binary-search programme lookups (`programAt`, `programAfter`,
  `programBefore`).
- `IptvPlaylistRail.kt` / `IptvPlaylistRailItems.kt` — the left rail; the hierarchy and its
  ordering are a pure function so they can be tested without Compose.
- `IptvGuidePane.kt` — the separate Guide tab (full-page EPG).

## Tests

`EpgLookupTest`, `EpgGeometryTest`, `IptvPlaylistRailItemsTest` cover the pure logic; the
existing IPTV tests cover parsing, SMB and recordings. Run them with:

```
:composeApp:desktopTest --tests "com.nuvio.app.features.iptv.*"
```
