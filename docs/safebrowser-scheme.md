# The safebrowser:// scheme

Error pages and the reader page are HTML the app writes itself. Their buttons are links of the form

```
safebrowser://<action>?token=<token>&url=<address>
```

No WebView can load these. The app catches them in `shouldOverrideUrlLoading`, before the check that blocks
links to other apps, and does the action itself. `AppAction` builds and parses them
(`app/src/main/java/com/safebrowser/AppAction.java`).

## Actions

| action        | what the app does                                                               | used on                          |
|---------------|---------------------------------------------------------------------------------|----------------------------------|
| `retry`       | loads `url` again                                                               | most error pages, a held tab     |
| `cache`       | loads `url` with `LOAD_CACHE_ELSE_NETWORK`, so a stale copy is fine             | no internet, timeout             |
| `https`       | loads `url`, which is the `https://` form of an `http://` page the app refused  | cleartext page                   |
| `back`        | goes back in the tab; with nothing to go back to, closes the tab                | certificate errors, blocked page |
| `unblock`     | takes the block-list entry that matches `url`'s host off the list, then loads `url` | blocked page                 |
| `close`       | closes the tab                                                                  | held tab                         |
| `reader-exit` | leaves reader mode and shows `url`, the page the article came from              | reader page header               |

`url` is always http or https. `AppAction.url()` leaves it out for anything else, and `AppAction.parse()`
returns null for a link that has another kind of address, an unknown action, a key given twice or a broken
`%` escape. Actions that need no address (`back`, `close`) may have none.

## The token

Any web page can link to `safebrowser://unblock?url=https://ads.example/`, so the scheme alone proves
nothing. Every page the app writes gets a fresh token from `AppAction.newToken()` (24 random URL-safe
characters). The app keeps it beside the tab that shows the page and puts it in every button. When a
`safebrowser://` link arrives, the app parses it and calls `hasToken(tokenOfThatTab)`. If the token does not
match, or the tab no longer shows an app page, the link is dropped without a message.

The token can't leak to web pages: app pages run no scripts (their Content-Security-Policy is
`default-src 'none'`), and the scripts the app injects never read it.

## Loading an app page

- Error pages: `loadDataWithBaseURL(null, html, "text/html", "utf-8", failingUrl)`. With a null base the page
  gets about:blank as its base instead of the failing site, so no page of that site can reach into it, and
  the history entry uses the failing address. Check on the phone what the address bar and pull-to-refresh do
  with such an entry before relying on them.
- Reader page: `loadDataWithBaseURL(pageUrl, html, "text/html", "utf-8", pageUrl)`. With the article's own
  address as base, images from sites that check the referring page still load. The page still runs nothing:
  its policy has `script-src 'none'`, and `HtmlSanitizer` has removed scripts, handlers and `javascript:`
  links from the article.
- Both pages need a new nonce from `Html.newNonce()` each time they are built. It lets the page's own style
  block through the policy and nothing else.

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
