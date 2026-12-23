# How Safe Browser is put together

The app is one activity, `MainActivity`, and a set of parts. Each part is a `final class` in
`com.safebrowser` that keeps the activity as `act` and reaches the other parts through it (`act.tabs`,
`act.guard`, `act.blocker`). The activity makes every part as a field; a constructor only stores `act`,
and the work starts in `onCreate`.

`MainActivity` holds what every part shares: the prefs, the tab on screen (`cur`) and its WebView (`web`),
the main views, the page scripts and the main-thread `Handler ui`. It also keeps Android's callbacks
(`onCreate` through `onDestroy`, `onTrimMemory`, `onSaveInstanceState`, `onBackPressed`,
`onActivityResult`, `onCreateContextMenu`, `dispatchTouchEvent`), because Android calls them on the
activity. Each callback passes the work to the parts. A few small helpers stay there too: `onUi`, `toast`,
`blocked`, `hideKeyboard`, `box`, `load` and `save`.

Any part that posts delayed work posts it to `act.ui`, because `onDestroy` empties that handler.

## Parts

Tabs

- `Tab`, `Group`: one open tab and one tab group.
- `Tabs`: the switcher's list of tabs and groups, which tab each WebView belongs to, selecting, opening and
  closing tabs, and saving the list.
- `SavedTabs`: the saved tab list format, including the older `[url, title]` and url-only entries.
- `TabLife`: which tabs keep a WebView. Wakes the tab on screen, puts the others to sleep, runs the queue
  of tabs loading out of sight, and rebuilds a tab after a renderer crash.
- `Switcher`: the tab grid with snapshots, the group sheet, picking tabs to group, and drag to reorder,
  group or close. `ThumbCache` keeps the snapshots.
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

Blocking and hiding

- `Blocker`: request blocking (`intercept` runs on the network thread), the user's block list, the
  per-page request counts and the service-worker client. `BlockList`, `Hosts` and `PublicSuffix` do the
  host matching.
- `Hider`: the ads the user hid, as CSS per site. `HideRules` holds the rule logic.
- `Picker`: the tap-to-hide element picker.

Screens and dialogs

- `Menus`: the main menu and the long-press menu.
- `Library`: bookmarks, history (`History` stores it) and clearing data.
- `BlockDialogs`: the "sites this page loaded" and "blocked sites" screens.
- `JsDialogs`: alert, confirm, prompt and leave-page boxes from pages.
- `FindBar`: find in page.
- `Downloads`: the question before a download starts. Web files go to DownloadManager; files a page made
  itself (blob: and data: URLs) are read from the page and saved through MediaStore. `DataUrl` and
  `FileNames` are the plain parts. `blob_keep.js` runs at document start next to `finger_start.js` and
  holds on to each Blob a page makes, so a blob URL the page has already revoked can still be read.
  Blobs made inside a cross-origin iframe can't be read; those downloads fail with a toast.
- `ImageSearch` with `CropView`: search by image with Lens or Bing.
- `Fullscreen`: fullscreen video and its search-by-frame button.

Updates

- `Updater`: checks GitHub Releases and starts the APK download.
- `UpdateCheck`: the manifest's `DOWNLOAD_COMPLETE` receiver. It checks the finished file and deletes it
  if it is not this app, signed with the same key, at the build the release named.

## Threads

Everything runs on the main thread except `Blocker.intercept` and the service-worker client, which run on
the network thread. They touch only collections made for that: `blocker.requested` (concurrent maps),
`guard.posted` and `guard.appLoads` (synchronized weak maps), the user's list (a concurrent set) and
`tellSoon`. Anything they need to do on screen goes through `act.ui`. File work for history and
snapshots runs on `MainActivity.IO`, one job at a time.

## Page scripts

Every script the app puts into pages is a file in `app/src/main/res/raw/*.js`. `Scripts` reads each one
once per process, drops its leading comment lines and keeps the rest as it is. CI runs `node --check` on
every file in the `check` job. `res/raw/keep.xml` stops resource shrinking from removing them, since
they are read by id at run time.

## Text

All Thai text the app shows is in `res/values/strings.xml`, one section per part. A new feature adds its
strings to its own section. That keeps changes made in parallel on separate lines.

## Tests

`app/src/test` runs on the JVM with no Android: host matching and the Public Suffix List, `Urls`,
`RedirectRules`, `AlwaysGo`, `AppLinks`, `DataUrl`, `FileNames`, `Contrast`, `SavedTabs`, `History`,
`HideRules` and the scripts' comment stripping.
`unitTests.returnDefaultValues` is off, so a test that reaches an Android stub fails instead of getting
zeros back. Logic that should be tested belongs in one of these plain classes, not in a part that
needs `act`.
