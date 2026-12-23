# How Safe Browser is put together

The app is one activity, `MainActivity`, and a set of parts. Each part is a `final class` in
`com.safebrowser` that keeps the activity as `act` and reaches the other parts through it (`act.tabs`,
`act.guard`, `act.blocker`). The activity makes every part as a field; a constructor only stores `act`,
and the work starts in `onCreate`.

`MainActivity` holds what every part shares: the prefs, the tab on screen (`cur`) and its WebView (`web`),
the main views, the page scripts and the main-thread `Handler ui`. It also keeps Android's callbacks
(`onCreate` through `onDestroy`, `onTrimMemory`, `onSaveInstanceState`, `onActivityResult`,
`onCreateContextMenu`, `dispatchTouchEvent`, `onUserLeaveHint`, `onPictureInPictureModeChanged`), because
Android calls them on the activity. Back goes to `back()`: Android 13 and later call it through an
`OnBackInvokedCallback` that `onCreate` registers, and older versions through `onBackPressed`. A new screen
that back should close adds its line to `back()`, in the order the screens stack. Each callback passes the work to the parts. A few small helpers stay there too: `onUi`, `toast`,
`blocked`, `hideKeyboard`, `box`, `load` and `save`.

Any part that posts delayed work posts it to `act.ui`, because `onDestroy` empties that handler.

## Parts

Tabs

- `Tab`, `Group`: one open tab and one tab group.
- `Tabs`: the switcher's list of tabs and groups, which tab each WebView belongs to, selecting, opening and
  closing tabs, and saving the list. `saveSoon` saves it a second after any change; `onPause` saves at once.
- `SavedTabs`: the saved tab list format, including the older `[url, title]` and url-only entries.
- `TabOrder`: where a tab a link opened goes (after the tab with the link and the tabs it opened before).
- `UndoClose`: the "เลิกทำ" bar after a close and the recently closed list in the switcher's menu.
  `RecentlyClosed` holds that list and its saved format.
- `TabLife`: which tabs keep a WebView. Wakes the tab on screen, puts the others to sleep, runs the queue
  of tabs loading out of sight, and rebuilds a tab after a renderer crash.
- `Switcher`: the tab grid with snapshots, the group sheet, picking tabs to group, drag to reorder, group
  or close, and tab search (`TabFilter` matches the words). `ThumbCache` keeps the snapshots.
- `GroupStrip`: the bottom bar of favicons for a tab in a group.
- `Bars`: folds the top bar and the group bar away while reading.
- `Contrast`: WCAG contrast, so a group's colour stays readable on the bars.

Loading pages

- `WebViews`: makes each tab's WebView, runs `pageDone`, and has shared WebView helpers.
- `PageClient` (`WebViewClient`) and `ChromeClient` (`WebChromeClient`): one of each per WebView. They
  pass each callback to the part that handles it.
- `Guard`: the popup and redirect guard. It loads popups and jumps to other sites out of sight, then
  blocks them, asks about them or opens them. `RedirectRules` makes the decisions in plain Java, and
  `AlwaysGo` holds the pairs of sites the user said a jump may always take. `Ask` lays out its questions.
- `ExternalLinks`: tel:, mailto:, sms:, geo:, intent: and other links into apps. They open only after a tap
  and a question. `AppLinks` sorts the schemes and reads what each link points at.
- `Fingers`: where the finger is on a page and which links are under it, which the guard reads as the
  user's pick.
- `AppPages`: the pages the app writes into a tab (Thai error pages, a held tab, the reader page) and their
  `safebrowser://` buttons (docs/safebrowser-scheme.md). `ErrorPage` and `PageRules` decide in plain Java.
- `Reader`: reader mode. `ReaderPage` and `HtmlSanitizer` build the page from Readability's result.
- `TextSizes`: the text size picked for each site. `SiteTextSize` keeps the sizes.

Blocking and hiding

- `Blocker`: request blocking (`intercept` runs on the network thread), the user's block list, the
  per-page request counts and the service-worker client. `BlockList`, `Hosts` and `PublicSuffix` do the
  host matching. It also has the switch that turns the ad lists off on one site and the "update the lists
  now" action.
- `FilterStore`: the ad lists (AdGuard DNS, EasyList Thailand, Peter Lowe's list and the built-in
  `adhosts.txt`). It downloads them at most once a week and keeps the compiled set in
  `files/filters/combined.bin`. `FilterParser` reads the list formats, `HostMatcher` matches hosts against
  sorted 64-bit hashes, `CosmeticRules` holds the lists' element-hiding rules and `FilterSet` writes and
  reads the compiled file.
- `Hider`: the ads the user hid, as CSS per site, sent in one style with the lists' rules for the site.
  `HideRules` holds the rule logic.
- `Picker`: the tap-to-hide element picker.

Screens and dialogs

- `Snackbar`: the bar at the bottom for a message that needs more time than a toast, or a button
  (`act.snack.show(text)`, or `show(text, button, action)`). Short notes stay toasts.
- `Menus`: the main menu and the long-press menu.
- `AddressBar`: the list under the address bar while the user types. `Suggest` ranks open tabs, bookmarks
  and history against the typed words in plain Java; the candidates are gathered when the bar gets focus,
  so a key press only filters what is in memory. A pick loads through `guard.appLoad`, like typed text.
- `Library`: the bookmark screen (add, edit, folders, drag to reorder), the history screen with its search
  field, and clearing data. `History` stores the history and `Bookmarks` the bookmark format.
- `Settings`: the settings screen, the search engine and the home page (see "Settings" below).
- `Backup`: export to one JSON file and import from one through the system file picker, so the app needs
  no storage permission. `BackupFile` holds the format and checks a file before anything is replaced.
- `BlockDialogs`: the "sites this page loaded" and "blocked sites" screens.
- `JsDialogs`: alert, confirm, prompt and leave-page boxes from pages.
- `FindBar`: find in page.
- `Downloads`: the question before a download starts. Web files go to DownloadManager; files a page made
  itself (blob: and data: URLs) are read from the page and saved through MediaStore. `DataUrl` and
  `FileNames` are the plain parts. `blob_keep.js` runs at document start next to `finger_start.js` and
  holds on to each Blob a page makes, so a blob URL the page has already revoked can still be read.
  Blobs made inside a cross-origin iframe can't be read; those downloads fail with a toast.
- `ImageSearch` with `CropView`: search by image with Lens or Bing.
- `Fullscreen`: fullscreen video and its search-by-frame button. A wide video turns the screen to landscape,
  and going home while it plays enters picture-in-picture. `VideoShape` reads what `video_state.js` says
  about the video.
- `SystemBars`: pads the content view clear of the status bar, the navigation bar, the display cutout and
  the keyboard, since the window reaches under them from Android 15 on, and hides the bars for fullscreen
  video. A screen added to `android.R.id.content` gets the padding too.

Updates

- `Updater`: checks GitHub Releases and starts the APK download.
- `UpdateCheck`: the manifest's `DOWNLOAD_COMPLETE` receiver. It checks the finished file and deletes it
  if it is not this app, signed with the same key, at the build the release named.

## Threads

Everything runs on the main thread except `Blocker.intercept`, `AppPages.serve` and `blockedPage`, and the
service-worker client, which run on the network thread, and the ad-list update, which `FilterStore` runs on
a thread of its own and which swaps in the new rules in one step. `AppPages` keeps its pages in a map it
locks. They touch only collections made for that: `blocker.requested` (concurrent maps),
`guard.posted` and `guard.appLoads` (synchronized weak maps), the user's list (a concurrent set) and
`tellSoon`. Anything they need to do on screen goes through `act.ui`. File work for history and
snapshots runs on `MainActivity.IO`, one job at a time, and so does reading and writing a backup file.

## Page scripts

Every script the app puts into pages is a file in `app/src/main/res/raw/*.js`. `Scripts` reads each one
once per process, drops its leading comment lines and keeps the rest as it is. CI runs `node --check` on
every file in the `check` job. `res/raw/keep.xml` stops resource shrinking from removing them, since
they are read by id at run time.

## Settings

`Settings.rows()` lists the settings screen in order: `heading(r, R.string.x)` starts a section and
`row(r, R.string.title, summary, tap)` adds a setting. `summary` gives the line under the title (what is
set now) or null, and `tap` is any `Runnable`, usually a method of the part that owns the setting that
opens its own dialog. The screen reads every summary again when it comes back into view, so a row shows
the new value as soon as that dialog closes, without the dialog knowing about the screen. To add a setting:

1. Add a `row(...)` line to the section it belongs in, or a new `heading(...)` block for a new area. A
   part with several settings can keep its own block, so changes made in parallel touch different lines.
2. If the setting is kept in prefs, add its key and a check of its value to `BackupFile.SETTINGS`, so
   backups carry it.

The search engine is a URL template with `%s` for the words (`Urls.searchUrl`). The home page is in
`Urls.HOME`, which `Settings.load` sets before the tabs are restored, so the places that open a new tab
read it without going to prefs.

## Text

All Thai text the app shows is in `res/values/strings.xml`, one section per part. A new feature adds its
strings to its own section. That keeps changes made in parallel on separate lines.

## Tests

`app/src/test` runs on the JVM with no Android: host matching and the Public Suffix List, the ad lists'
parser, matcher, compiled file and updater (against a fake server), `Urls`, `RedirectRules`, `AlwaysGo`,
`AppLinks`, `DataUrl`, `FileNames`, `Contrast`, `SavedTabs`, `RecentlyClosed`, `TabOrder`, `TabFilter`,
`History`, `HideRules`, `VideoShape`, the scripts' comment stripping, suggestion ranking (`Suggest`),
`Bookmarks`, and the backup format with its checks (`BackupFile`).
`unitTests.returnDefaultValues` is off, so a test that reaches an Android stub fails instead of getting
zeros back. Logic that should be tested belongs in one of these plain classes, not in a part that
needs `act`.
