# The safebrowser:// scheme

Error pages and the reader page are HTML the app writes itself. Their buttons are links of the form

```
safebrowser://<action>?token=<token>&url=<address>
```

No WebView can load these. `PageClient.shouldOverrideUrlLoading` catches them before the check that blocks
links to other apps and hands them to `AppPages.onLink`, which does the action. `AppAction` builds and
parses the links (`app/src/main/java/com/safebrowser/AppAction.java`). The pages' text is in
`res/values/strings.xml`, in the section for error pages and reader mode.

## Actions

| action        | what the app does                                                               | used on                          |
|---------------|---------------------------------------------------------------------------------|----------------------------------|
| `retry`       | loads `url` again; a held tab loads its saved history in a new WebView           | most error pages, a held tab     |
| `cache`       | loads `url` with `LOAD_CACHE_ELSE_NETWORK`, so a stale copy is fine             | no internet, timeout             |
| `https`       | loads `url`, which is the `https://` form of an `http://` page the app refused  | cleartext page                   |
| `back`        | goes back past the failed address; else to the tab that opened this one; else closes the tab | certificate errors, blocked page |
| `unblock`     | asks first, then takes every block-list entry that matches `url`'s host off the list and loads `url` | blocked page |
| `close`       | closes the tab                                                                  | held tab                         |
| `reader-exit` | leaves reader mode and shows `url`, the page the article came from              | reader page header               |

`url` is always http or https. `AppAction.url()` leaves it out for anything else, and `AppAction.parse()`
returns null for a link that has another kind of address, an unknown action, a key given twice or a broken
`%` escape. Actions that need no address (`back`, `close`) may have none.

## The token

Any web page can link to `safebrowser://unblock?url=https://ads.example/`, so the scheme alone proves
nothing. Every page the app writes gets a fresh token from `AppAction.newToken()` (24 random URL-safe
characters), and the app puts it in every button. `AppPages` keeps the last 8 pages it gave each WebView,
so a page further back in the tab's history still works. When a `safebrowser://` link arrives, the app
parses it and looks for a page of that WebView with that token (`hasToken`, a constant-time compare). If
there is none, or that page has no such button, the link is dropped without a message. Where the action
goes always comes from the page the app kept, never from the link's `url`.

The token can't leak to web pages: app pages run no scripts (their Content-Security-Policy is
`default-src 'none'`), and the scripts the app injects never read it.

## Loading an app page

- Error pages take the place of the failed address. From `onReceivedError` (or `onReceivedSslError`, for
  the page's own address only) the app loads that address again, and `AppPages.serve`, which runs first in
  `shouldInterceptRequest`, answers that one request with the page. Nothing goes out to the site, and the
  tab's address, history entry and pull-to-refresh stay those of the real page: a pull or a later visit
  tries the site again. If that load fails as well (a site's service worker can answer before
  `shouldInterceptRequest`), the page goes in with `loadDataWithBaseURL(failingUrl, html, "text/html",
  "utf-8", failingUrl)` instead, and back then skips the failed entry before it.
- A page on the user's block list is answered the same way when Blocker turns down the main frame: a typed
  address, a restored tab or a tapped link. A script's or an ad's jump to such a site is still stopped with
  a toast, as before.
- A held tab: `loadDataWithBaseURL` into the new, blank WebView. Its saved history stays aside, and
  `ลองใหม่` (shown as โหลดใหม่) loads it in another new WebView, since `restoreState` needs one with no
  history.
- Reader page: `loadDataWithBaseURL(pageUrl, html, "text/html", "utf-8", pageUrl)`. With the article's own
  address as base, images from sites that check the referring page still load. The page still runs nothing:
  its policy has `script-src 'none'`, and `HtmlSanitizer` has removed scripts, handlers and `javascript:`
  links from the article.
- Both pages need a new nonce from `Html.newNonce()` each time they are built. It lets the page's own style
  block through the policy and nothing else.

Both kinds of page run in the failed site's origin, which is harmless: they hold no scripts, and the app's
own injected scripts never read the token.

## Pages and their buttons

`ErrorPage` picks the page from the WebView's error. The first button is the main one.

| page                                 | from                                                     | buttons                             |
|--------------------------------------|----------------------------------------------------------|-------------------------------------|
| ไม่ได้ต่ออินเทอร์เน็ต                   | `ERR_INTERNET_DISCONNECTED`, or any network error offline | เปิดจากแคช, ลองใหม่                  |
| หาเว็บนี้ไม่เจอ                         | `ERROR_HOST_LOOKUP`, `ERR_NAME_NOT_RESOLVED`              | ลองใหม่                              |
| เว็บตอบช้าเกินไป                       | `ERROR_TIMEOUT`                                          | ลองใหม่, เปิดจากแคช                  |
| เชื่อมต่อเว็บไม่ได้                       | `ERROR_CONNECT`, `ERR_CONNECTION_REFUSED`                 | ลองใหม่                              |
| การเชื่อมต่อไม่ปลอดภัย                  | `onReceivedSslError`, `ERROR_FAILED_SSL_HANDSHAKE`         | กลับ, ลองใหม่ (never one that opens the page anyway) |
| หน้านี้ไม่ได้เข้ารหัส                     | `ERR_CLEARTEXT_NOT_PERMITTED`, or the app refusing http:// | เปิดแบบ https, กลับ                 |
| คุณบล็อกเว็บนี้ไว้                       | a page on the user's block list                          | กลับ, เลิกบล็อกเว็บนี้                 |
| หน้านี้ค้างบ่อย                          | a tab held after its renderer died twice in 10 s         | โหลดใหม่, ปิดแท็บนี้                  |
| เว็บส่งต่อวนไม่จบ                       | `ERROR_REDIRECT_LOOP`                                    | ลองใหม่                              |
| เว็บนี้อาจเป็นอันตราย                   | `ERROR_UNSAFE_RESOURCE` (Safe Browsing)                  | กลับ                                 |
| เปิดที่อยู่นี้ไม่ได้                       | `ERROR_BAD_URL`, `ERROR_UNSUPPORTED_SCHEME`              | กลับ                                 |
| เปิดหน้านี้ไม่ได้                         | anything else                                            | ลองใหม่                              |

`ERR_ABORTED` gets no page (`ErrorPage.ignorable`): the load was stopped on purpose, by the user, by the app
taking over a link, or by a download.
