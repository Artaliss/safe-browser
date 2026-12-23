package com.safebrowser;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.text.SpannableString;
import android.util.Base64;
import android.text.style.ForegroundColorSpan;
import android.view.ContextMenu;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.SafeBrowsingResponse;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

public class MainActivity extends Activity {
    private static final String HOME = "https://www.google.com/";
    private static final String DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36";
    private static final int REQ_FILE = 1;
    private static final int REQ_IMAGE = 2;

    // Chrome tab-group colours: grey, blue, red, yellow, green, pink, purple, cyan, orange
    private static final int[] GROUP_COLORS = {0xFF5F6368, 0xFF1A73E8, 0xFFD93025, 0xFFF9AB00, 0xFF1E8E3E,
            0xFFD01884, 0xFF9334E6, 0xFF007B83, 0xFFFA903E};
    private static final String[] GROUP_COLOR_NAMES = {"เทา", "น้ำเงิน", "แดง", "เหลือง", "เขียว", "ชมพู", "ม่วง", "ฟ้า", "ส้ม"};
    private static final int BLUE = 0xFF1A73E8;

    // a random positive number that names a tab or group in the switcher's adapters and a tab's snapshot file
    static long newId() {
        return ThreadLocalRandom.current().nextLong() & Long.MAX_VALUE;
    }

    static class Group {
        final long id = newId();
        String name = "";
        int color;
        final List<Tab> tabs = new ArrayList<>();

        Group(int color) {
            this.color = color;
        }
    }

    // One open tab. A WebView costs memory in the app and in the renderer process all tabs share, even
    // with nothing loaded, so only a few tabs hold one: the tab on screen, the KEEP_LIVE tabs used before
    // it, the page that opened the tab on screen, a page that would lose typed text or a video position,
    // and tabs still loading out of sight (see restTabs). Every other tab keeps only what it needs to
    // load again when shown (see wake and sleepTab).
    static class Tab {
        long id = newId(); // kept in the saved tab list, so a restored tab finds its snapshot again
        WebView view; // null while asleep
        boolean blank; // has a WebView that hasn't loaded the tab's page yet, e.g. shown while the app was in the background
        boolean held; // blank because its renderer died twice in a row on screen; loads on a pull-down or when the user comes back to it
        String url = "", title = ""; // from the saved tab list, or as they were when it last slept
        Bundle state; // back history and scroll from WebView.saveState, kept while asleep
        Bitmap icon; // favicon as it was when it last slept, for the group strip
        long loadingUntil; // uptimeMillis; opened out of sight, it keeps its WebView until its page finishes or this passes
        long rebuiltAt; // uptimeMillis when its renderer last died on screen and it was reloaded; 0 if never
        boolean desktop; // desktop mode; every WebView the tab gets is set up for it (see applyDesktop)
        boolean asking; // restTabs asked the page whether sleep would lose anything, and the answer isn't back
        boolean idle; // the page answered that nothing would be lost, so restTabs puts the tab to sleep

        Tab(String url, String title) {
            this.url = url;
            this.title = title;
        }
    }

    // switcher order: each entry is a lone Tab or a Group of them
    private final List<Object> entries = new ArrayList<>();
    private Tab cur; // current tab
    private WebView web; // cur's WebView; select() keeps the two in step
    // the tab each live WebView belongs to; WebView callbacks only get the WebView
    private final Map<WebView, Tab> tabOf = new HashMap<>();
    private FrameLayout frame, fullscreen;
    private SwipeRefreshLayout pull;
    private EditText bar, findText;
    private TextView findCount;
    private View findBar;
    private Button tabCount;
    private View switcher, groupSelected, groupOverlay, groupBar, removeZone, groupDot;
    private TextView switcherTitle;
    private EditText groupName;
    private RecyclerView tabGrid, groupGrid;
    private LinearLayout groupStrip;
    private Group openGroup; // group whose sheet is showing
    private boolean selecting;
    private final List<Object> selected = new ArrayList<>();
    private ThumbCache thumbs; // switcher snapshots (see snapshot)
    private ProgressBar progress;
    private SharedPreferences prefs;
    // the open tabs live in a prefs file of their own, so saving them doesn't rewrite bookmarks and the rest
    private SharedPreferences tabPrefs;
    private String savedTabs; // the tab list as last written, so an unchanged list isn't written again
    private int savedTab = -1;
    private History history; // see history()
    // file work for snapshots and history, one job at a time in order, at background priority so it never
    // competes with scrolling; shared by every activity instance
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    }, "io"));
    private boolean docStart; // WebView can add scripts at document start
    private String startScript, cleanScript; // see onCreate
    private boolean dark;
    private final Set<String> adHosts = new HashSet<>();
    // sites the user blocked by hand; read from the WebView network thread too
    private final Set<String> userBlocked = ConcurrentHashMap.newKeySet();
    // host -> request count for the page each WebView is showing, filled from the network thread. It stays keyed
    // by WebView: the network thread can't read tabOf, the counts belong to the page in that WebView, and a
    // popup's counts carry over when it becomes a tab.
    private final Map<WebView, Map<String, Integer>> requested = new ConcurrentHashMap<>();

    // Removes full-screen click-hijack layers (transparent links, ad iframes, empty boxes) while the page settles.
    // Only what lies under the middle and four inner corners of the screen gets looked at, since a layer that
    // big covers all five, and the look repeats after the page changes, at most every 0.8 s, for 15 s.
    private static final String UNCOVER_AUTO = "(function(){if(window.__sbUncover)return;window.__sbUncover=1;var D=document;"
            + "function cover(e,w,h){if(!/^(A|DIV|IFRAME)$/.test(e.tagName)||!D.body||!D.body.contains(e))return false;"
            + "var s=getComputedStyle(e);if(s.position!=='fixed'||(parseInt(s.zIndex)||0)<100)return false;"
            + "var r=e.getBoundingClientRect();if(r.width<w*.8||r.height<h*.8)return false;"
            + "if(e.querySelector('input,textarea,[contenteditable]')||e.contains(D.activeElement))return false;"
            + "return e.tagName!=='DIV'||(!(e.innerText||'').trim()&&!e.querySelector('video,img,canvas'));}"
            + "function k(){var w=innerWidth,h=innerHeight,P=[.5,.5,.2,.2,.8,.2,.2,.8,.8,.8];"
            + "for(var i=0;i<P.length;i+=2){var l=D.elementsFromPoint(w*P[i],h*P[i+1]);"
            + "for(var j=0;j<l.length;j++)if(cover(l[j],w,h))l[j].remove();}}"
            + "var t=0,o=new MutationObserver(function(){if(!t)t=setTimeout(function(){t=0;k();},800);});"
            + "o.observe(D.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['style','class']});"
            + "k();setTimeout(function(){o.disconnect();clearTimeout(t);},15000);})()";
    // Manual version from the menu: drops every big fixed layer and unlocks scrolling.
    // YouTube serves its video ads from the same hosts as the videos, so host blocking can't catch them:
    // jump each ad to its end (muted), press skip / close buttons, and unmute once the real video is back.
    // The check stops while the page is hidden (a tab the user left, or the app in the background).
    private static final String SKIP_YT_ADS = "(function(){if(window.__sbAd)return;window.__sbAd=1;var D=document,m=0,T=0;"
            + "function tick(){var v=D.querySelector('video'),ad=D.querySelector('.ad-showing,.ad-interrupting');"
            + "if(ad&&v){if(!v.muted){v.muted=true;m=1;}if(isFinite(v.duration))v.currentTime=v.duration;}"
            + "else if(m&&v){v.muted=false;m=0;}"
            + "D.querySelectorAll('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button,.ytp-ad-overlay-close-button')"
            + ".forEach(function(b){b.click();});}"
            + "function run(){if(D.hidden){clearInterval(T);T=0;}else if(!T)T=setInterval(tick,500);}"
            + "D.addEventListener('visibilitychange',run);run();})()";
    // Blocking a host only empties the ad; its box (often with a close button) stays. This hides anything still
    // pointing at a blocked host together with its wrapper, fast-forwards ads in other sites' video players
    // (JW, Video.js, VAST...) and presses their "skip ad" buttons. H is the app's own host list, which ships in
    // the APK anyway. The user's block list never goes into pages: window.__sbBad later adds only the hosts on it
    // that the page itself asked for (see tellBlocked). It runs once per document, at document start where
    // WebView supports that. It only works after the page changed or while a video is on it, and never while
    // the page is hidden.
    private static final String AD_CLEAN = "(function(H){var W=window,D=document;if(W.__sbClean)return;"
            + "Object.defineProperty(W,'__sbClean',{value:1});"
            // page scripts run after this and may replace these builtins, so the originals are kept here
            + "var C=Function.prototype.call,ends=C.bind(String.prototype.endsWith),cut=C.bind(String.prototype.slice),"
            + "dot=C.bind(String.prototype.indexOf),U=URL,hostOf=C.bind(Object.getOwnPropertyDescriptor(U.prototype,'hostname').get),"
            + "S=Object.create(null),G=1,T=0,dirty=1;for(var i=0;i<H.length;i++)S[H[i]]=1;"
            // a host matches itself and its subdomains; "ads.example.com." is the same host as "ads.example.com"
            + "function bad(u){if(!u)return false;var h;try{h=hostOf(new U(u,location.href));}catch(x){return false;}"
            + "while(ends(h,'.'))h=cut(h,0,-1);"
            + "for(;;){if(S[h]===1)return true;var k=dot(h,'.');if(k<0)return false;h=cut(h,k+1);}}"
            + "function area(e){var r=e.getBoundingClientRect();return r.width*r.height;}"
            + "function hide(e){var t=e,a=Math.max(area(e),1),p;"
            + "while((p=t.parentElement)&&p!==D.body&&!p.querySelector('video')&&area(p)<=Math.max(a*1.6,a+20000))t=p;"
            + "for(p=t;p&&p!==D.body;p=p.parentElement){var s=getComputedStyle(p).position;"
            + "if(s==='fixed'||s==='sticky'){if(area(p)<innerWidth*innerHeight*.4)t=p;break;}}"
            + "t.style.setProperty('display','none','important');}"
            + "var AD=/(^|[-_])(ad-?showing|ad-?playing|ad-?interrupting|flag-ads|ad-?mode|ads?-?active|linear-?ad|preroll|pre-roll|vast|ima|videoad|video-ad)([-_]|$)/i;"
            // the player element flagged as showing an ad, or null
            + "function adBox(v){for(var p=v,n=0;p&&n<6;n++,p=p.parentElement){"
            + "var t=((typeof p.className==='string'?p.className:'')+' '+(p.id||'')).split(/\\s+/);"
            + "for(var i=0;i<t.length;i++)if(t[i]&&AD.test(t[i]))return p;}return null;}"
            // no digits allowed, so countdowns like "ข้ามได้ใน 3" wait until the real button shows
            + "var SKIP=/^(กด\\s*)?(skip|skip ads?|skip video|ข้าม|ข้ามโฆษณา|close ad|ปิดโฆษณา)\\s*[›>»▶⏭\\s]*$/i,NEAR=/skip|ข้าม|close|ปิด/i;"
            // homemade players draw "skip" as a plain div or span, so those count too, but only inside the player
            // that is showing the ad, and only short text gets as far as the checks that need layout
            + "function skip(box){var l=box.querySelectorAll('[class*=skip i],[id*=skip i],button,[role=button],a,div,span');"
            + "for(var i=0;i<l.length;i++){var b=l[i];if(b.childElementCount>2||b.disabled)continue;"
            + "var c=(typeof b.className==='string'?b.className:'')+' '+b.id,"
            + "k=/skip/i.test(c)&&/(^|[-_ ])ads?([-_ ]|$)|adskip|skipad/i.test(c),x=b.textContent||'';"
            + "if(!k&&(x.length>40||!NEAR.test(x)))continue;if(b.offsetParent===null)continue;"
            + "if(k||SKIP.test((b.innerText||'').trim()))b.click();}}"
            // the player around an ad video: four levels up, or the element flagged as showing the ad if that is higher
            + "function player(v,f){var p=v;for(var n=0;n<4&&p.parentElement&&p.parentElement!==D.body;n++)p=p.parentElement;"
            + "return f&&f.contains(p)?f:p;}"
            // content videos run long; only short clips under an ad-flagged player get skipped
            + "function videos(){var vs=D.getElementsByTagName('video');for(var i=0;i<vs.length;i++){"
            + "var v=vs[i],d=v.duration,f=adBox(v);if(bad(v.currentSrc)||(f&&!(d>180))){"
            + "if(!v.__sbm){v.__sbm=1;v.muted=true;}try{v.playbackRate=16;}catch(x){}"
            + "if(isFinite(d)&&d>0&&v.currentTime<d-.5)v.currentTime=d-.1;skip(player(v,f));}"
            + "else if(v.__sbm){v.__sbm=0;v.muted=false;v.playbackRate=1;}}return vs.length;}"
            + "function sweep(){var l=D.querySelectorAll('iframe,img,embed,object,a[href]');for(var i=0;i<l.length;i++){"
            + "var e=l[i],u=e.src||e.data||e.href;if(!u||(e.__sb===u&&e.__sbg===G))continue;e.__sb=u;e.__sbg=G;if(bad(u))hide(e);}}"
            // every 0.7 s while the page is on screen and has changed since the last sweep or has a video
            + "function tick(){if(dirty){dirty=0;sweep();}if(!videos()&&!dirty){clearInterval(T);T=0;}}"
            + "function run(){if(D.hidden){clearInterval(T);T=0;}else if(!T)T=setInterval(tick,700);}"
            + "function poke(){dirty=1;run();}"
            + "new MutationObserver(poke).observe(D,{childList:true,subtree:true,attributes:true,attributeFilter:['src','href','data']});"
            + "D.addEventListener('visibilitychange',run);"
            + "Object.defineProperty(W,'__sbBad',{value:function(a){var n=0;for(var i=0;i<a.length;i++){var h=''+a[i];"
            + "if(S[h]!==1){S[h]=1;n++;}}if(n){G++;poke();}}});run();})";
    // Asked on each finger-down at the top of a page: is the page, or a box scrolling under the finger, scrolled
    // down? Sites that scroll inside a div keep getScrollY() at 0. It goes in at document start with AD_CLEAN,
    // so a touch only has to call it.
    private static final String TOP_CHECK = "(function(){var D=document;Object.defineProperty(window,'__sbTop',{value:function(x,y){"
            + "for(var e=D.elementFromPoint(x,y);e;e=e.parentElement)if(e.scrollTop>0)return false;"
            + "var s=D.scrollingElement;return !s||s.scrollTop<=0;}});})();";
    // Common ad slots, hidden on every site (each its own rule so one selector the engine rejects can't void the rest)
    private static final String[] GENERIC_HIDE = {"ins.adsbygoogle", ".adsbygoogle", "[id^=div-gpt-ad]", "[id^=google_ads_iframe]",
            "[data-ad-slot]", "[data-ad-unit]", "[data-google-query-id]", "amp-ad", "amp-embed", "[id^=taboola]", ".OUTBRAIN",
            ".ad-banner", ".banner-ad", ".ads-banner", ".adsbox", ".ad-container", ".ad_container", "[id^=ad-slot]",
            "[class^=ad-slot]", "[aria-label=Advertisement]", "[aria-label=โฆษณา]"};
    private static final String UNCOVER_ALL ="(function(){var w=innerWidth,h=innerHeight,c=0;"
            + "document.querySelectorAll('body *').forEach(function(e){var s=getComputedStyle(e);"
            + "if(s.position!=='fixed'&&s.position!=='sticky')return;var r=e.getBoundingClientRect();"
            + "if(r.width*r.height>w*h*.3){e.remove();c++;}});"
            + "document.body.style.overflow=document.documentElement.style.overflow='auto';return c;})()";
    private ValueCallback<Uri[]> fileCallback;
    private View customView, cropLayer, pickerBar;
    private final Map<Tab, Tab> openedFrom = new HashMap<>(); // tab opened by a link -> the tab with that link
    private float touchX, touchY; // last finger-down point on the page, in CSS pixels, for long-press hiding
    private boolean pullOk; // this touch started at the top of the page and of any scrolling box under the finger
    private int touchSeq;
    private AlertDialog redirectAsk;
    private final Handler ui = new Handler(Looper.getMainLooper());
    // WebViews that follow a link's hops out of sight before anything is shown (see openPopup and checkJump)
    private final Map<WebView, Pending> pending = new HashMap<>();
    // popup tabs the user has not touched yet; one that jumps to a blocked site gets closed
    private final Set<Tab> untouched = Collections.newSetFromMap(new WeakHashMap<>());
    private final Map<Tab, String> tapped = new WeakHashMap<>(); // site of the link last tapped in each tab
    private WebChromeClient.CustomViewCallback customCallback;

    private static class Pending {
        Tab opener; // null when a page still out of sight opened it
        boolean popup; // true: becomes a tab; false: checks where a tab is being sent
        final Set<String> sites = new HashSet<>(); // landing on one of these needs no question
        String landed; // last page that actually loaded
        int seq, hops;
        boolean asking;
        AlertDialog dialog;
        WebView from; // the WebView whose page started this
        Set<String> finger; // sites of the link or form under the user's finger when it started (see noteFingerTarget)
        // where the opener was when the check started; land() gives up if the user has moved on since
        String openerUrl;
        int openerIndex = -1;
    }

    // Loads the app starts itself (address bar, bookmarks, a link from another app, a tab coming back, a jump the user
    // approved) are the user's pick, so their server redirects need no question. Trust ends when a page commits, when
    // the load is blocked or turns out to be a download, or when the page sends a form (the network thread sees that).
    private final Set<WebView> appLoads = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    // what was under the finger in each tab's last touch (see noteFingerTarget)
    private final Map<Tab, Finger> fingers = new WeakHashMap<>();
    private static final long FINGER_MS = 3000; // how long after the finger lifts a tap still explains a navigation
    // the last main-frame POST each WebView sent, written from the network thread (see postedJump)
    private final Map<WebView, String> posted = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<WebView, Nav> committed = new WeakHashMap<>(); // the page each tab's WebView last showed
    // tabs land() sent to a page the hidden check had just loaded, from cache; the mode goes back once it commits
    private final Set<WebView> landing = Collections.newSetFromMap(new WeakHashMap<>());
    // JavaScript dialogs per tab: how many since its page started, and the site the user silenced
    private final Map<Tab, Integer> dialogCount = new WeakHashMap<>();
    private final Map<Tab, String> mutedSite = new WeakHashMap<>();
    private AlertDialog jsAsk;
    private static final int DIALOGS_PER_PAGE = 3;
    private static final int JS_ALERT = 0, JS_CONFIRM = 1, JS_PROMPT = 2, JS_LEAVE = 3;

    private static final class Finger {
        final Set<String> sites = new HashSet<>(); // a link's site, or the site its form button sends to
        final float x, y; // where it went down, in view pixels
        long upAt; // SystemClock.uptimeMillis() when it lifted; 0 while it is down
        boolean moved; // a drag, a second finger or a cancelled touch: no tap

        Finger(float x, float y) {
            this.x = x;
            this.y = y;
        }
    }

    private static final class Nav {
        final String site, forward; // forward: the URL one step ahead in history, if there is one
        final int index, size;

        Nav(String site, int index, int size, String forward) {
            this.site = site;
            this.index = index;
            this.size = size;
            this.forward = forward;
        }
    }

    @Override
    protected void onCreate(Bundle saved) {
        prefs = getSharedPreferences("browser", MODE_PRIVATE);
        int mode = prefs.getInt("dark", 0); // 0 = follow system, 1 = on, 2 = off
        dark = mode == 1 || (mode == 0 && (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES);
        setTheme(dark ? R.style.Dark : R.style.Light);
        super.onCreate(saved);
        setContentView(R.layout.main);
        frame = findViewById(R.id.frame);
        pull = findViewById(R.id.pull);
        // pull only when the finger went down with the page already at the very top (pullOk is set per touch)
        // a tab left blank after its renderer kept dying has no page to ask, so it can always be pulled
        pull.setOnChildScrollUpCallback((p, child) -> web == null || (!cur.blank && (web.getScrollY() > 0 || !pullOk)));
        pull.setOnRefreshListener(() -> {
            if (cur.blank) fill(cur); // the user asked to try again
            else web.reload();
        });
        fullscreen = findViewById(R.id.fullscreen);
        bar = findViewById(R.id.bar);
        progress = findViewById(R.id.progress);
        tabCount = findViewById(R.id.tabs);
        findBar = findViewById(R.id.findbar);
        findText = findViewById(R.id.findtext);
        findCount = findViewById(R.id.findcount);
        PublicSuffix.toAscii = MainActivity::uts46;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(getResources().openRawResource(R.raw.adhosts)))) {
            for (String line; (line = r.readLine()) != null; ) if (!line.trim().isEmpty() && !line.startsWith("#")) adHosts.add(PublicSuffix.normalize(line.trim()));
        } catch (IOException ignored) {
        }
        if (psl == null) {
            try (InputStream in = getResources().openRawResource(R.raw.public_suffix_list)) {
                psl = PublicSuffix.load(in);
            } catch (IOException ignored) {
            }
        }
        migrateHosts();
        JSONArray mine = load("blocklist");
        for (int i = 0; i < mine.length(); i++) userBlocked.add(mine.optString(i));
        blockInServiceWorkers(adHosts, userBlocked);
        docStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
        cleanScript = AD_CLEAN + "(" + new JSONArray(adHosts) + ")";
        startScript = cleanScript + ";" + TOP_CHECK;
        thumbs = new ThumbCache(new File(getCacheDir(), "thumbs"), 10 << 20, IO, ui);
        tabPrefs = getSharedPreferences("tabs", MODE_PRIVATE);
        if (!tabPrefs.contains("tabs") && prefs.contains("tabs")) { // older versions kept the tab list in the main prefs file
            tabPrefs.edit().putString("tabs", prefs.getString("tabs", "[]")).putInt("tab", prefs.getInt("tab", 0)).commit();
            prefs.edit().remove("tabs").remove("tab").apply();
        }

        bar.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_GO || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                appLoad(web, toUrl(bar.getText().toString()));
                hideKeyboard(bar);
                web.requestFocus();
                return true;
            }
            return false;
        });
        tabCount.setOnClickListener(v -> showTabs());
        int ink = tabCount.getCurrentTextColor();
        tabCount.setBackground(new InsetDrawable(box(0, ink, 2, 5), Math.round(12 * getResources().getDisplayMetrics().density)));
        setupTabViews();
        findViewById(R.id.menu).setOnClickListener(this::showMenu);
        findText.setOnEditorActionListener((v, id, ev) -> {
            web.findAllAsync(findText.getText().toString());
            hideKeyboard(findText);
            return true;
        });
        findViewById(R.id.findprev).setOnClickListener(v -> web.findNext(false));
        findViewById(R.id.findnext).setOnClickListener(v -> web.findNext(true));
        findViewById(R.id.findclose).setOnClickListener(v -> closeFind());

        restoreTabs();
        Set<Long> ids = new HashSet<>();
        for (Tab t : allTabs()) ids.add(t.id);
        thumbs.keepOnly(ids, this::refreshCards); // snapshots of tabs closed in another run go
        Bundle page = saved == null ? null : saved.getBundle("page"); // the tab on screen when Android killed the app
        if (page != null && cur.blank) cur.state = page;
        if (saved == null) handleIntent(getIntent()); // recreate() would reopen the same link
        if (System.currentTimeMillis() - prefs.getLong("lastUpdateCheck", 0) > 6 * 3600_000L) checkUpdate(false);
        // an update download that finished while the app was closed still gets looked over
        long update = prefs.getLong("updateId", -1);
        if (update >= 0) UpdateCheck.finished(getApplicationContext(), update);
    }

    // ---- self-update from GitHub Releases ----

    private static final String RELEASES = "https://api.github.com/repos/Artaliss/safe-browser/releases/latest";
    private static final String DOWNLOAD_PREFIX = "https://github.com/Artaliss/safe-browser/releases/download/";
    private static final String UPDATE_APK = "SafeBrowser.apk"; // the release file build.yml uploads

    private long installedVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode();
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    private void checkUpdate(boolean manual) {
        // a debug build is a change being tried out; the release would install over it
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            if (manual) toast("บิลด์ทดสอบไม่เช็กอัปเดต");
            return;
        }
        prefs.edit().putLong("lastUpdateCheck", System.currentTimeMillis()).apply();
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASES).openConnection();
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setConnectTimeout(10000);
                c.setReadTimeout(10000);
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
                    for (String line; (line = r.readLine()) != null; ) sb.append(line);
                }
                JSONObject rel = new JSONObject(sb.toString());
                long latest = Long.parseLong(rel.getString("tag_name").substring(1));
                JSONArray assets = rel.getJSONArray("assets");
                String found = null;
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    if (UPDATE_APK.equals(a.optString("name"))) found = a.getString("browser_download_url");
                }
                if (found == null) throw new IOException("รีลีสล่าสุดไม่มีไฟล์ " + UPDATE_APK);
                String apk = found;
                String notes = rel.optString("body");
                onUi(() -> {
                    if (latest > installedVersion() && apk.startsWith(DOWNLOAD_PREFIX)) offerUpdate(latest, apk, notes);
                    else if (manual) toast("เป็นเวอร์ชันล่าสุดแล้ว (build " + installedVersion() + ")");
                });
            } catch (IOException | JSONException | RuntimeException e) {
                if (manual) onUi(() -> toast("เช็กอัปเดตไม่ได้: " + e.getMessage()));
            }
        }).start();
    }

    private void offerUpdate(long build, String apk, String notes) {
        new AlertDialog.Builder(this)
                .setTitle("มีเวอร์ชันใหม่ (build " + build + ")")
                .setMessage(notes.isEmpty() ? "อัปเดตเลยไหม" : notes)
                .setPositiveButton("อัปเดต", (d, w) -> downloadUpdate(build, apk))
                .setNegativeButton("ไว้ทีหลัง", null)
                .show();
    }

    // The app never installs APKs itself (that looks like a dropper to Play Protect); the system installer
    // opens when the user taps the finished download, and it only accepts an APK signed with this app's key.
    // The file goes to the app's own folder, where other apps can't swap it, and UpdateCheck looks it over the
    // moment it lands.
    private void downloadUpdate(long build, String apk) {
        long id = ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(new DownloadManager.Request(Uri.parse(apk))
                .setTitle("Safe Browser update")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "SafeBrowser-" + build + ".apk"));
        prefs.edit().putLong("updateId", id).putLong("updateBuild", build).apply();
        new AlertDialog.Builder(this)
                .setTitle("กำลังโหลดอัปเดต")
                .setMessage("โหลดเสร็จแล้วจะมีแจ้งเตือน แตะแจ้งเตือนนั้นเพื่อติดตั้ง ถ้าไฟล์ที่ได้ไม่ใช่อัปเดตของแอปนี้ แอปจะลบทิ้งให้")
                .setPositiveButton("ตกลง", null)
                .show();
    }

    // Looks over the update download as soon as it finishes: it must be this app, the build the release named,
    // signed with the same key as the copy installed now. Anything else is deleted before anyone opens it. The
    // manifest declares it, so Android starts the app to run it even if the app was closed during the download.
    // The broadcast comes from the downloads provider, another app, so the receiver is exported; a fake one from
    // some other app only makes it look at the download again.
    public static class UpdateCheck extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent intent) {
            if (DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction()))
                finished(c.getApplicationContext(), intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1));
        }

        // true once the update download is over and dealt with; false while it runs, or for anyone else's download
        static boolean finished(Context app, long id) {
            SharedPreferences prefs = app.getSharedPreferences("browser", Context.MODE_PRIVATE);
            if (id < 0 || id != prefs.getLong("updateId", -1)) return false;
            DownloadManager dm = (DownloadManager) app.getSystemService(Context.DOWNLOAD_SERVICE);
            int status;
            String local;
            try (Cursor q = dm.query(new DownloadManager.Query().setFilterById(id))) {
                if (q == null || !q.moveToFirst()) { // cancelled by the user
                    prefs.edit().remove("updateId").apply();
                    return true;
                }
                status = q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                local = q.getString(q.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI));
            }
            if (status != DownloadManager.STATUS_SUCCESSFUL && status != DownloadManager.STATUS_FAILED) return false;
            prefs.edit().remove("updateId").apply();
            if (status == DownloadManager.STATUS_FAILED) return true;
            String problem = problem(app, local == null ? null : Uri.parse(local).getPath(), prefs.getLong("updateBuild", 0));
            if (problem != null) {
                dm.remove(id); // takes the file and its notification away
                Toast.makeText(app, "ไฟล์อัปเดตไม่ถูกต้อง เลยลบทิ้งแล้ว: " + problem, Toast.LENGTH_LONG).show();
            }
            return true;
        }

        // null when the file passes
        static String problem(Context app, String path, long build) {
            PackageManager pm = app.getPackageManager();
            PackageInfo apk = path == null ? null : pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES);
            if (apk == null) return "เปิดเป็นแอปไม่ได้";
            if (!app.getPackageName().equals(apk.packageName)) return "เป็นแอปอื่น (" + apk.packageName + ")";
            if (apk.getLongVersionCode() != build) return "เป็น build " + apk.getLongVersionCode() + " ไม่ใช่ build " + build;
            Set<String> mine;
            try {
                mine = signers(pm.getPackageInfo(app.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES));
            } catch (PackageManager.NameNotFoundException e) {
                return "อ่านลายเซ็นของแอปที่ติดตั้งอยู่ไม่ได้";
            }
            Set<String> theirs = signers(apk);
            if (mine.isEmpty() || theirs.isEmpty()) return "อ่านลายเซ็นไม่ได้";
            if (!mine.equals(theirs)) return "เซ็นด้วยกุญแจคนละดอกกับแอปที่ติดตั้งอยู่";
            return null;
        }

        // SHA-256 of each certificate the package's contents are signed with now
        static Set<String> signers(PackageInfo info) {
            Set<String> out = new HashSet<>();
            if (info == null || info.signingInfo == null) return out;
            for (android.content.pm.Signature s : info.signingInfo.getApkContentsSigners()) {
                try {
                    StringBuilder hex = new StringBuilder();
                    for (byte b : java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))
                        hex.append(String.format("%02x", b));
                    out.add(hex.toString());
                } catch (java.security.NoSuchAlgorithmException ignored) {
                }
            }
            return out;
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    // links opened from other apps (when chosen as the default browser)
    private void handleIntent(Intent intent) {
        // http and https only: another app could hand over javascript:, file: or intent: links too
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null && isWeb(intent.getData()))
            newTab(intent.getData().toString());
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (web == null) return;
        web.resumeTimers(); // onStop paused JavaScript timers in every WebView of the app, not just this one
        web.onResume();
    }

    @Override
    protected void onResume() {
        super.onResume();
        inBackground = false;
        if (cur != null) wake(cur); // blank if it was just restored, or its renderer died while the app was away
        restSoon(); // tabs that were due to sleep while the app was away
    }

    @Override
    protected void onPause() {
        super.onPause();
        inBackground = true;
        saveTabs();
        if (history != null) history.flush();
        thumbs.flush(); // so the cards still have pictures if Android ends the app in the background
    }

    // Writes the open tabs, unless they are exactly what was written last time.
    private void saveTabs() {
        JSONArray out = new JSONArray();
        try {
            for (Object e : entries) {
                if (!(e instanceof Group)) {
                    out.put(savedTab((Tab) e));
                    continue;
                }
                Group g = (Group) e;
                JSONArray urls = new JSONArray();
                for (Tab t : g.tabs) urls.put(savedTab(t));
                out.put(new JSONObject().put("n", g.name).put("c", g.color).put("u", urls));
            }
        } catch (JSONException ignored) {
        }
        String tabs = out.toString();
        int at = allTabs().indexOf(cur);
        if (tabs.equals(savedTabs) && at == savedTab) return;
        tabPrefs.edit().putString("tabs", tabs).putInt("tab", at).apply();
        savedTabs = tabs;
        savedTab = at;
    }

    // Out of sight the app keeps the tab on screen loaded but paused, so a quick look at a chat app doesn't
    // reload it, and the page that opened it, which a sign-in popup may still report back to. Every other tab
    // sleeps, popups still loading out of sight are dropped, and JavaScript timers stop until onStart.
    @Override
    protected void onStop() {
        super.onStop();
        if (web != null) {
            web.onPause();
            web.pauseTimers(); // for every WebView in the app
        }
        for (Map.Entry<WebView, Pending> e : new ArrayList<>(pending.entrySet())) if (e.getValue().popup) discard(e.getKey());
        sleepOtherTabs();
    }

    // Busy pages and the KEEP_LIVE tabs used last give their memory back too; the tab on screen stays.
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        sleepOtherTabs();
        // leaving the screen alone is no shortage; the switcher reads snapshots back from disk when it needs them
        if (level != TRIM_MEMORY_UI_HIDDEN) trimThumbnails();
    }

    // The manifest keeps this Activity through dark mode, font size, display size and language changes, so open
    // pages survive them. The theme is chosen in onCreate, though, so a dark mode that follows the system starts over.
    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        boolean night = (c.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (prefs.getInt("dark", 0) == 0 && night != dark) recreate();
    }

    // After recreate() a new Activity builds WebViews of its own. This one's must go now: left alone they keep
    // loading pages, and their callbacks and timers would reach views and dialogs that no longer exist.
    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null); // settle and cap checks, restTabs, closing untouched popups
        if (redirectAsk != null && redirectAsk.isShowing()) redirectAsk.dismiss();
        exitFullscreen();
        for (Tab t : allTabs()) dropView(t);
        // hidden popups and jump checks, plus any WebView discard() queued for destroying on the handler emptied above
        Set<WebView> left = new HashSet<>(pending.keySet());
        ViewGroup content = findViewById(android.R.id.content);
        for (int i = 0; i < content.getChildCount(); i++) if (content.getChildAt(i) instanceof WebView) left.add((WebView) content.getChildAt(i));
        for (Pending p : pending.values()) if (p.dialog != null && p.dialog.isShowing()) p.dialog.dismiss();
        pending.clear();
        for (WebView v : left) {
            if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
            v.destroy();
        }
        requested.clear();
        super.onDestroy();
    }

    // For work handed back from another thread. A dialog shown after this Activity is gone (recreate() for
    // dark mode, say) would crash the app, so the work is dropped then.
    private void onUi(Runnable r) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) r.run();
        });
    }

    // Android can kill the app while it sits in the background. Keeping the history of the tab on screen
    // lets the return trip restore that page from cache instead of fetching it again.
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (cur == null) return;
        Bundle page = cur.blank ? cur.state : null; // set when it hasn't loaded since it was restored or rebuilt
        if (page == null) {
            page = new Bundle();
            if (web.saveState(page) == null) return;
        }
        // a long history could push the bundle past Binder's 1 MB limit, and that crashes the app on its way out
        android.os.Parcel p = android.os.Parcel.obtain();
        p.writeBundle(page);
        if (p.dataSize() < 100_000) out.putBundle("page", page);
        p.recycle();
    }

    // ---- tabs & tab groups ----

    private List<Tab> allTabs() {
        List<Tab> out = new ArrayList<>();
        for (Object e : entries) out.addAll(tabsOf(e));
        return out;
    }

    private static List<Tab> tabsOf(Object entry) {
        return entry instanceof Group ? ((Group) entry).tabs : Collections.singletonList((Tab) entry);
    }

    private Group groupOf(Tab t) {
        for (Object e : entries) if (e instanceof Group && ((Group) e).tabs.contains(t)) return (Group) e;
        return null;
    }

    // the tab's WebView holds its page, so the WebView knows its url and title better than the Tab does
    private static boolean live(Tab t) {
        return t.view != null && !t.blank;
    }

    // "" when the page has no title (yet)
    private static String pageTitle(Tab t) {
        String title = live(t) ? t.view.getTitle() : t.title;
        return title == null ? "" : title;
    }

    private String titleOf(Tab t) {
        String title = pageTitle(t);
        return title.isEmpty() ? urlOf(t) : title;
    }

    private String urlOf(Tab t) {
        String url = live(t) ? t.view.getUrl() : null;
        if (url == null) url = t.url; // a new tab knows where it is going before its first page starts
        return url == null || url.isEmpty() ? HOME : url;
    }

    // a tab as the saved tab list keeps it: [url, title, id], with true after them for desktop mode. A data: URL
    // can run to megabytes, so url and title are capped.
    private JSONArray savedTab(Tab t) {
        JSONArray a = new JSONArray().put(cap(urlOf(t), 8192)).put(cap(pageTitle(t), History.MAX_TEXT)).put(Long.toString(t.id, 36));
        return t.desktop ? a.put(true) : a;
    }

    static String cap(String s, int max) {
        if (s.length() <= max) return s;
        if (Character.isHighSurrogate(s.charAt(max - 1))) max--;
        return s.substring(0, max);
    }

    private static String groupTitle(Group g) {
        return g.name.isEmpty() ? g.tabs.size() + " แท็บ" : g.name;
    }

    // first colour no open group uses yet, like Chrome
    private int nextColor() {
        List<Integer> used = new ArrayList<>();
        for (Object e : entries) if (e instanceof Group) used.add(((Group) e).color);
        for (int c : GROUP_COLORS) if (!used.contains(c)) return c;
        return GROUP_COLORS[used.size() % GROUP_COLORS.length];
    }

    // until onResume a tab that should wake waits, so a renderer Android just killed isn't refilled in the background
    private boolean inBackground = true;
    // Besides the tab on screen, the KEEP_LIVE tabs used last stay loaded (paused), so flipping between a few
    // tabs, or closing a link's tab to get back to the one that opened it, doesn't reload. Other tabs go to
    // sleep and give up their WebView (see restTabs and sleepTab).
    private static final int KEEP_LIVE = 3;
    // A page past KEEP_LIVE that holds typed text or a video position stays loaded until memory runs low or the
    // app leaves the screen. Newer Android versions stop telling a foreground app that memory is low, so past
    // this many such pages the oldest one sleeps anyway.
    private static final int MAX_BUSY = 3;
    // Tabs opened out of sight load this many at a time; the rest wait asleep (see pumpLoads). Each keeps its
    // WebView until its page finishes, or until LOAD_MS has passed.
    private static final int LOADS_AT_ONCE = 2;
    private static final long LOAD_MS = 30_000;
    // a tab on screen whose renderer dies again this soon after the last such reload stays blank (see rebuildTab)
    private static final long CRASH_LOOP_MS = 10_000;
    private Tab shown; // the tab wake() last brought on screen
    private final List<Tab> recent = new ArrayList<>(); // tabs the user left, most recent first; at most KEEP_LIVE
    private final List<Tab> busy = new ArrayList<>(); // pages kept for typed text or a video position, oldest first
    private final List<Tab> loadQueue = new ArrayList<>(); // tabs opened out of sight still waiting to load, oldest first
    private final Runnable rest = this::restTabs;

    private void restoreTabs() {
        savedTabs = tabPrefs.getString("tabs", "[]");
        savedTab = tabPrefs.getInt("tab", 0);
        JSONArray open;
        try {
            open = new JSONArray(savedTabs);
        } catch (JSONException e) {
            open = new JSONArray();
        }
        for (int i = 0; i < open.length(); i++) {
            JSONObject o = open.optJSONObject(i);
            if (o == null) {
                restoreTab(open, i, null);
                continue;
            }
            Group g = new Group(o.optInt("c", GROUP_COLORS[0]));
            g.name = o.optString("n");
            entries.add(g);
            JSONArray urls = o.optJSONArray("u");
            for (int j = 0; urls != null && j < urls.length(); j++) restoreTab(urls, j, g);
            if (g.tabs.isEmpty()) entries.remove(g);
        }
        List<Tab> all = allTabs();
        if (all.isEmpty()) newTab(HOME);
        else select(all.get(Math.max(0, Math.min(savedTab, all.size() - 1))));
    }

    // A saved tab is [url, title, id], or [url, title, id, true] in desktop mode; older versions saved [url, title]
    // or only the url. A restored tab has no WebView until it is first shown, so a cold start with a hundred tabs
    // builds one WebView instead of a hundred.
    private void restoreTab(JSONArray list, int i, Group g) {
        JSONArray s = list.optJSONArray(i);
        Tab t = new Tab(s != null ? s.optString(0) : list.optString(i), s != null ? s.optString(1) : "");
        try {
            if (s != null && !s.optString(2).isEmpty()) t.id = Long.parseLong(s.optString(2), 36);
        } catch (NumberFormatException ignored) {
        }
        t.desktop = s != null && s.optBoolean(3);
        if (g != null) g.tabs.add(t);
        else entries.add(t);
    }

    private void attach(Tab t, WebView v) {
        t.view = v;
        tabOf.put(v, t);
        requested.putIfAbsent(v, new ConcurrentHashMap<>()); // a popup keeps the counts hidden() started for it
    }

    // Desktop mode belongs to the tab, so each WebView it gets (after a sleep, say) is set up the same way.
    private void applyDesktop(Tab t) {
        WebSettings s = t.view.getSettings();
        s.setUserAgentString(t.desktop ? DESKTOP_UA : null);
        s.setUseWideViewPort(t.desktop);
        s.setLoadWithOverviewMode(t.desktop);
    }

    // Destroys the tab's WebView, if it has one, and its page and memory go with it.
    private void dropView(Tab t) {
        WebView v = t.view;
        if (v == null) return;
        tabOf.remove(v);
        requested.remove(v);
        t.view = null;
        t.blank = false;
        if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
        v.destroy();
    }

    // Runs whenever a tab comes on screen; the tab shown before it pauses (see leaveTab). A tab without a
    // WebView gets one here and loads its page, unless the app is in the background or the tab is held.
    private void wake(Tab t) {
        if (t != shown) leaveTab(shown);
        shown = t;
        recent.remove(t); // back among them once the user moves on (see leaveTab)
        busy.remove(t);
        t.asking = t.idle = false; // its page is asked again, if need be, once it is off screen
        if (t.view == null) {
            attach(t, createWebView());
            if (t.desktop) applyDesktop(t);
            t.blank = true;
        }
        t.view.onResume(); // it was paused if the user left it a moment ago
        if (!inBackground && !t.held) fill(t);
    }

    // Loads a blank tab's page. Like Chrome's session restore it takes the cached copy when there is one, and
    // the back history and scroll when they were kept; onPageFinished puts the cache mode back to normal.
    private void fill(Tab t) {
        t.held = false;
        if (!t.blank) return;
        String url = urlOf(t);
        t.blank = false;
        // a tab opened out of sight that never got its turn to load holds a new link, not a page to restore
        if (!loadQueue.remove(t)) t.view.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);
        Bundle state = t.state;
        t.state = null;
        appLoads.add(t.view); // the tab's own page, so its redirects are trusted like any load of the app's
        // a bundle can restore an empty history, which loads nothing
        if (state == null || t.view.restoreState(state) == null || t.view.copyBackForwardList().getSize() == 0) t.view.loadUrl(url);
    }

    private Tab newTab(String url) {
        return newTab(url, null, true);
    }

    private Tab newTab(String url, Group group, boolean focus) {
        Tab t = new Tab(url, "");
        if (focus) attach(t, createWebView());
        if (group != null && entries.contains(group)) group.tabs.add(t);
        else entries.add(t);
        if (focus) select(t);
        else {
            // Out of sight it waits asleep for a loading slot. A burst of links opened in the background would
            // otherwise all load at once in the one renderer.
            loadQueue.add(t);
            restSoon(); // restTabs starts it once a slot is free (see pumpLoads)
            updateTabUi();
            return t;
        }
        appLoad(t.view, url);
        return t;
    }

    private void select(Tab t) {
        if (t != cur) { // fullscreen video and the ad picker belong to the tab being left
            exitFullscreen();
            stopPicker();
        }
        if (cur != null && cur != t && allTabs().contains(cur)) snapshot(cur);
        // A tab a link opened closes on back only while the user moves along links and back. Picking some
        // other tab turns both into ordinary kept tabs, where back leaves the app.
        if (cur != null && cur != t && openedFrom.get(t) != cur && openedFrom.get(cur) != t) {
            openedFrom.remove(cur);
            openedFrom.remove(t);
        }
        cur = t;
        wake(t); // a sleeping tab gets its WebView here
        web = t.view;
        frame.removeAllViews();
        frame.addView(web);
        bar.clearFocus();
        bar.setText(urlOf(t));
        progress.setVisibility(View.GONE);
        pull.setRefreshing(false);
        closeFind();
        updateTabUi();
    }

    private void closeTab(Tab t) {
        closeTab(t, true);
    }

    // refresh false leaves updateTabUi to the caller, for closing many tabs at once
    private void closeTab(Tab t, boolean refresh) {
        List<Tab> order = allTabs();
        int at = order.indexOf(t);
        Group g = groupOf(t);
        int inGroup = g == null ? -1 : g.tabs.indexOf(t);
        if (g != null) {
            g.tabs.remove(t);
            if (g.tabs.isEmpty()) entries.remove(g);
        } else entries.remove(t);
        thumbs.remove(t.id);
        lensExact.remove(t);
        openedFrom.remove(t);
        openedFrom.values().removeIf(o -> o == t); // tabs it opened become kept tabs, since back can't return to it
        selected.remove(t);
        dropView(t);
        recent.remove(t);
        busy.remove(t);
        loadQueue.remove(t);
        restSoon(); // if it was loading out of sight, a queued tab can take its slot
        if (t == shown) shown = null;
        if (t == cur) {
            cur = null;
            web = null;
        }
        if (entries.isEmpty()) newTab(HOME);
        else if (cur == null) {
            // Chrome stays inside the group when it can
            if (g != null && !g.tabs.isEmpty()) select(g.tabs.get(Math.min(inGroup, g.tabs.size() - 1)));
            else {
                order = allTabs();
                select(order.get(Math.min(at, order.size() - 1)));
            }
        } else if (refresh) updateTabUi();
    }

    private void closeEntry(Object entry) {
        selected.remove(entry);
        List<Tab> gone = new ArrayList<>(tabsOf(entry));
        if (gone.contains(cur)) {
            // Land outside the entry first. Otherwise closeTab would select, and so load, each of its tabs in turn.
            List<Tab> order = allTabs();
            int first = order.indexOf(gone.get(0)), last = order.indexOf(gone.get(gone.size() - 1));
            if (last + 1 < order.size()) select(order.get(last + 1));
            else if (first > 0) select(order.get(first - 1));
            else newTab(HOME);
        }
        for (Tab t : gone) closeTab(t, false);
        updateTabUi();
    }

    private void confirmCloseAll() {
        new AlertDialog.Builder(this)
                .setTitle("ปิดแท็บทั้งหมด " + allTabs().size() + " แท็บ?")
                .setMessage("ปิดแล้วเปิดคืนไม่ได้")
                .setPositiveButton("ปิดทั้งหมด", (d, w) -> closeAllTabs())
                .setNegativeButton("ยกเลิก", null)
                .show();
    }

    private void closeAllTabs() {
        for (Tab t : allTabs()) dropView(t);
        entries.clear();
        thumbs.clear();
        selected.clear();
        openedFrom.clear();
        lensExact.clear();
        recent.clear();
        busy.clear();
        loadQueue.clear();
        cur = shown = null;
        web = null;
        newTab(HOME);
        hideSwitcher();
    }

    // All tabs share one renderer process. When Android kills it (often while the app is in the background)
    // every WebView that used it is dead, and leaving that unhandled makes WebView kill the whole app, which
    // then cold-starts. A dead tab goes to sleep instead, keeping its back history and scroll, and only the
    // tab on screen gets a fresh WebView and loads again. When that tab's renderer dies again within
    // CRASH_LOOP_MS of such a reload, reloading once more would most likely end the same way, so the tab
    // stays blank until the user pulls down or comes back to it.
    private void rebuildTab(WebView dead, boolean crashed) {
        Tab t = tabOf.get(dead);
        if (t == null || !allTabs().contains(t)) { // not a tab, or already closed
            tabOf.remove(dead);
            if (dead.getParent() != null) ((ViewGroup) dead.getParent()).removeView(dead);
            dead.destroy();
            return;
        }
        if (t != cur) {
            sleepTab(t);
            return;
        }
        exitFullscreen();
        sleepTab(t);
        long now = android.os.SystemClock.uptimeMillis();
        // a death in the background is Android reclaiming memory, not the page, so it never counts as a repeat
        boolean again = !inBackground && t.rebuiltAt != 0 && now - t.rebuiltAt < CRASH_LOOP_MS;
        t.rebuiltAt = inBackground ? 0 : now; // in the background it reloads only at onResume, maybe much later
        if (again) t.held = true;
        barsTab = null; // the reloaded page gets its bars back, as after a tab switch
        select(t);
        if (again) toast("หน้าเว็บนี้ค้างซ้ำอีก เลยหยุดโหลดไว้ ดึงหน้าลงเพื่อลองใหม่");
        else if (crashed && !t.held) toast("หน้าเว็บนี้ค้างจนปิดไป เลยโหลดให้ใหม่");
    }

    // The tab keeps its url, title, favicon and back history, and its WebView is destroyed so the page and its
    // memory go. It loads again when shown (see wake), and its switcher card keeps the last snapshot.
    private void sleepTab(Tab t) {
        WebView v = t.view;
        if (v == null) return;
        if (!t.blank) { // a blank tab still has everything it had before it got the WebView
            t.url = urlOf(t);
            t.title = pageTitle(t);
            t.icon = smallIcon(v.getFavicon());
            Bundle state = new Bundle();
            t.state = v.saveState(state) != null ? state : null; // the history lives outside the renderer, so it survives
        }
        busy.remove(t);
        t.asking = t.idle = false;
        t.loadingUntil = 0;
        dropView(t);
    }

    // The user moved off this tab: its video, sound and animations stop now, and it becomes the most recent of
    // the KEEP_LIVE tabs that stay loaded. The one it pushes out of them may sleep (see restTabs).
    private void leaveTab(Tab t) {
        if (t == null || t.view == null || !allTabs().contains(t)) return; // closed, or asleep already
        t.held = false; // coming back to it is a new try
        t.view.onPause();
        recent.remove(t);
        recent.add(0, t);
        while (recent.size() > KEEP_LIVE) recent.remove(KEEP_LIVE);
        restSoon();
    }

    // Puts every tab but the one on screen to sleep, busy pages included, when the app leaves the screen or memory
    // runs low. The page that opened the tab on screen stays, as in restTabs. Loads cut short go back in the queue.
    private void sleepOtherTabs() {
        long now = android.os.SystemClock.uptimeMillis();
        Tab opener = openedFrom.get(cur);
        List<Tab> cut = new ArrayList<>();
        for (Tab t : allTabs()) {
            if (t == cur || t == opener || t.view == null) continue;
            if (now < t.loadingUntil) cut.add(t);
            sleepTab(t);
        }
        loadQueue.addAll(0, cut);
    }

    private void restSoon() {
        ui.removeCallbacks(rest);
        ui.post(rest); // never from inside select() or a WebView callback, which may still use the tab
    }

    // Puts tabs that hold a WebView to sleep, except the one on screen and these: the KEEP_LIVE tabs used last;
    // the page that opened the tab on screen, since a sign-in or payment popup may still post back to it; a
    // tab opened out of sight until its page finishes; a tab whose jump is still followed out of sight, since
    // land() loads the result into it; and a page that would lose typed text or a video position (see
    // askBusy). Then it starts queued loads. Nothing sleeps while the app is in the background; onStop has
    // done that already, and onResume runs this again.
    private void restTabs() {
        if (inBackground) return;
        long now = android.os.SystemClock.uptimeMillis(), next = Long.MAX_VALUE;
        Tab opener = openedFrom.get(cur);
        for (Tab t : allTabs()) {
            if (t == cur || t.view == null || t == opener || recent.contains(t) || busy.contains(t)) continue;
            if (now < t.loadingUntil) next = Math.min(next, t.loadingUntil - now);
            else if (checking(t)) next = Math.min(next, 5000);
            else if (t.idle || t.blank) sleepTab(t);
            else if (!t.asking) askBusy(t);
        }
        if (pumpLoads()) next = Math.min(next, LOAD_MS);
        if (next < Long.MAX_VALUE) ui.postDelayed(rest, next);
    }

    // true when sleep would lose something: text the user changed in a field (search boxes don't count), a
    // focused editor with text in it, or a video or sound, not muted, that has started and not ended. A page
    // that fills a field from a script looks the same as typing, so such a page may be kept for nothing.
    private static final String BUSY_JS = "(function(){var f=[].some.call(document.querySelectorAll('input,textarea'),function(e){"
            + "if(e.type==='search'||e.getAttribute('role')==='combobox'"
            + "||/^(hidden|button|submit|reset|image|checkbox|radio|range|color|file)$/.test(e.type))return false;"
            + "return e.value.trim()!==''&&e.value!==e.defaultValue;});"
            + "var a=document.activeElement;if(a&&a.isContentEditable&&(a.innerText||'').trim())f=true;"
            + "return f||[].some.call(document.querySelectorAll('video,audio'),function(m){"
            + "return m.currentTime>0&&!m.ended&&!m.muted;});})()";

    // Asks the page whether sleep would lose anything. A busy page stays loaded until onStop or onTrimMemory;
    // past MAX_BUSY of them, the oldest sleeps. Scripts in iframes aren't asked, so a video in an embedded
    // player doesn't count.
    private void askBusy(Tab t) {
        WebView v = t.view;
        t.asking = true;
        v.evaluateJavascript(BUSY_JS, r -> {
            if (t.view != v || !t.asking) return; // asleep, closed or back on screen since
            t.asking = false;
            if ("true".equals(r)) {
                busy.add(t);
                if (busy.size() > MAX_BUSY) sleepTab(busy.get(0));
            } else t.idle = true;
            restSoon();
        });
    }

    // Starts queued tabs, oldest first, while fewer than LOADS_AT_ONCE tabs load out of sight. True if it started one.
    private boolean pumpLoads() {
        long now = android.os.SystemClock.uptimeMillis();
        int running = 0;
        for (Tab t : allTabs()) if (t != cur && t.view != null && now < t.loadingUntil) running++;
        boolean started = false;
        for (int i = 0; i < loadQueue.size() && running < LOADS_AT_ONCE; ) {
            Tab t = loadQueue.get(i);
            if (t == cur || t.view != null) { // has a WebView already, so fill() loads it once it is on screen
                i++;
                continue;
            }
            loadQueue.remove(i);
            attach(t, createWebView());
            if (t.desktop) applyDesktop(t);
            t.loadingUntil = now + LOAD_MS;
            t.view.loadUrl(urlOf(t));
            running++;
            started = true;
        }
        return started;
    }

    // a hidden WebView is following where this tab is being sent (see checkJump)
    private boolean checking(Tab tab) {
        for (Pending p : pending.values()) if (!p.popup && p.opener == tab) return true;
        return false;
    }

    // Groups the dragged entry with the one it was dropped on.
    private void mergeEntries(Object dragged, Object target) {
        if (dragged == target) return;
        Group g;
        if (target instanceof Group) g = (Group) target;
        else if (dragged instanceof Group) {
            // a group dropped on a lone tab keeps its name and colour and takes the tab in
            g = (Group) dragged;
            entries.remove(g);
            entries.set(entries.indexOf(target), g);
            g.tabs.add(0, (Tab) target);
            updateTabUi();
            return;
        } else {
            g = new Group(nextColor());
            g.tabs.add((Tab) target);
            entries.set(entries.indexOf(target), g);
        }
        g.tabs.addAll(tabsOf(dragged));
        entries.remove(dragged);
        updateTabUi();
    }

    private Group ensureGroup(Tab t) {
        Group g = groupOf(t);
        if (g != null) return g;
        g = new Group(nextColor());
        g.tabs.add(t);
        entries.set(entries.indexOf(t), g);
        updateTabUi();
        return g;
    }

    private void removeFromGroup(Group g, Tab t) {
        int at = entries.indexOf(g);
        if (at < 0 || !g.tabs.remove(t)) return; // the group or the tab went while a menu was open
        entries.add(at + 1, t);
        if (g.tabs.isEmpty()) entries.remove(g);
        updateTabUi();
    }

    private void ungroup(Group g) {
        int at = entries.indexOf(g);
        if (at < 0) return; // gone while its menu was open
        entries.remove(at);
        entries.addAll(at, g.tabs);
        if (openGroup == g) closeGroupSheet();
        updateTabUi();
    }

    private void groupSelected() {
        List<Tab> picked = new ArrayList<>();
        int at = entries.size();
        for (Object e : new ArrayList<>(entries)) {
            if (!selected.contains(e)) continue;
            at = Math.min(at, entries.indexOf(e));
            picked.addAll(tabsOf(e));
        }
        if (picked.size() < 2) {
            toast("เลือกอย่างน้อย 2 แท็บ");
            return;
        }
        entries.removeAll(selected);
        Group g = new Group(nextColor());
        g.tabs.addAll(picked);
        entries.add(Math.min(at, entries.size()), g);
        setSelecting(false);
        toast("จัด " + picked.size() + " แท็บเป็นกลุ่มแล้ว");
    }

    // t is the tab the menu was opened for; a popup that lands meanwhile becomes cur instead
    private void chooseGroupFor(Tab t) {
        List<Group> groups = new ArrayList<>();
        for (Object e : entries) if (e instanceof Group) groups.add((Group) e);
        CharSequence[] names = new CharSequence[groups.size() + 1];
        names[0] = "＋ กลุ่มใหม่";
        for (int i = 0; i < groups.size(); i++) names[i + 1] = dotted(groupTitle(groups.get(i)), groups.get(i).color);
        new AlertDialog.Builder(this)
                .setTitle("เพิ่มแท็บลงในกลุ่ม")
                .setItems(names, (d, i) -> {
                    if (!entries.contains(t)) return; // closed, or put in a group, since the dialog opened
                    if (i == 0) ensureGroup(t);
                    else if (entries.contains(groups.get(i - 1))) {
                        entries.remove(t);
                        groups.get(i - 1).tabs.add(t);
                        updateTabUi();
                    }
                })
                .setNegativeButton("ยกเลิก", null)
                .show();
    }

    private void chooseColor(Group g) {
        CharSequence[] names = new CharSequence[GROUP_COLORS.length];
        for (int i = 0; i < names.length; i++) names[i] = dotted(GROUP_COLOR_NAMES[i], GROUP_COLORS[i]);
        new AlertDialog.Builder(this)
                .setTitle("สีของกลุ่ม")
                .setItems(names, (d, i) -> {
                    g.color = GROUP_COLORS[i];
                    updateTabUi();
                })
                .show();
    }

    private static CharSequence dotted(String label, int color) {
        SpannableString s = new SpannableString("●  " + label);
        s.setSpan(new ForegroundColorSpan(color), 0, 1, 0);
        return s;
    }

    // ---- tab UI: switcher grid, group sheet, bottom group strip ----

    private void setupTabViews() {
        switcher = findViewById(R.id.switcher);
        switcherTitle = findViewById(R.id.switchertitle);
        groupSelected = findViewById(R.id.groupselected);
        groupOverlay = findViewById(R.id.groupoverlay);
        groupBar = findViewById(R.id.groupbar);
        groupStrip = findViewById(R.id.groupstrip);
        removeZone = findViewById(R.id.removezone);
        groupDot = findViewById(R.id.groupdot);
        groupName = findViewById(R.id.groupname);
        tabGrid = findViewById(R.id.tabgrid);
        groupGrid = findViewById(R.id.groupgrid);

        tabGrid.setLayoutManager(new GridLayoutManager(this, 2));
        tabGrid.setAdapter(new CardAdapter(entries, false));
        new ItemTouchHelper(new DragHelper(false)).attachToRecyclerView(tabGrid);
        groupGrid.setLayoutManager(new GridLayoutManager(this, 2));
        new ItemTouchHelper(new DragHelper(true)).attachToRecyclerView(groupGrid);

        findViewById(R.id.newtab).setOnClickListener(v -> {
            newTab(HOME);
            hideSwitcher();
        });
        groupSelected.setOnClickListener(v -> groupSelected());
        findViewById(R.id.switchermenu).setOnClickListener(v -> {
            PopupMenu p = new PopupMenu(this, v);
            if (selecting) add(p.getMenu(), "ยกเลิกการเลือก", () -> setSelecting(false));
            else add(p.getMenu(), "จัดกลุ่มแท็บ", () -> {
                setSelecting(true);
                toast("แตะเลือกแท็บที่จะรวมกลุ่ม แล้วกด \"จัดกลุ่ม\" ด้านบน");
            });
            add(p.getMenu(), "ปิดแท็บทั้งหมด", this::confirmCloseAll);
            p.show();
        });

        groupOverlay.setOnClickListener(v -> closeGroupSheet());
        findViewById(R.id.groupsheet).setBackground(box(dark ? 0xFF202124 : 0xFFFFFFFF, 0, 0, 16));
        groupDot.setOnClickListener(v -> chooseColor(openGroup));
        groupName.setOnEditorActionListener((v, id, ev) -> {
            openGroup.name = groupName.getText().toString().trim();
            hideKeyboard(groupName);
            updateTabUi();
            return true;
        });
        findViewById(R.id.groupnew).setOnClickListener(v -> {
            Group g = openGroup;
            closeGroupSheet();
            hideSwitcher();
            newTab(HOME, g, true);
        });
        findViewById(R.id.groupmenu).setOnClickListener(v -> {
            Group g = openGroup;
            PopupMenu p = new PopupMenu(this, v);
            add(p.getMenu(), "เปลี่ยนชื่อกลุ่ม", () -> {
                groupName.requestFocus();
                ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(groupName, 0);
            });
            add(p.getMenu(), "เปลี่ยนสี", () -> chooseColor(g));
            add(p.getMenu(), "ยกเลิกการจัดกลุ่ม", () -> ungroup(g));
            add(p.getMenu(), "ปิดกลุ่ม", () -> {
                closeGroupSheet();
                if (entries.contains(g)) closeEntry(g); // an ungrouped group still lists its old tabs
            });
            p.show();
        });

        findViewById(R.id.groupbaropen).setOnClickListener(v -> {
            showTabs();
            openGroupSheet(groupOf(cur));
        });
        findViewById(R.id.groupbarnew).setOnClickListener(v -> newTab(HOME, groupOf(cur), true));
    }

    // Chrome-style grid of tab and group cards
    private void showTabs() {
        if (cur != null) snapshot(cur); // before the switcher covers the page
        hideKeyboard(bar);
        switcher.setVisibility(View.VISIBLE);
        ((CardAdapter) tabGrid.getAdapter()).reset(); // it wasn't kept up to date while hidden
        updateTabUi();
        Group g = groupOf(cur);
        tabGrid.scrollToPosition(Math.max(0, entries.indexOf(g != null ? g : cur)));
    }

    private void hideSwitcher() {
        dropGroupSheet();
        selecting = false;
        selected.clear();
        switcher.setVisibility(View.GONE);
        updateTabUi();
    }

    private void setSelecting(boolean on) {
        selecting = on;
        selected.clear();
        updateTabUi();
    }

    private void openGroupSheet(Group g) {
        if (g == null) return;
        openGroup = g;
        groupName.setText(g.name);
        groupGrid.setAdapter(new CardAdapter(g.tabs, true));
        groupOverlay.setVisibility(View.VISIBLE);
        updateTabUi();
    }

    private void closeGroupSheet() {
        dropGroupSheet();
        updateTabUi();
    }

    private void dropGroupSheet() {
        if (openGroup != null) openGroup.name = groupName.getText().toString().trim();
        hideKeyboard(groupName);
        openGroup = null;
        groupOverlay.setVisibility(View.GONE);
    }

    // Brings every tab view (counter, switcher, group sheet, bottom strip) in line with the model. The grids
    // only change the cards that differ, and not at all while hidden (showTabs catches up).
    private void updateTabUi() {
        int total = allTabs().size();
        tabCount.setText(String.valueOf(total));
        selected.retainAll(entries);
        switcherTitle.setText(selecting ? "เลือกแล้ว " + selected.size() : "แท็บ " + total);
        groupSelected.setVisibility(selecting ? View.VISIBLE : View.GONE);
        if (openGroup != null && !entries.contains(openGroup)) dropGroupSheet();
        if (openGroup != null) {
            groupName.setHint(openGroup.tabs.size() + " แท็บ");
            groupDot.setBackground(circle(openGroup.color));
        }
        refreshCards();
        refreshStrip();
        if (cur != barsTab) showBarsFor(cur);
    }

    // updates the cards on screen whose tab or group changed, e.g. once a snapshot is ready
    private void refreshCards() {
        if (switcher.getVisibility() == View.VISIBLE && tabGrid.getAdapter() != null) ((CardAdapter) tabGrid.getAdapter()).refresh();
        if (openGroup != null && groupGrid.getAdapter() != null) ((CardAdapter) groupGrid.getAdapter()).refresh();
    }

    // the tab whose favicon just arrived or whose page finished: only its button in the strip changes
    private void refreshStripFor(WebView view) {
        Tab t = tabOf.get(view);
        int i = t == null ? -1 : stripTabs.indexOf(t);
        if (i >= 0 && i < groupStrip.getChildCount()) stripIcon((TextView) groupStrip.getChildAt(i), t);
    }

    private final List<Tab> stripTabs = new ArrayList<>(); // the tabs the strip has buttons for, in order
    private Tab stripCur; // the tab the strip last marked as current
    private int stripColor;

    // Chrome's bottom bar: one favicon per tab of the current tab's group. Its buttons are only made again
    // when the group's tabs change; otherwise only the mark on the current tab moves.
    private void refreshStrip() {
        Group g = cur == null ? null : groupOf(cur);
        groupBar.setVisibility(g == null ? View.GONE : View.VISIBLE);
        if (g == null) {
            if (!stripTabs.isEmpty()) groupStrip.removeAllViews();
            stripTabs.clear();
            return;
        }
        float d = getResources().getDisplayMetrics().density;
        if (!stripTabs.equals(g.tabs)) {
            groupStrip.removeAllViews();
            stripTabs.clear();
            stripTabs.addAll(g.tabs);
            for (Tab tab : stripTabs) {
                TextView t = new TextView(this);
                t.setGravity(Gravity.CENTER);
                int pad = Math.round(10 * d);
                t.setPadding(pad, 0, pad, 0);
                stripIcon(t, tab);
                t.setOnClickListener(v -> select(tab));
                groupStrip.addView(t, new LinearLayout.LayoutParams(Math.round(44 * d), ViewGroup.LayoutParams.MATCH_PARENT));
            }
            stripCur = null;
        }
        if (stripCur == cur && stripColor == g.color) return;
        stripCur = cur;
        stripColor = g.color;
        ((TextView) findViewById(R.id.groupbaropen)).setTextColor(g.color);
        for (int i = 0; i < stripTabs.size(); i++) {
            groupStrip.getChildAt(i).setBackground(stripTabs.get(i) != cur ? null
                    : new InsetDrawable(box(0, g.color, 2, 18), 0, Math.round(6 * d), 0, Math.round(6 * d)));
        }
    }

    private void stripIcon(TextView t, Tab tab) {
        t.setContentDescription(titleOf(tab));
        Bitmap icon = live(tab) ? tab.view.getFavicon() : tab.icon;
        if (icon != null && icon == t.getTag()) return;
        t.setTag(icon);
        if (icon != null) {
            float d = getResources().getDisplayMetrics().density;
            BitmapDrawable b = new BitmapDrawable(getResources(), icon);
            b.setBounds(0, 0, Math.round(20 * d), Math.round(20 * d));
            t.setText("");
            t.setCompoundDrawables(b, null, null, null);
        } else {
            String host = Uri.parse(urlOf(tab)).getHost();
            t.setCompoundDrawables(null, null, null, null);
            String name = host == null ? "" : host.replaceFirst("^www\\.", ""); // a host of just "www." leaves nothing
            t.setText(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase());
        }
    }

    // The strip draws favicons 20dp wide, so a sleeping tab keeps one no bigger than that; some sites send 192px icons.
    private Bitmap smallIcon(Bitmap icon) {
        int size = Math.round(20 * getResources().getDisplayMetrics().density);
        if (icon == null || (icon.getWidth() <= size && icon.getHeight() <= size)) return icon;
        return Bitmap.createScaledBitmap(icon, size, size, true);
    }

    // ---- top bar and group bar fold away while reading ----

    private static final int BARS_MS = 200;
    private View topBar;
    private Tab barsTab; // tab the bars were last set for; a different tab brings them back
    private float barsShown = 1, barsTarget = 1; // 1 = in place, 0 = folded off screen
    private boolean barsOut; // the bars' margins have given their room to the page (see moveBars)
    private ValueAnimator barsAnim;
    private int scrollRun; // pixels scrolled in one direction so far, down positive, up negative
    private long barsQuietUntil; // uptimeMillis; scroll events before this are ignored

    // Only window scrolling counts. Sites that scroll inside a div keep getScrollY() at 0, so the bars stay on those.
    private void onPageScroll(WebView w, int y, int oldY) {
        int dy = y - oldY;
        if (w != web || dy == 0 || customView != null || bar.hasFocus()) return;
        // folding resizes the page, and at its bottom WebView then pulls the scroll back up; that isn't the reader
        if (android.os.SystemClock.uptimeMillis() < barsQuietUntil) {
            scrollRun = 0;
            return;
        }
        int screen = getResources().getDisplayMetrics().heightPixels;
        // near the top means within half a screen; the gap to the one-screen fold line is wider than
        // that pull-back, so the bars can't bounce at the end of a short page
        if (y < screen / 2) {
            showBars();
            return;
        }
        if (dy < 0 && !w.canScrollVertically(1)) return; // moved up but still at the very bottom: a resize did that, not the reader
        if ((dy > 0) != (scrollRun > 0)) scrollRun = 0;
        scrollRun += dy;
        float d = getResources().getDisplayMetrics().density;
        if (scrollRun > 16 * d && y > screen) hideBars(); // about one screen down
        else if (scrollRun < -48 * d) showBars(); // a small nudge back to re-read a line keeps them folded
    }

    // A fling back to the top during the quiet spell leaves no scroll event to act on, so look once more after it.
    private void showBarsIfNearTop() {
        if (web != null && web.getScrollY() < getResources().getDisplayMetrics().heightPixels / 2) showBars();
    }

    private void showBarsFor(Tab tab) {
        barsTab = tab;
        showBars();
    }

    private void showBars() {
        moveBars(1);
    }

    private void hideBars() {
        moveBars(0);
    }

    // The bars and the page between them slide with translationY, which needs no layout. The page changes size
    // once per fold: hiding hands it the bars' room first, with everything still drawn where it was, and
    // showing takes the room back after the slide. So the WebView resizes (and the page gets a resize event)
    // once instead of on every frame, and no gap opens under the page on the way.
    private void moveBars(float to) {
        if (barsTarget == to) return;
        barsTarget = to;
        ValueAnimator old = barsAnim;
        if (to == 0 && !barsOut) setBarsOut(true);
        ValueAnimator a = barsAnim = ValueAnimator.ofFloat(barsShown, to);
        if (old != null) old.cancel();
        a.setDuration(Math.round(BARS_MS * Math.abs(to - barsShown)));
        a.addUpdateListener(x -> placeBars((float) x.getAnimatedValue()));
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator x) {
                if (a == barsAnim && to == 1 && barsOut) setBarsOut(false);
            }
        });
        a.start();
        long quiet = a.getDuration() + 150;
        barsQuietUntil = android.os.SystemClock.uptimeMillis() + quiet;
        scrollRun = 0;
        if (to == 0) frame.postDelayed(this::showBarsIfNearTop, quiet + 20);
    }

    private void placeBars(float shown) {
        barsShown = shown;
        if (topBar == null) topBar = findViewById(R.id.topbar);
        // offsets from where the layout puts each view
        float top = barsOut ? shown * topBar.getHeight() : -(1 - shown) * topBar.getHeight();
        float bottom = barsOut ? -shown * groupBarHeight() : (1 - shown) * groupBarHeight();
        topBar.setTranslationY(top);
        findBar.setTranslationY(top);
        progress.setTranslationY(top);
        pull.setTranslationY(top);
        groupBar.setTranslationY(bottom);
    }

    // Out: the bars' margins hide them and the page fills the screen; in: they take their room back.
    private void setBarsOut(boolean out) {
        barsOut = out;
        if (topBar == null) topBar = findViewById(R.id.topbar);
        setMargins(topBar, out ? -topBar.getHeight() : 0, 0);
        setMargins(groupBar, 0, out ? -groupBarHeight() : 0);
        placeBars(barsShown);
    }

    // the group bar's height is fixed in main.xml and known while it is gone, so a tab that joins a group stays folded
    private int groupBarHeight() {
        return groupBar.getLayoutParams().height > 0 ? groupBar.getLayoutParams().height : groupBar.getHeight();
    }

    private static void setMargins(View v, int top, int bottom) {
        ViewGroup.MarginLayoutParams p = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
        if (p.topMargin == top && p.bottomMargin == bottom) return;
        p.topMargin = top;
        p.bottomMargin = bottom;
        v.setLayoutParams(p);
    }

    private static final int THUMB_W = 270; // snapshot width in pixels; the height follows the card's shape

    // Copies the top of the tab's page, at the shape of a switcher card and small, from the frame already on
    // screen. PixelCopy reads what the GPU drew, where drawing the WebView again in software blocked the main
    // thread and left video black. So only a page actually on screen can be copied; a tab that hasn't loaded
    // keeps whatever snapshot it had.
    private void snapshot(Tab t) {
        WebView w = t.view;
        if (inBackground || w == null || t.blank || t.held || w.getWidth() == 0 || w.getHeight() == 0 || !w.isAttachedToWindow()) return;
        if (switcher.getVisibility() == View.VISIBLE || customView != null || cropLayer != null) return; // they cover the page
        int[] at = new int[2];
        w.getLocationInWindow(at);
        Rect src = new Rect(at[0], at[1], at[0] + w.getWidth(), at[1] + w.getHeight());
        View root = getWindow().getDecorView();
        if (!src.intersect(0, 0, root.getWidth(), root.getHeight())) return;
        float d = getResources().getDisplayMetrics().density;
        // the card's picture: half the grid less its padding (6dp), the card's margins (6dp) and padding (3dp), 200dp high
        float cardW = (getResources().getDisplayMetrics().widthPixels - 12 * d) / 2 - 18 * d;
        int h = Math.round(THUMB_W * Math.max(0.5f, Math.min(2f, 200 * d / Math.max(1, cardW))));
        if ((long) src.width() * h > (long) src.height() * THUMB_W) src.right = src.left + src.height() * THUMB_W / h;
        else src.bottom = src.top + src.width() * h / THUMB_W;
        Bitmap shot = Bitmap.createBitmap(THUMB_W, h, Bitmap.Config.ARGB_8888);
        long id = t.id;
        try {
            PixelCopy.request(getWindow(), src, shot, r -> {
                if (r != PixelCopy.SUCCESS || !allTabs().contains(t)) return;
                thumbs.put(id, shot);
                refreshCards();
            }, ui);
        } catch (IllegalArgumentException e) {
            // the window has no surface to copy from right now (Android 10 to 13 throw instead of reporting it)
        }
    }

    // For onTrimMemory: snapshots still only in memory go to disk, and memory keeps none of them.
    void trimThumbnails() {
        thumbs.trim();
    }

    // null while the tab has no snapshot in memory; one on disk is read in the background and its card updates then
    private Bitmap thumbOf(Tab t) {
        Bitmap b = thumbs.get(t.id);
        if (b == null) thumbs.load(t.id, this::refreshCards);
        return b;
    }

    // what a card without a snapshot shows, like a tab restored at startup that nobody has looked at yet
    private String siteName(Tab t) {
        String url = urlOf(t), host = Uri.parse(url).getHost();
        return host == null ? cap(url, 60) : host.replaceFirst("^www\\.", "");
    }

    private GradientDrawable box(int fill, int stroke, float strokeDp, float radiusDp) {
        float d = getResources().getDisplayMetrics().density;
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setStroke(Math.round(strokeDp * d), stroke);
        g.setCornerRadius(radiusDp * d);
        return g;
    }

    private static GradientDrawable circle(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    private void cardClicked(Object entry, boolean inSheet) {
        if (selecting && !inSheet) {
            if (!selected.remove(entry)) selected.add(entry);
            updateTabUi();
        } else if (entry instanceof Group) openGroupSheet((Group) entry);
        else {
            select((Tab) entry);
            hideSwitcher();
        }
    }

    // What a card shows, as text: when it changes, the card is bound again.
    private String cardKey(Object entry, boolean inSheet) {
        StringBuilder k = new StringBuilder();
        boolean picking = selecting && !inSheet;
        List<Tab> ts = tabsOf(entry);
        k.append(picking).append(picking && selected.contains(entry)).append(ts.contains(cur));
        if (entry instanceof Group) k.append(((Group) entry).color).append('|').append(groupTitle((Group) entry)).append('|').append(ts.size());
        else k.append('|').append(titleOf((Tab) entry));
        for (int i = 0; i < Math.min(4, ts.size()); i++) k.append('|').append(thumbs.version(ts.get(i).id)).append(siteName(ts.get(i)));
        return k.toString();
    }

    // One card. Its views and drawables are found and made once, when RecyclerView creates the holder.
    private class CardHolder extends RecyclerView.ViewHolder {
        final TextView title, close, more;
        final View dot, mosaic;
        final ImageView thumb;
        final ImageView[] tiles = new ImageView[4];
        final ThumbCache.SiteTile thumbName;
        final ThumbCache.SiteTile[] tileNames = new ThumbCache.SiteTile[4];
        final GradientDrawable[] tileBacks = new GradientDrawable[4];
        final GradientDrawable dotBack = circle(0), plain, ring;

        CardHolder(View v, boolean inSheet) {
            super(v);
            title = v.findViewById(R.id.cardtitle);
            close = v.findViewById(R.id.cardclose);
            more = v.findViewById(R.id.cardmore);
            dot = v.findViewById(R.id.carddot);
            mosaic = v.findViewById(R.id.cardmosaic);
            thumb = v.findViewById(R.id.cardthumb);
            int tile = dark ? 0xFF3C4043 : 0xFFF1F3F4, ink = dark ? 0xFFE8EAED : 0xFF5F6368;
            thumbName = new ThumbCache.SiteTile(tile, ink);
            int[] ids = {R.id.m0, R.id.m1, R.id.m2, R.id.m3};
            for (int i = 0; i < 4; i++) {
                tiles[i] = v.findViewById(ids[i]);
                tileNames[i] = new ThumbCache.SiteTile(tile, ink);
                tileBacks[i] = box(tile, 0, 0, 8);
            }
            dot.setBackground(dotBack);
            plain = box(dark ? 0xFF303134 : 0xFFFFFFFF, dark ? 0xFF5F6368 : 0xFFDADCE0, 1, 12);
            ring = box(dark ? 0xFF303134 : 0xFFFFFFFF, BLUE, 3, 12);
            v.setOnClickListener(x -> {
                Object e = entry();
                if (e != null) cardClicked(e, inSheet);
            });
            close.setOnClickListener(x -> {
                Object e = entry();
                if (e == null) return;
                if (selecting && !inSheet) cardClicked(e, inSheet);
                else closeEntry(e);
            });
        }

        Object entry() {
            int pos = getBindingAdapterPosition();
            RecyclerView.Adapter<?> a = getBindingAdapter(); // null while the card animates out
            if (pos < 0 || !(a instanceof CardAdapter)) return null;
            List<Object> shown = ((CardAdapter) a).shown;
            return pos < shown.size() ? shown.get(pos) : null;
        }

        void bind(Object entry, boolean inSheet) {
            boolean isGroup = entry instanceof Group;
            List<Tab> ts = tabsOf(entry);
            boolean picking = selecting && !inSheet;
            boolean picked = selected.contains(entry);
            dot.setVisibility(isGroup ? View.VISIBLE : View.GONE);
            thumb.setVisibility(isGroup ? View.GONE : View.VISIBLE);
            mosaic.setVisibility(isGroup ? View.VISIBLE : View.GONE);
            if (isGroup) {
                Group g = (Group) entry;
                title.setText(groupTitle(g));
                dotBack.setColor(g.color);
                for (int i = 0; i < 4; i++) {
                    boolean has = i < ts.size() && !(i == 3 && ts.size() > 4);
                    if (has) showThumb(tiles[i], tileNames[i], ts.get(i));
                    else tiles[i].setImageDrawable(null);
                    tiles[i].setBackground(i < ts.size() ? tileBacks[i] : null);
                }
                // like Chrome: past four tabs the last tile shows how many more there are
                more.setVisibility(ts.size() > 4 ? View.VISIBLE : View.GONE);
                more.setText("+" + (ts.size() - 3));
            } else {
                Tab t = (Tab) entry;
                title.setText(titleOf(t));
                showThumb(thumb, thumbName, t);
                thumb.setContentDescription(titleOf(t));
            }
            close.setText(picking ? (picked ? "☑" : "☐") : "✕");
            itemView.setBackground((picking ? picked : ts.contains(cur)) ? ring : plain);
            itemView.setForeground(null);
        }

        private void showThumb(ImageView v, ThumbCache.SiteTile name, Tab t) {
            Bitmap b = thumbOf(t);
            if (b != null) v.setImageBitmap(b);
            else {
                name.setName(siteName(t));
                v.setImageDrawable(name);
            }
        }
    }

    // Shows a copy of its list (entries or a group's tabs) and catches up with refresh(), which tells
    // RecyclerView only which cards were added, removed, moved or changed.
    private class CardAdapter extends RecyclerView.Adapter<CardHolder> {
        final List<?> items; // the model's list
        final List<Object> shown = new ArrayList<>(); // what the grid shows
        final List<String> keys = new ArrayList<>(); // cardKey of each shown card
        final boolean inSheet;

        CardAdapter(List<?> items, boolean inSheet) {
            this.items = items;
            this.inSheet = inSheet;
            setHasStableIds(true);
            take();
        }

        private void take() {
            shown.clear();
            keys.clear();
            shown.addAll(items);
            for (Object e : shown) keys.add(cardKey(e, inSheet));
        }

        @SuppressWarnings("NotifyDataSetChanged")
        void reset() {
            take();
            notifyDataSetChanged();
        }

        void refresh() {
            List<Object> was = new ArrayList<>(shown);
            List<String> wasKeys = new ArrayList<>(keys);
            take();
            DiffUtil.calculateDiff(new DiffUtil.Callback() {
                @Override
                public int getOldListSize() {
                    return was.size();
                }

                @Override
                public int getNewListSize() {
                    return shown.size();
                }

                @Override
                public boolean areItemsTheSame(int o, int n) {
                    return was.get(o) == shown.get(n);
                }

                @Override
                public boolean areContentsTheSame(int o, int n) {
                    return wasKeys.get(o).equals(keys.get(n));
                }
            }).dispatchUpdatesTo(this);
        }

        // a drag already moved the card in the model's list
        void moved(int from, int to) {
            if (from < to) for (int i = from; i < to; i++) {
                Collections.swap(shown, i, i + 1);
                Collections.swap(keys, i, i + 1);
            }
            else for (int i = from; i > to; i--) {
                Collections.swap(shown, i, i - 1);
                Collections.swap(keys, i, i - 1);
            }
            notifyItemMoved(from, to);
        }

        @Override
        public long getItemId(int pos) {
            Object e = shown.get(pos);
            return e instanceof Group ? ((Group) e).id : ((Tab) e).id;
        }

        @Override
        public int getItemCount() {
            return shown.size();
        }

        @Override
        public CardHolder onCreateViewHolder(ViewGroup parent, int type) {
            return new CardHolder(getLayoutInflater().inflate(R.layout.tab_card, parent, false), inSheet);
        }

        @Override
        public void onBindViewHolder(CardHolder h, int pos) {
            h.bind(shown.get(pos), inSheet);
        }
    }

    /**
     * Chrome's tab-grid gestures. Long-press then drag reorders; holding a card over the middle of another
     * card highlights it and dropping there groups the two. Swiping sideways closes. Inside a group sheet,
     * dropping on the bottom zone takes the tab out of the group.
     */
    private class DragHelper extends ItemTouchHelper.Callback {
        final boolean inSheet;
        View hoverView;
        boolean overZone;

        DragHelper(boolean inSheet) {
            this.inSheet = inSheet;
        }

        @Override
        public int getMovementFlags(RecyclerView rv, RecyclerView.ViewHolder vh) {
            if (selecting && !inSheet) return 0;
            // a group card doesn't swipe away: one stray swipe would close every tab in it, with no undo
            int pos = vh.getBindingAdapterPosition();
            List<?> items = ((CardAdapter) rv.getAdapter()).items;
            boolean group = pos >= 0 && pos < items.size() && items.get(pos) instanceof Group;
            return makeMovementFlags(ItemTouchHelper.UP | ItemTouchHelper.DOWN | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT,
                    group ? 0 : ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT);
        }

        @Override
        public float getMoveThreshold(RecyclerView.ViewHolder vh) {
            return 0.1f; // chooseDropTarget decides between move and merge
        }

        private boolean inMiddle(View t, float x, float y) {
            float w = t.getWidth() * 0.15f, h = t.getHeight() * 0.15f;
            return x > t.getLeft() + w && x < t.getRight() - w && y > t.getTop() + h && y < t.getBottom() - h;
        }

        View edgeOf;
        long edgeSince;

        @Override
        public RecyclerView.ViewHolder chooseDropTarget(RecyclerView.ViewHolder dragged, List<RecyclerView.ViewHolder> targets, int curX, int curY) {
            float cx = curX + dragged.itemView.getWidth() / 2f, cy = curY + dragged.itemView.getHeight() / 2f;
            for (RecyclerView.ViewHolder t : targets) {
                View v = t.itemView;
                boolean inside = cx >= v.getLeft() && cx <= v.getRight() && cy >= v.getTop() && cy <= v.getBottom();
                if (!inside) continue;
                if (inSheet) return t;
                // over the middle = "group with it"; never reorder there
                if (inMiddle(v, cx, cy)) break;
                // a card's edge only reorders after resting on it, otherwise passing over the edge on the way
                // to the middle would swap the target away from under the finger
                long now = android.os.SystemClock.uptimeMillis();
                if (edgeOf != v) {
                    edgeOf = v;
                    edgeSince = now;
                    return null;
                }
                if (now - edgeSince < 400) return null;
                edgeOf = null;
                return t;
            }
            edgeOf = null;
            return null;
        }

        @Override
        public boolean onMove(RecyclerView rv, RecyclerView.ViewHolder vh, RecyclerView.ViewHolder target) {
            int from = vh.getBindingAdapterPosition(), to = target.getBindingAdapterPosition();
            if (from < 0 || to < 0) return false;
            CardAdapter a = (CardAdapter) rv.getAdapter();
            if (from >= a.shown.size() || to >= a.shown.size()) return false;
            List<?> items = a.items;
            if (from < to) for (int i = from; i < to; i++) Collections.swap(items, i, i + 1);
            else for (int i = from; i > to; i--) Collections.swap(items, i, i - 1);
            a.moved(from, to);
            return true;
        }

        @Override
        public void onSwiped(RecyclerView.ViewHolder vh, int dir) {
            int pos = vh.getBindingAdapterPosition();
            List<Object> shown = ((CardAdapter) (inSheet ? groupGrid : tabGrid).getAdapter()).shown;
            if (pos >= 0 && pos < shown.size()) closeEntry(shown.get(pos));
        }

        @Override
        public void onSelectedChanged(RecyclerView.ViewHolder vh, int state) {
            super.onSelectedChanged(vh, state);
            if (state == ItemTouchHelper.ACTION_STATE_DRAG && inSheet) removeZone.setVisibility(View.VISIBLE);
        }

        @Override
        public void onChildDraw(Canvas c, RecyclerView rv, RecyclerView.ViewHolder vh, float dX, float dY, int state, boolean active) {
            super.onChildDraw(c, rv, vh, dX, dY, state, active);
            if (state != ItemTouchHelper.ACTION_STATE_DRAG || !active) return;
            View d = vh.itemView;
            float cx = d.getLeft() + dX + d.getWidth() / 2f, cy = d.getTop() + dY + d.getHeight() / 2f;
            if (inSheet) {
                overZone = cy > rv.getHeight() - removeZone.getHeight();
                removeZone.setAlpha(overZone ? 1f : 0.7f);
                return;
            }
            View hit = null;
            for (int i = 0; i < rv.getChildCount(); i++) {
                View t = rv.getChildAt(i);
                if (t != d && inMiddle(t, cx, cy)) hit = t;
            }
            if (hit == hoverView) return;
            if (hoverView != null) {
                hoverView.setForeground(null);
                hoverView.animate().scaleX(1f).scaleY(1f).setDuration(120);
            }
            hoverView = hit;
            d.setAlpha(hit != null ? 0.75f : 1f);
            if (hit != null) {
                hit.setForeground(box(0x332196F3, BLUE, 4, 12));
                hit.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120);
                hit.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
        }

        @Override
        public void clearView(RecyclerView rv, RecyclerView.ViewHolder vh) {
            super.clearView(rv, vh);
            int from = vh.getBindingAdapterPosition();
            View hover = hoverView;
            hoverView = null;
            if (hover != null) {
                hover.setForeground(null);
                hover.setScaleX(1f);
                hover.setScaleY(1f);
            }
            vh.itemView.setAlpha(1f);
            edgeOf = null;
            removeZone.setVisibility(View.GONE);
            List<Object> shown = ((CardAdapter) rv.getAdapter()).shown;
            if (from < 0 || from >= shown.size()) return;
            if (inSheet) {
                if (overZone && openGroup != null && openGroup.tabs.contains(shown.get(from))) removeFromGroup(openGroup, (Tab) shown.get(from));
                overZone = false;
                return;
            }
            int to = hover == null ? -1 : rv.getChildAdapterPosition(hover);
            if (to >= 0 && to != from && to < shown.size()) {
                mergeEntries(shown.get(from), shown.get(to));
                toast("รวมเป็นกลุ่มแล้ว แตะการ์ดกลุ่มเพื่อตั้งชื่อ");
            }
        }
    }

    // ---- WebView setup ----

    private WebView createWebView() {
        WebView w = new WebView(this);
        // video players usually sit in another site's iframe, which evaluateJavascript never reaches
        if (docStart) WebViewCompat.addDocumentStartJavaScript(w, startScript, Collections.singleton("*"));
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // window.open / target=_blank go through onCreateWindow, which checks them
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setSafeBrowsingEnabled(true); // on by default too, but a WebView update or a policy could turn it off
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        // darkens sites that have no dark style of their own; needs the Dark (non-light) theme on targetSdk 33+
        if (dark && WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING))
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, true);

        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                if (!req.isForMainFrame()) return false;
                Uri to = req.getUrl();
                Pending p = pending.get(view);
                if (p != null) return !follow(view, p, to.toString(), req.isRedirect());
                Tab tab = tabOf.get(view);
                if (tab == null) return true; // a WebView on its way out (see discard): it goes nowhere
                if (lensExactTab(view, to.toString())) return true;
                if (!isWeb(to)) {
                    blocked("ลิงก์เปิดแอปอื่น (" + to.getScheme() + ":)");
                    appLoads.remove(view);
                    leaveIfUntouched(tab);
                    return true;
                }
                // redirects are only stopped for sites on the user's blacklist
                if (isUserBlocked(to.getHost())) {
                    blocked("เว็บที่คุณบล็อกไว้ (" + baseDomain(to.getHost()) + ")");
                    appLoads.remove(view);
                    leaveIfUntouched(tab);
                    return true;
                }
                // a redirect, or a script jumping without a tap, to another site: follow it out of sight, then block or ask
                String from = siteOf(view.getUrl()), site = siteOf(to.toString());
                if (!req.isRedirect()) appLoads.remove(view); // a new navigation ends the trust an app load gave its redirects
                // A tap is the user's pick only when it goes where the link (or form) under the finger points. A page
                // that sends every tap to an ad, whatever was under the finger, gets the same question as a script jump.
                boolean picked = req.hasGesture() && !req.isRedirect() && fingerOn(tab, site);
                if (picked) tapped.put(tab, site);
                if (!picked && !from.isEmpty() && !from.equals(site)
                        && !(req.isRedirect() && (site.equals(tapped.get(tab)) || appLoads.contains(view)))) {
                    checkJump(view, to.toString(), req.hasGesture());
                    return true;
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap icon) {
                Pending p = pending.get(view);
                if (p != null) {
                    // a page committed (after any server redirects): check it too, and remember it as the landing
                    // with no hop seen before it, the first page is the link itself, so it counts as the user's pick
                    if (!url.startsWith("about:") && follow(view, p, url, p.hops > 0)) {
                        p.landed = url;
                        clearRequested(view);
                    }
                    return;
                }
                if (lensExactTab(view, url)) {
                    view.stopLoading();
                    return;
                }
                Tab tab = tabOf.get(view);
                if (tab != null && tab.blank) { // something loaded into a blank tab, from the address bar say
                    tab.blank = tab.held = false;
                    tab.state = null;
                }
                if (tab != null) postedJump(view, tab, url);
                if (landing.remove(view)) view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT); // see land()
                if (tab != null) dialogCount.remove(tab); // a new page gets a fresh allowance of alerts
                if (view == web && !bar.hasFocus()) bar.setText(url);
                clearRequested(view);
            }

            @Override
            public void onSafeBrowsingHit(WebView view, WebResourceRequest req, int threat, SafeBrowsingResponse cb) {
                // false: don't send Google a report about this visit
                cb.backToSafety(false);
                blocked("เว็บอันตรายตาม Google Safe Browsing (" + req.getUrl().getHost() + ")");
                if (pending.containsKey(view)) drop(view);
                else leaveIfUntouched(tabOf.get(view)); // a popup tab nobody touched has nothing safe to go back to
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                // a form sent by POST skips shouldOverrideUrlLoading; onPageStarted checks where it went (see postedJump)
                if (req.isForMainFrame() && "POST".equalsIgnoreCase(req.getMethod())) {
                    posted.put(view, req.getUrl().toString());
                    appLoads.remove(view); // the app never posts, so where this goes is the page's doing
                }
                String host = req.getUrl().getHost();
                // Counts only into a map the main thread made (see attach). One made here could outlive the WebView,
                // since dropView and discard may have removed its map, and destroyed it, a moment before.
                Map<String, Integer> seen = host == null ? null : requested.get(view);
                if (seen != null) seen.merge(host.toLowerCase(), 1, Integer::sum);
                if (!isAd(host, adHosts) && !isUserBlocked(host)) return null;
                if (!isAd(host, adHosts) && firstAsk(view, host)) tellBlockedSoon(view); // see tellBlocked
                return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                applyHidden(view, url); // a new document: it needs the rules even when they are the same as before
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT); // a restored tab's first page may have come from cache
                Pending p = pending.get(view);
                if (p == null) pageDone(view, url);
                // a loader page may still jump somewhere by script, so wait for a quiet moment before deciding
                else if (!url.startsWith("about:")) settleLater(view, p, 1200);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                // all WebViews share one renderer, so popups still loading out of sight die with it: just drop them
                if (pending.containsKey(view)) discard(view);
                else rebuildTab(view, detail.didCrash());
                return true; // false would take the whole app down with the renderer
            }
        });

        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message msg) {
                return openPopup(view, msg);
            }

            // window.close(): sign-in and payment popups end this way once they are done
            @Override
            public void onCloseWindow(WebView window) {
                if (pending.containsKey(window)) {
                    discard(window);
                    return;
                }
                Tab tab = tabOf.get(window);
                if (tab != null) ui.post(() -> {
                    if (allTabs().contains(tab)) closeToOpener(tab);
                });
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                return jsDialog(view, url, message, null, result, JS_ALERT);
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                return jsDialog(view, url, message, null, result, JS_CONFIRM);
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String value, JsPromptResult result) {
                return jsDialog(view, url, message, value, result, JS_PROMPT);
            }

            @Override
            public boolean onJsBeforeUnload(WebView view, String url, String message, JsResult result) {
                return jsDialog(view, url, message, null, result, JS_LEAVE);
            }

            @Override
            public void onProgressChanged(WebView view, int p) {
                Pending pp = pending.get(view);
                if (view != web && (pp == null || !pp.popup)) return; // a tapped popup loading out of sight shows here too
                progress.setProgress(p);
                progress.setVisibility(p < 100 ? View.VISIBLE : View.GONE);
                if (p == 100) pull.setRefreshing(false);
            }

            @Override
            public void onShowCustomView(View v, CustomViewCallback cb) {
                customView = v;
                customCallback = cb;
                fullscreen.addView(v);
                if (videoSearchMode() == VIDEO_SEARCH_BUTTON)
                    fullscreen.addView(fullscreenSearchButton(), new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
                fullscreen.setVisibility(View.VISIBLE);
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }

            @Override
            public void onReceivedIcon(WebView view, Bitmap icon) {
                refreshStripFor(view);
            }

            @Override
            public void onHideCustomView() {
                exitFullscreen();
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE);
                    return true;
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
            }
        });

        w.setDownloadListener((url, ua, disposition, mime, length) -> {
            // the page the download came from: the tab itself, or for a popup the tab that opened it
            Pending p = pending.get(w);
            WebView from = p == null ? w : p.opener != null && p.opener.view != null ? p.opener.view : web;
            confirmDownload(url, ua, disposition, mime, from == null ? null : from.getUrl());
            appLoads.remove(w); // the load ended in a file, so no page will commit to end its trust
            if (pending.containsKey(w)) discard(w); // a popup that was only a download has nothing left to show
        });
        w.setFindListener((i, count, done) -> {
            if (done && w == web) findCount.setText(count == 0 ? "0/0" : (i + 1) + "/" + count);
        });
        registerForContextMenu(w);
        // see FINGER_START; without document-start scripts there is no probe, and only plain links count as a pick
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(w, FINGER_START, Collections.singleton("*"));
        w.setOnTouchListener((v, e) -> {
            if (pending.containsKey(w)) return true; // out of sight: touches that fall through to it go nowhere
            if (e.getActionMasked() == MotionEvent.ACTION_UP) noteFingerLink(w);
            else if (e.getActionMasked() != MotionEvent.ACTION_DOWN) fingerMoved(w, e);
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                Tab tab = tabOf.get(w);
                if (tab != null) untouched.remove(tab);
                // getScale() is view pixels per CSS pixel (density times zoom)
                touchX = e.getX() / w.getScale();
                touchY = e.getY() / w.getScale();
                noteFingerTarget(w, tab, e);
                pullOk = false;
                int seq = ++touchSeq;
                // sites that scroll inside a div keep getScrollY() at 0, so ask the page (TOP_CHECK); until it answers, no pull
                String ask = docStart ? "window.__sbTop?__sbTop(" + touchX + "," + touchY + "):!(document.scrollingElement||{}).scrollTop"
                        : "(function(x,y){for(var e=document.elementFromPoint(x,y);e;e=e.parentElement)"
                        + "if(e.scrollTop>0)return false;var s=document.scrollingElement;return !s||s.scrollTop<=0;})(" + touchX + "," + touchY + ")";
                if (w.getScrollY() == 0) w.evaluateJavascript(ask, r -> { if (seq == touchSeq) pullOk = "true".equals(r); });
            }
            return false;
        });
        w.setOnScrollChangeListener((v, x, y, oldX, oldY) -> onPageScroll(w, y, oldY));
        return w;
    }

    // Tapped popups load in a WebView kept out of sight and become a tab only once they settle on a site that
    // is not blocked, so a loader page ("Wait a moment, loading...") that jumps to a blocked site never shows.
    private boolean openPopup(WebView opener, Message msg) {
        // two popups per tab at a time: a link with target=_blank often comes with an ad that a click handler opens
        // first, and follow() keeps the one under the finger. A page that opens a stack of them gets the first two.
        if (popupsOf(opener, tabOf.get(opener)).size() >= 2) return false;
        WebView v = hidden(opener, true);
        ((WebView.WebViewTransport) msg.obj).setWebView(v);
        msg.sendToTarget();
        return true;
    }

    // Popups still loading out of sight that this tab (or, for a WebView that is not a tab, this WebView) opened.
    private List<WebView> popupsOf(WebView from, Tab tab) {
        List<WebView> out = new ArrayList<>();
        for (Map.Entry<WebView, Pending> e : pending.entrySet()) {
            Pending p = e.getValue();
            if (p.popup && (tab != null ? p.opener == tab : p.from == from)) out.add(e.getKey());
        }
        return out;
    }

    // A tab is being sent to another site by a redirect or a script. Follow the hops out of sight first,
    // so a chain that ends on a blocked site stops without a question.
    // gesture: a tap started it, so ending up where the finger pointed needs no question either
    private void checkJump(WebView view, String url, boolean gesture) {
        Tab tab = tabOf.get(view);
        if (tab == null) return;
        if (redirectAsk != null && redirectAsk.isShowing()) return; // pages that keep firing jumps get one question
        if (checking(tab)) return; // one check per tab at a time
        WebView v = hidden(view, false);
        Pending p = pending.get(v);
        String site = tapped.get(tab);
        if (site != null && !site.isEmpty()) p.sites.add(site);
        Set<String> finger = gesture ? fingerSites(tab) : null;
        if (finger != null) p.sites.addAll(finger);
        v.loadUrl(url);
    }

    // A full WebView attached behind the page and fully transparent, so loader scripts run as if it were on screen.
    private WebView hidden(WebView from, boolean popup) {
        WebView v = createWebView();
        Pending p = new Pending();
        p.opener = tabOf.get(from);
        p.popup = popup;
        p.from = from;
        p.finger = popup ? fingerSites(p.opener) : null;
        p.openerUrl = from.getUrl();
        p.openerIndex = from.copyBackForwardList().getCurrentIndex();
        String site = siteOf(from.getUrl());
        if (!site.isEmpty()) p.sites.add(site);
        pending.put(v, p);
        requested.put(v, new ConcurrentHashMap<>());
        v.setAlpha(0);
        v.setFocusable(false);
        v.setFocusableInTouchMode(false);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ((ViewGroup) findViewById(android.R.id.content)).addView(v, 0,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        capLater(v, p, 3);
        return v;
    }

    // One hop of a hidden WebView: anything blocked ends it; anything else may load and restarts the quiet wait.
    private boolean follow(WebView v, Pending p, String url, boolean redirect) {
        Uri u = Uri.parse(url);
        if ("about".equals(u.getScheme())) return true;
        String host = u.getHost();
        if (!isWeb(u)) blocked("ลิงก์เปิดแอปอื่น (" + u.getScheme() + ":)");
        else if (isUserBlocked(host)) blocked("เว็บที่คุณบล็อกไว้ (" + baseDomain(host) + ")");
        else if (isAd(host, adHosts)) blocked("ลิงก์โฆษณา (" + baseDomain(host) + ")");
        else {
            // the link a popup opened with is the user's pick, if it is the link under the finger; where it
            // bounces after that is not
            String site = siteOf(url);
            if (p.popup && p.hops == 0 && !redirect && !site.isEmpty()) {
                List<WebView> others = popupsOf(p.from, p.opener);
                others.remove(v);
                if (p.finger != null && p.finger.contains(site)) {
                    p.sites.add(site);
                    for (WebView o : others) discard(o); // an ad a click handler opened along with the link
                } else if (!others.isEmpty()) {
                    discard(v); // the other popup may be the link that was tapped; one popup asks at most
                    return false;
                }
            }
            p.hops++;
            p.seq++;
            return true;
        }
        drop(v);
        return false;
    }

    private void settleLater(WebView v, Pending p, long ms) {
        int seq = ++p.seq;
        ui.postDelayed(() -> {
            if (pending.get(v) == p && p.seq == seq && !p.asking) settle(v, p);
        }, ms);
    }

    // Pages that never go quiet (endless loaders, slow networks) still get decided: open what loaded, or give up.
    private void capLater(WebView v, Pending p, int tries) {
        ui.postDelayed(() -> {
            if (pending.get(v) != p || p.asking) return;
            if (p.landed != null) settle(v, p);
            else if (tries > 1) capLater(v, p, tries - 1);
            else {
                if (p.popup) toast("ลิงก์นี้โหลดไม่ขึ้น");
                discard(v);
            }
        }, 5000);
    }

    // The hidden WebView went quiet: open it, or ask first when it ended up on a site nobody picked.
    private void settle(WebView v, Pending p) {
        String url = p.landed;
        if (url == null) return; // nothing loaded yet; capLater decides
        if (p.sites.contains(siteOf(url))) {
            land(v, p);
            return;
        }
        String host = Uri.parse(url).getHost();
        if (host == null || (redirectAsk != null && redirectAsk.isShowing())) {
            drop(v); // pages that keep firing jumps get one question
            return;
        }
        p.asking = true;
        p.dialog = redirectAsk = new AlertDialog.Builder(this)
                .setTitle("ลิงก์นี้จะพาไป " + baseDomain(host))
                .setMessage(url)
                .setPositiveButton("ไป", (d, i) -> land(v, p))
                .setNeutralButton("บล็อก", (d, i) -> {
                    blockSite(host);
                    drop(v);
                })
                .setNegativeButton("ไม่ไป", (d, i) -> drop(v))
                .setOnCancelListener(d -> drop(v))
                .show();
    }

    // "Go": a popup becomes a tab; a checked jump goes ahead in its tab, straight to where the hops ended.
    private void land(WebView v, Pending p) {
        if (pending.get(v) != p) return;
        if (p.popup) {
            pending.remove(v);
            progress.setVisibility(View.GONE);
            adoptTab(v, p.opener);
            return;
        }
        String url = p.landed;
        discard(v);
        if (p.opener == null || !allTabs().contains(p.opener)) return;
        WebView o = p.opener.view;
        if (o != null) {
            // the check ran a while; if the user went to another page or back in the meantime, stay there
            // (same place in history and same site: a page that only rewrote its address with replaceState still counts)
            if (o.copyBackForwardList().getCurrentIndex() != p.openerIndex || !siteOf(o.getUrl()).equals(siteOf(p.openerUrl))) {
                toast("หน้าเว็บเปลี่ยนไปแล้ว เลยไม่พาไป");
                return;
            }
            untouched.remove(p.opener);
            // the hidden WebView has just loaded this page, so take it from the cache; the commit sets the mode back
            o.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);
            landing.add(o);
            appLoad(o, url);
            return;
        }
        untouched.remove(p.opener);
        // asleep after all (restTabs keeps a tab whose jump is being checked, so this is rare): it opens there when shown
        p.opener.url = url;
        p.opener.title = "";
        p.opener.state = null;
    }

    // A popup that already loaded out of sight becomes a tab next to the one that opened it.
    private void adoptTab(WebView w, Tab opener) {
        if (w.getParent() != null) ((ViewGroup) w.getParent()).removeView(w);
        w.setAlpha(1);
        w.setFocusable(true);
        w.setFocusableInTouchMode(true);
        w.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        String url = w.getUrl();
        Tab t = new Tab(url == null ? "" : url, "");
        attach(t, w);
        // its page has loaded already, so the tab takes the mode the WebView has rather than its opener's
        t.desktop = DESKTOP_UA.equals(w.getSettings().getUserAgentString());
        committed.put(w, navOf(w, url));
        boolean open = opener != null && allTabs().contains(opener);
        Group g = open ? groupOf(opener) : null;
        if (g != null) g.tabs.add(t);
        else entries.add(t);
        if (open) openedFrom.put(t, opener);
        untouched.add(t);
        select(t);
        if (w.getProgress() == 100 && url != null) pageDone(w, url);
    }

    private void discard(WebView v) {
        Pending p = pending.remove(v);
        if (p == null) return;
        if (p.dialog != null && p.dialog.isShowing()) p.dialog.dismiss();
        if (p.popup) progress.setVisibility(View.GONE);
        requested.remove(v);
        v.stopLoading();
        // View.post never runs on a view that is not attached, so go through the main looper
        ui.post(() -> {
            if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
            v.destroy();
        });
    }

    // A check that ends blocked or declined also closes the popup tab it came from, if nobody touched that tab.
    private void drop(WebView v) {
        Pending p = pending.get(v);
        discard(v);
        if (p != null && !p.popup) leaveIfUntouched(p.opener);
    }

    // A popup tab nobody touched that tries to leave for a blocked site was only a loader: close it, back to its opener.
    private void leaveIfUntouched(Tab tab) {
        if (tab == null || !untouched.remove(tab)) return;
        ui.post(() -> {
            if (!allTabs().contains(tab)) return;
            closeToOpener(tab);
        });
    }

    // Closes a tab; if it was on screen, its opener comes back (selected first, so nothing in between counts as a tab switch).
    private void closeToOpener(Tab tab) {
        Tab back = openedFrom.get(tab);
        if (tab == cur && back != null && allTabs().contains(back)) select(back);
        closeTab(tab);
    }

    // A load the app starts itself; its server redirects pass without a question (see appLoads).
    private void appLoad(WebView v, String url) {
        appLoads.add(v);
        v.loadUrl(url);
    }

    // Installed before any page script runs (see createWebView), so it keeps the browser's own functions even if the
    // page swaps them out later: a page that replaced elementFromPoint or URL could otherwise name any site it liked
    // as the one under the finger. __sbFinger(x, y), in CSS pixels, gives what a tap there could open, one URL per
    // line: the link under the finger, or where the form around the button or field under it sends (a field counts,
    // since Enter on the keyboard sends its form). It reads the main document only; a link inside an iframe comes
    // from noteFingerLink.
    private static final String FINGER_START = "(function(){var c=Function.prototype.call,"
            + "g=function(o,p){return c.bind(Object.getOwnPropertyDescriptor(o,p).get);},"
            + "efp=c.bind(Document.prototype.elementFromPoint),cl=c.bind(Element.prototype.closest),"
            + "ga=c.bind(Element.prototype.getAttribute),ha=c.bind(Element.prototype.hasAttribute),"
            + "tag=g(Element.prototype,'tagName'),base=g(Node.prototype,'baseURI'),href=g(URL.prototype,'href'),"
            + "bf=g(HTMLButtonElement.prototype,'form'),inf=g(HTMLInputElement.prototype,'form'),U=URL;"
            + "function at(n,a){try{return href(new U(ga(n,a)||'',base(document)))+'\\n';}catch(x){return '';}}"
            + "Object.defineProperty(window,'__sbFinger',{value:function(x,y){var r='';try{var e=efp(document,x,y);if(!e)return r;"
            + "var a=cl(e,'a[href],area[href]');if(a)r+=at(a,'href');"
            + "var b=cl(e,'button,input'),f=cl(e,'form')||(b?(tag(b)==='BUTTON'?bf(b):inf(b)):null);"
            + "if(b&&ha(b,'formaction'))r+=at(b,'formaction');if(f)r+=at(f,'action');}catch(x){}return r;}});})();";

    // Finger down: ask the page what is under it now, so the answer is in before the page reacts to the tap.
    private void noteFingerTarget(WebView w, Tab tab, MotionEvent e) {
        if (tab == null) return;
        Finger f = new Finger(e.getX(), e.getY());
        fingers.put(tab, f);
        // without the probe, window.__sbFinger would be whatever the page put there
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return;
        w.evaluateJavascript("window.__sbFinger?window.__sbFinger(" + touchX + "," + touchY + "):''", r -> {
            try {
                for (String url : new JSONArray("[" + r + "]").getString(0).split("\n")) addSite(f.sites, url);
            } catch (JSONException ignored) {
            }
        });
    }

    // A drag past the touch slop is a scroll, and a second finger or a cancelled touch is no tap either.
    private void fingerMoved(WebView w, MotionEvent e) {
        Finger f = fingers.get(tabOf.get(w));
        if (f == null || f.upAt != 0 || f.moved) return;
        if (e.getActionMasked() != MotionEvent.ACTION_MOVE
                || Math.hypot(e.getX() - f.x, e.getY() - f.y) > android.view.ViewConfiguration.get(this).getScaledTouchSlop())
            f.moved = true;
    }

    // Finger up: WebView's own hit test, which also sees links inside iframes.
    private void noteFingerLink(WebView w) {
        Finger f = fingers.get(tabOf.get(w));
        if (f == null) return;
        f.upAt = android.os.SystemClock.uptimeMillis();
        if (f.moved) return;
        Message msg = new Handler(Looper.getMainLooper(), m -> {
            addSite(f.sites, m.getData().getString("url"));
            return true;
        }).obtainMessage();
        w.requestFocusNodeHref(msg);
    }

    private static void addSite(Set<String> sites, String url) {
        if (url == null || !isWeb(Uri.parse(url))) return;
        String site = siteOf(url);
        if (!site.isEmpty()) sites.add(site);
    }

    // The sites under the finger in this tab's last tap, or null when there was no tap in the last FINGER_MS.
    private Set<String> fingerSites(Tab tab) {
        Finger f = fingers.get(tab);
        if (f == null || f.moved || (f.upAt != 0 && android.os.SystemClock.uptimeMillis() - f.upAt > FINGER_MS)) return null;
        return f.sites;
    }

    private boolean fingerOn(Tab tab, String site) {
        Set<String> sites = fingerSites(tab);
        return sites != null && sites.contains(site);
    }

    private static Nav navOf(WebView v, String url) {
        android.webkit.WebBackForwardList list = v.copyBackForwardList();
        int i = list.getCurrentIndex(), n = list.getSize();
        return new Nav(siteOf(url), i, n, i + 1 < n ? list.getItemAtIndex(i + 1).getUrl() : null);
    }

    // A form sent by POST never reaches shouldOverrideUrlLoading, so an ad script could submit one to another site
    // and no question would come up. Runs as a tab commits a page. A POST that took the tab to another site, with no
    // form button under the finger, gets a question over the page it brought up, which stays meanwhile: loading the
    // address again without the form would break card checks (3-D Secure) and sign-ins that post back to a site.
    private void postedJump(WebView view, Tab tab, String url) {
        appLoads.remove(view); // a page committed, so the trust an app load gave its redirects ends
        String post = posted.remove(view);
        Nav now = navOf(view, url), before = committed.put(view, now);
        if (post == null || !noFragment(url).equals(noFragment(post)) || before == null || before.site.isEmpty()
                || now.site.isEmpty() || before.site.equals(now.site)) return;
        // back or forward onto a page that came from a form: the browser sends it again, and the user asked for that
        if (now.index < before.index || (now.index == before.index + 1 && now.size == before.size && url.equals(before.forward))) return;
        String host = Uri.parse(url).getHost();
        if (isUserBlocked(host) || isAd(host, adHosts)) { // the request itself got an empty page (shouldInterceptRequest)
            blocked((isUserBlocked(host) ? "เว็บที่คุณบล็อกไว้ (" : "ลิงก์โฆษณา (") + baseDomain(host) + ")");
            undoPost(view, tab, now.index);
            return;
        }
        if (fingerOn(tab, now.site)) return;
        if (redirectAsk != null && redirectAsk.isShowing()) { // pages that keep firing jumps get one question
            undoPost(view, tab, now.index);
            return;
        }
        redirectAsk = new AlertDialog.Builder(this)
                .setTitle("หน้าเว็บส่งข้อมูลแล้วพาไป " + now.site)
                .setMessage("ถ้ากำลังจ่ายเงิน ยืนยันบัตร หรือล็อกอินอยู่ กดไปต่อ ถ้าไม่ได้ตั้งใจมาที่นี่ กดไม่ไปเพื่อกลับหน้าเดิม\n\n" + url)
                .setPositiveButton("ไปต่อ", null)
                .setNeutralButton("บล็อก", (d, i) -> {
                    blockSite(host);
                    undoPost(view, tab, now.index);
                })
                .setNegativeButton("ไม่ไป", (d, i) -> undoPost(view, tab, now.index))
                .setOnCancelListener(d -> undoPost(view, tab, now.index))
                .show();
    }

    // Takes a tab off the page a form sent it to, unless the user has moved on since. A popup tab nobody touched closes.
    private void undoPost(WebView view, Tab tab, int index) {
        if (!allTabs().contains(tab) || tab.view != view || view.copyBackForwardList().getCurrentIndex() != index) return;
        if (untouched.contains(tab)) leaveIfUntouched(tab);
        else if (view.canGoBack()) view.goBack();
        else view.loadUrl("about:blank");
    }

    private static String noFragment(String url) {
        int hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0, hash);
    }

    // alert, confirm, prompt and "leave this page?". Only the tab on screen shows them, at most DIALOGS_PER_PAGE per
    // page load, under a title that names the site, with a box to silence the site. Popups and jump checks out of
    // sight get none, so they can't put a box over the page the user is looking at.
    private boolean jsDialog(WebView view, String url, String message, String value, JsResult result, int kind) {
        Tab tab = tabOf.get(view);
        String page = url != null && isWeb(Uri.parse(url)) ? url : view.getUrl();
        String host = page == null ? null : Uri.parse(page).getHost();
        String site = siteOf(page);
        int count = tab == null ? 0 : dialogCount.getOrDefault(tab, 0);
        if (tab == null || view != web || host == null || site.equals(mutedSite.get(tab)) || count >= DIALOGS_PER_PAGE
                || (jsAsk != null && jsAsk.isShowing()) || isFinishing() || isDestroyed()) {
            if (kind == JS_LEAVE) result.confirm(); // so a page can't hold the user in place
            else result.cancel();
            return true;
        }
        dialogCount.put(tab, count + 1);
        float d = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Math.round(20 * d), Math.round(4 * d), Math.round(20 * d), 0);
        EditText field = kind == JS_PROMPT ? new EditText(this) : null;
        if (field != null) {
            field.setSingleLine(true);
            field.setText(value);
            box.addView(field);
        }
        CheckBox mute = new CheckBox(this);
        mute.setText("ไม่ต้องแสดงกล่องจากหน้านี้อีก");
        box.addView(mute);
        boolean[] answered = {false};
        Consumer<Boolean> answer = ok -> {
            if (answered[0]) return;
            answered[0] = true;
            if (mute.isChecked()) mutedSite.put(tab, site);
            if (!ok && kind == JS_LEAVE) appLoads.remove(view); // staying cancels the load that asked to leave
            if (!ok) result.cancel();
            else if (field != null) ((JsPromptResult) result).confirm(field.getText().toString());
            else result.confirm();
        };
        AlertDialog.Builder b = new AlertDialog.Builder(this).setView(box).setOnDismissListener(x -> answer.accept(false));
        if (kind == JS_LEAVE) {
            b.setTitle("ออกจาก " + host + " ไหม").setMessage("สิ่งที่กรอกไว้ในหน้านี้อาจหายไป")
                    .setPositiveButton("ออก", (x, i) -> answer.accept(true))
                    .setNegativeButton("อยู่ต่อ", (x, i) -> answer.accept(false));
        } else {
            String text = message == null ? "" : message.length() > 1000 ? message.substring(0, 1000) + "…" : message;
            b.setTitle(host + " แจ้งว่า").setMessage(text).setPositiveButton("ตกลง", (x, i) -> answer.accept(true));
            if (kind != JS_ALERT) b.setNegativeButton("ยกเลิก", (x, i) -> answer.accept(false));
        }
        jsAsk = b.show();
        return true;
    }

    // What a tab does once its page has finished loading.
    private void pageDone(WebView view, String url) {
        applyHidden(view, url, false);
        if (view == web && !bar.hasFocus()) bar.setText(url);
        Tab tab = tabOf.get(view);
        if (tab != null) tab.loadingUntil = 0;
        if (view != web) restSoon(); // a tab that loaded out of sight, like one opened in the background, can sleep now
        addHistory(view.getTitle(), url);
        refreshStripFor(view);
        String host = Uri.parse(url).getHost();
        // Google's own search overlays look like full-screen layers; leave its pages alone
        if (!isGoogle(host)) view.evaluateJavascript(UNCOVER_AUTO, null);
        if (host != null && (host.equals("youtube.com") || host.endsWith(".youtube.com"))) view.evaluateJavascript(SKIP_YT_ADS, null);
    }

    // Characters that flip the direction of the text after them: "photo<RLO>gpj.apk" shows as "photokpa.jpg".
    private static final String BIDI_CONTROLS = "[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]";

    // page: the address of the page the file came from
    private void confirmDownload(String url, String ua, String disposition, String mime, String page) {
        Uri u = Uri.parse(url);
        if (!isWeb(u)) {
            toast("ดาวน์โหลดไฟล์แบบนี้ไม่ได้");
            return;
        }
        String name = URLUtil.guessFileName(url, disposition, mime).replaceAll(BIDI_CONTROLS, "");
        String lower = name.toLowerCase(Locale.ROOT);
        // .apks, .xapk and .apkm are bundles that app-store installers unpack into an app
        boolean apk = lower.endsWith(".apk") || lower.endsWith(".apks") || lower.endsWith(".xapk") || lower.endsWith(".apkm")
                || "application/vnd.android.package-archive".equals(mime);
        new AlertDialog.Builder(this)
                .setTitle(apk ? "⚠ ไฟล์ติดตั้งแอป" : "ดาวน์โหลดไฟล์?")
                .setMessage(name + "\nจาก " + u.getHost()
                        + (apk ? "\n\nไฟล์แบบนี้ใช้ติดตั้งแอป ถ้าไม่ได้ตั้งใจโหลดเอง อย่าโหลด อาจเป็นไวรัส" : ""))
                .setPositiveButton("ดาวน์โหลด", (d, w) -> {
                    DownloadManager.Request r = new DownloadManager.Request(u);
                    // a file from the page's own site may need its sign-in; one from any other site gets no cookies
                    String cookie = page != null && sameSite(u.getHost(), Uri.parse(page).getHost())
                            ? CookieManager.getInstance().getCookie(url) : null;
                    if (cookie != null) r.addRequestHeader("Cookie", cookie);
                    r.addRequestHeader("User-Agent", ua);
                    r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                    ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(r);
                    toast("กำลังดาวน์โหลด " + name);
                })
                .setNegativeButton("ยกเลิก", null)
                .show();
    }

    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenu.ContextMenuInfo info) {
        WebView.HitTestResult h = ((WebView) v).getHitTestResult();
        int type = h.getType();
        String extra = h.getExtra();
        if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) linkActions(extra, null);
        else if (type == WebView.HitTestResult.IMAGE_TYPE) linkActions(null, extra);
        else if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            // a picture inside a link (video covers, thumbnails): extra is only the picture, so ask for the link too
            Message msg = new Handler(Looper.getMainLooper(), m -> {
                linkActions(m.getData().getString("url"), extra);
                return true;
            }).obtainMessage();
            ((WebView) v).requestFocusNodeHref(msg);
        } else if (type == WebView.HitTestResult.UNKNOWN_TYPE) {
            // ads in iframes or plain boxes give no link or image; offer to hide them unless it's ordinary text
            String x = String.valueOf(touchX), y = String.valueOf(touchY);
            ((WebView) v).evaluateJavascript("(function(){var e=document.elementFromPoint(" + x + "," + y + ");"
                    + "if(!e)return false;if(/^(IFRAME|INS|VIDEO|IMG|CANVAS)$/.test(e.tagName))return true;"
                    + "return ![].some.call(e.childNodes,function(n){return n.nodeType===3&&n.textContent.trim();});})()",
                    r -> {
                        if ("true".equals(r)) startPickerAt(touchX, touchY);
                    });
        }
    }

    // Long-press actions; link first because a covered link (video thumbnail) is usually what was meant.
    private void linkActions(String link, String image) {
        if (link != null && !isWeb(Uri.parse(link))) link = null;
        if (image != null && !isWeb(Uri.parse(image))) image = null;
        if (link == null && image == null) return;
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        String l = link, img = image;
        float x = touchX, y = touchY;
        if (l != null) {
            names.add("เปิดในแท็บใหม่ในกลุ่ม");
            acts.add(() -> newTab(l, ensureGroup(cur), false));
            names.add("เปิดในแท็บใหม่");
            acts.add(() -> {
                Tab from = cur, tab = newTab(l, groupOf(from), false);
                openedFrom.put(tab, from); // before select, which would otherwise count this as a switch to another tab
                select(tab);
            });
            names.add("คัดลอกลิงก์");
            acts.add(() -> copy(l));
            String host = Uri.parse(l).getHost();
            if (host != null && !isUserBlocked(host)) {
                names.add("บล็อกเว็บนี้ (" + baseDomain(host) + ")");
                acts.add(() -> {
                    blockSite(host);
                    // hide this site's boxes already on the page; the page holds the link, so it learns nothing new
                    tellBlocked(web, baseDomain(host));
                });
            }
        }
        names.add("ซ่อนโฆษณาตรงนี้");
        acts.add(() -> startPickerAt(x, y));
        if (img != null) {
            names.add("เปิดรูปในแท็บใหม่");
            acts.add(() -> newTab(img, groupOf(cur), true));
            names.add("ค้นหาที่มาของรูปนี้");
            acts.add(() -> searchImageUrl(img, web.getUrl()));
            names.add("ค้นหารูปนี้ด้วย Yandex");
            acts.add(() -> newTab("https://yandex.com/images/search?rpt=imageview&url=" + Uri.encode(img)));
            names.add("ดาวน์โหลดรูป");
            acts.add(() -> confirmDownload(img, web.getSettings().getUserAgentString(), null, null, web.getUrl()));
            if (l == null) {
                names.add("คัดลอกที่อยู่รูป");
                acts.add(() -> copy(img));
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(l != null ? l : img)
                .setItems(names.toArray(new String[0]), (d, i) -> acts.get(i).run())
                .show();
    }

    // ---- search by image: find where a picture or video frame comes from ----

    private final Set<Tab> lensExact = new HashSet<>();

    private void chooseImageSearch() {
        new AlertDialog.Builder(this)
                .setTitle("ค้นหาด้วยรูป")
                .setItems(new String[]{"ครอปจากหน้าเว็บนี้", "อัปโหลดรูปจากเครื่อง"}, (d, i) -> {
                    if (i == 0) startCrop();
                    else pickImage();
                })
                .show();
    }

    private void pickImage() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE), REQ_IMAGE);
        } catch (ActivityNotFoundException e) {
            toast("ไม่มีแอปให้เลือกรูป");
        }
    }

    private void startCrop() {
        hideKeyboard(bar);
        captureScreen(web, this::showCrop);
    }

    private static final int VIDEO_SEARCH_LONG_PRESS = 0, VIDEO_SEARCH_BUTTON = 1, VIDEO_SEARCH_OFF = 2;

    private int videoSearchMode() {
        return prefs.getInt("videoSearch", VIDEO_SEARCH_LONG_PRESS);
    }

    private void chooseVideoSearch() {
        new AlertDialog.Builder(this)
                .setTitle("ค้นหาภาพตอนดูวิดีโอเต็มจอ")
                .setSingleChoiceItems(new String[]{"กดค้างที่จอ", "แสดงปุ่มมุมขวาบน", "ปิด"}, videoSearchMode(), (d, i) -> {
                    prefs.edit().putInt("videoSearch", i).apply();
                    d.dismiss();
                })
                .show();
    }

    // Watches touches on fullscreen video without consuming them, so the player's own controls keep working.
    private GestureDetector videoGestures;

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (customView != null && cropLayer == null && videoSearchMode() == VIDEO_SEARCH_LONG_PRESS) {
            if (videoGestures == null) videoGestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public void onLongPress(MotionEvent e) {
                    if (customView == null) return;
                    fullscreen.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    captureScreen(customView, MainActivity.this::showCrop);
                }
            });
            videoGestures.onTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }

    private Button fullscreenSearchButton() {
        Button b = new Button(this);
        b.setText("ค้นหาภาพนี้");
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(box(0x99000000, 0x66FFFFFF, 1, 20));
        b.setOnClickListener(v -> {
            b.setVisibility(View.INVISIBLE); // keep the button itself out of the shot
            fullscreen.postDelayed(() -> captureScreen(customView, shot -> {
                b.setVisibility(View.VISIBLE);
                showCrop(shot);
            }), 80);
        });
        return b;
    }

    // Copies what is actually on screen. A software draw() of a WebView leaves playing video black,
    // because video is composited on the GPU; PixelCopy reads the real frame instead.
    private void captureScreen(View target, Consumer<Bitmap> done) {
        if (target == null || target.getWidth() == 0 || target.getHeight() == 0) return;
        Handler main = new Handler(Looper.getMainLooper());
        SurfaceView surface = findSurface(target);
        if (surface != null && surface.getHolder().getSurface().isValid() && surface.getWidth() > 0) {
            // fullscreen players may render into their own SurfaceView, which a window copy can't see
            Bitmap shot = Bitmap.createBitmap(surface.getWidth(), surface.getHeight(), Bitmap.Config.ARGB_8888);
            PixelCopy.request(surface, shot, r -> {
                if (r == PixelCopy.SUCCESS) done.accept(shot);
                else copyWindow(target, done, main);
            }, main);
        } else copyWindow(target, done, main);
    }

    private void copyWindow(View target, Consumer<Bitmap> done, Handler main) {
        int[] at = new int[2];
        target.getLocationInWindow(at);
        Bitmap shot = Bitmap.createBitmap(target.getWidth(), target.getHeight(), Bitmap.Config.ARGB_8888);
        PixelCopy.request(getWindow(), new Rect(at[0], at[1], at[0] + target.getWidth(), at[1] + target.getHeight()), shot, r -> {
            if (r != PixelCopy.SUCCESS) {
                Canvas c = new Canvas(shot);
                c.translate(-target.getScrollX(), -target.getScrollY());
                target.draw(c);
            }
            done.accept(shot);
        }, main);
    }

    private static SurfaceView findSurface(View v) {
        if (v instanceof SurfaceView) return (SurfaceView) v;
        if (!(v instanceof ViewGroup)) return null;
        for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            SurfaceView s = findSurface(((ViewGroup) v).getChildAt(i));
            if (s != null) return s;
        }
        return null;
    }

    // Shows a frozen screenshot and lets the user drag a box over the part to search for.
    private void showCrop(Bitmap shot) {
        closeCrop();
        float d = getResources().getDisplayMetrics().density;
        CropView crop = new CropView(this, shot);
        LinearLayout layer = new LinearLayout(this);
        layer.setOrientation(LinearLayout.VERTICAL);
        layer.setBackgroundColor(0xFF000000);
        layer.setClickable(true);
        TextView hint = new TextView(this);
        hint.setText("ลากกรอบรอบสิ่งที่อยากค้นหา");
        hint.setTextColor(0xFFFFFFFF);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, Math.round(14 * d), 0, Math.round(14 * d));
        layer.addView(hint, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        layer.addView(crop, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout buttons = new LinearLayout(this);
        Button cancel = new Button(this), go = new Button(this);
        cancel.setText("ยกเลิก");
        go.setText("ค้นหา");
        cancel.setOnClickListener(v -> closeCrop());
        go.setOnClickListener(v -> {
            Bitmap picked = crop.crop();
            closeCrop();
            searchImage(picked);
        });
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        buttons.addView(go, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        layer.addView(buttons, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        cropLayer = layer;
        ((ViewGroup) findViewById(android.R.id.content)).addView(layer,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void closeCrop() {
        if (cropLayer == null) return;
        ((ViewGroup) cropLayer.getParent()).removeView(cropLayer);
        cropLayer = null;
    }

    // Long-pressed image: fetch it ourselves (with the page's cookies) so the search gets the actual pixels,
    // which also works for images the search engine can't download on its own.
    private void searchImageUrl(String imageUrl, String referer) {
        toast("กำลังโหลดรูป");
        String ua = web.getSettings().getUserAgentString();
        String cookie = CookieManager.getInstance().getCookie(imageUrl);
        Group g = groupOf(cur);
        new Thread(() -> {
            try {
                // redirects are followed by hand: HttpURLConnection would carry the cookies to whatever host comes next
                URL at = new URL(imageUrl);
                String send = cookie;
                HttpURLConnection c;
                for (int hop = 0; ; hop++) {
                    c = (HttpURLConnection) at.openConnection();
                    c.setInstanceFollowRedirects(false);
                    c.setRequestProperty("User-Agent", ua);
                    if (send != null) c.setRequestProperty("Cookie", send);
                    if (referer != null) c.setRequestProperty("Referer", referer);
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(15000);
                    String next = c.getResponseCode() / 100 == 3 ? c.getHeaderField("Location") : null;
                    if (next == null) break;
                    c.disconnect();
                    URL to = new URL(at, next);
                    if (hop >= 5 || !isWeb(Uri.parse(to.toString()))) throw new IOException("redirect");
                    if (!to.getHost().equalsIgnoreCase(at.getHost())) send = null; // another host: go on without cookies
                    at = to;
                }
                Bitmap b;
                try (InputStream in = c.getInputStream()) {
                    b = decodeScaled(readAll(in));
                }
                if (b == null) throw new IOException("not an image");
                onUi(() -> searchImage(b));
            } catch (IOException | RuntimeException e) {
                onUi(() -> newTab("https://lens.google.com/uploadbyurl?url=" + Uri.encode(imageUrl), g, true));
            }
        }).start();
    }

    // The picture is shrunk and encoded on a worker thread; the choice opens once that is done.
    private void searchImage(Bitmap b) {
        new AlertDialog.Builder(this)
                .setTitle("ค้นหาด้วย")
                .setItems(new String[]{
                        "Google Lens: ภาพที่ตรงกันเป๊ะ (หาที่มา)",
                        "Google Lens: ภาพที่คล้ายกัน",
                        "Bing: หน้าเว็บที่มีภาพนี้"}, (d, i) -> new Thread(() -> {
                    String b64 = jpegBase64(b);
                    runOnUiThread(() -> {
                        if (isDestroyed()) return;
                        if (i == 2) bingUpload(b64);
                        else lensUpload(b64, i == 0);
                    });
                }).start())
                .setNegativeButton("ยกเลิก", null)
                .show();
    }

    private static String jpegBase64(Bitmap b) {
        float scale = Math.min(1f, 1600f / Math.max(b.getWidth(), b.getHeight()));
        if (scale < 1f) b = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * scale), Math.round(b.getHeight() * scale), true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 80, out);
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    // Uploads the picture to Lens the same way lens.google.com's own upload does: a multipart form with
    // field encoded_image. Lens redirects to its visual matches (udm=26); exact mode swaps that for udm=48.
    private void lensUpload(String b64, boolean exact) {
        String html = "<!doctype html><meta name=viewport content='width=device-width'><body style='font-family:sans-serif;padding:24px'>"
                + "กำลังส่งรูปไปค้นหา…<form id=f method=post enctype='multipart/form-data' "
                + "action='https://lens.google.com/v3/upload?hl=th&st=" + System.currentTimeMillis() + "'>"
                + "<input type=file name=encoded_image id=i hidden></form><script>"
                + "var s=atob('" + b64 + "'),a=new Uint8Array(s.length);for(var k=0;k<s.length;k++)a[k]=s.charCodeAt(k);"
                + "var t=new DataTransfer();t.items.add(new File([a],'image.jpg',{type:'image/jpeg'}));"
                + "document.getElementById('i').files=t.files;document.getElementById('f').submit();</script>";
        Tab t = newTab("about:blank", groupOf(cur), true);
        if (exact) lensExact.add(t);
        t.view.loadDataWithBaseURL("https://lens.google.com/", html, "text/html", "utf-8", null);
    }

    // Lens's redirect lands on visual matches; for exact mode reopen the same result on the exact-match tab.
    private boolean lensExactTab(WebView view, String url) {
        Tab t = tabOf.get(view);
        if (!lensExact.contains(t) || url == null || !url.contains("udm=26")) return false;
        Uri u = Uri.parse(url);
        if (!isGoogle(u.getHost()) || !"/search".equals(u.getPath())) return false;
        lensExact.remove(t);
        view.post(() -> view.loadUrl(url.replace("udm=26", "udm=48")));
        return true;
    }

    // Bing Visual Search takes the image as a base64 form field
    private void bingUpload(String b64) {
        newTab("about:blank", groupOf(cur), true).view.postUrl("https://www.bing.com/images/search?view=detailv2&iss=sbiupload", ("imageBin=" + Uri.encode(b64)).getBytes());
    }

    // at most 20 MB, so a huge file or an endless download can't run the app out of memory
    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) {
            if (out.size() + n > 20 << 20) throw new IOException("image too big");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    // decodes at most ~2048px on the long side so huge images don't run out of memory
    private static Bitmap decodeScaled(byte[] bytes) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / sample > 2048) sample *= 2;
        BitmapFactory.Options real = new BitmapFactory.Options();
        real.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, real);
    }

    /** Page screenshot with a movable, resizable selection box (corners resize, inside moves, outside draws anew). */
    static class CropView extends View {
        final Bitmap src;
        final RectF img = new RectF(), sel = new RectF();
        final Paint shade = new Paint(), edge = new Paint(), knob = new Paint();
        final float dp;
        int drag; // 0-3 corner, 4 move, 5 new box
        float lastX, lastY, startX, startY;

        CropView(Context c, Bitmap src) {
            super(c);
            this.src = src;
            dp = getResources().getDisplayMetrics().density;
            shade.setColor(0x99000000);
            edge.setColor(Color.WHITE);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(2 * dp);
            knob.setColor(Color.WHITE);
            knob.setAntiAlias(true);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            float s = Math.min((float) w / src.getWidth(), (float) h / src.getHeight());
            float bw = src.getWidth() * s, bh = src.getHeight() * s;
            img.set((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2);
            sel.set(img);
            sel.inset(img.width() * 0.2f, img.height() * 0.25f);
        }

        private float[][] corners() {
            return new float[][]{{sel.left, sel.top}, {sel.right, sel.top}, {sel.left, sel.bottom}, {sel.right, sel.bottom}};
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawBitmap(src, null, img, null);
            c.drawRect(img.left, img.top, img.right, sel.top, shade);
            c.drawRect(img.left, sel.bottom, img.right, img.bottom, shade);
            c.drawRect(img.left, sel.top, sel.left, sel.bottom, shade);
            c.drawRect(sel.right, sel.top, img.right, sel.bottom, shade);
            c.drawRect(sel, edge);
            for (float[] p : corners()) c.drawCircle(p[0], p[1], 8 * dp, knob);
        }

        private static float clamp(float v, float lo, float hi) {
            return Math.max(lo, Math.min(hi, v));
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = clamp(e.getX(), img.left, img.right), y = clamp(e.getY(), img.top, img.bottom);
            float min = 32 * dp;
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                drag = 5;
                float[][] cs = corners();
                for (int i = 0; i < 4; i++) {
                    if (Math.hypot(cs[i][0] - x, cs[i][1] - y) < 32 * dp) {
                        drag = i;
                        break;
                    }
                }
                if (drag == 5 && sel.contains(x, y)) drag = 4;
                startX = lastX = x;
                startY = lastY = y;
            } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                if (drag == 4) {
                    sel.offset(clamp(x - lastX, img.left - sel.left, img.right - sel.right),
                            clamp(y - lastY, img.top - sel.top, img.bottom - sel.bottom));
                } else if (drag == 5) {
                    if (Math.abs(x - startX) > min && Math.abs(y - startY) > min)
                        sel.set(Math.min(startX, x), Math.min(startY, y), Math.max(startX, x), Math.max(startY, y));
                } else {
                    if (drag == 0 || drag == 2) sel.left = Math.min(x, sel.right - min);
                    else sel.right = Math.max(x, sel.left + min);
                    if (drag == 0 || drag == 1) sel.top = Math.min(y, sel.bottom - min);
                    else sel.bottom = Math.max(y, sel.top + min);
                }
                lastX = x;
                lastY = y;
                invalidate();
            }
            return true;
        }

        Bitmap crop() {
            float s = src.getWidth() / img.width();
            int l = Math.max(0, Math.round((sel.left - img.left) * s)), t = Math.max(0, Math.round((sel.top - img.top) * s));
            int w = Math.max(1, Math.min(src.getWidth() - l, Math.round(sel.width() * s)));
            int h = Math.max(1, Math.min(src.getHeight() - t, Math.round(sel.height() * s)));
            return Bitmap.createBitmap(src, l, t, w, h);
        }
    }

    // ---- menu ----

    private void showMenu(View anchor) {
        PopupMenu p = new PopupMenu(this, anchor);
        Menu m = p.getMenu();
        String url = web.getUrl();
        boolean marked = url != null && indexOf(load("bookmarks"), url) >= 0;
        Tab tab = cur; // what the menu is for; a popup that lands while it is open becomes cur instead
        Group group = groupOf(tab);
        boolean desktop = tab.desktop;
        // everyday actions on top, the rest folded into three submenus
        if (web.canGoForward()) add(m, "ไปข้างหน้า", web::goForward);
        add(m, "แท็บใหม่", () -> newTab(HOME));
        add(m, marked ? "★ ลบบุ๊กมาร์ก" : "☆ เพิ่มบุ๊กมาร์ก", this::toggleBookmark);
        add(m, "บุ๊กมาร์ก", this::showBookmarks);
        add(m, "ประวัติ", this::showHistory);
        add(m, "ดาวน์โหลด", () -> startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)));
        add(m, "ค้นหาในหน้า", this::openFind);
        add(m, "แปลหน้านี้", this::chooseTranslate);
        add(m, "ค้นหาด้วยรูป", this::chooseImageSearch);

        Menu page = m.addSubMenu("หน้านี้ ›");
        add(page, "แชร์", this::share);
        add(page, desktop ? "✓ เวอร์ชันเดสก์ท็อป" : "เวอร์ชันเดสก์ท็อป", this::toggleDesktop);
        if (group == null) add(page, "เพิ่มแท็บลงในกลุ่ม", () -> chooseGroupFor(tab));
        else add(page, "เอาแท็บออกจากกลุ่ม", () -> removeFromGroup(group, tab));
        add(page, "ปิดแท็บนี้", () -> {
            if (allTabs().contains(tab)) closeTab(tab);
        });
        add(page, "หน้าแรก", () -> web.loadUrl(HOME));

        Menu ads = m.addSubMenu("โฆษณา / บล็อก ›");
        add(ads, "เอาสิ่งที่บังจอออก", () -> web.evaluateJavascript(UNCOVER_ALL,
                n -> toast("0".equals(n) ? "ไม่เจออะไรบังจอ" : "เอาออกแล้ว " + n + " ชิ้น")));
        add(ads, "แตะเลือกโฆษณาที่จะซ่อน", this::startPicker);
        int hidden = hiddenFor(web.getUrl()).length();
        if (hidden > 0) add(ads, "โฆษณาที่ซ่อนในเว็บนี้ (" + hidden + ")", this::showHidden);
        add(ads, "เว็บที่หน้านี้โหลด (หาตัวโฆษณา)", this::showRequested);
        add(ads, "เว็บที่บล็อกไว้", this::showBlocked);

        Menu settings = m.addSubMenu("ตั้งค่า ›");
        add(settings, "โหมดมืด", this::chooseDark);
        add(settings, "ค้นหาภาพตอนดูวิดีโอ", this::chooseVideoSearch);
        add(settings, "เช็กอัปเดต (build " + installedVersion() + ")", () -> checkUpdate(true));
        p.show();
    }

    // Google Translate language codes; the most used ones first
    private static final String[] LANGS = ("th en zh-CN zh-TW ja ko vi id ms lo km my fr de es it pt ru ar hi "
            + "af sq am hy as ay az bm eu be bn bho bs bg ca ceb ny co hr cs da dv doi nl eo et ee tl fi fy gl ka el "
            + "gn gu ht ha haw iw hmn hu is ig ilo ga jw kn kk rw gom kri ku ckb ky la lv ln lt lg lb mk mai mg ml mt "
            + "mi mr mni-Mtei lus mn ne no or om ps fa pl pa qu ro sm sa gd nso sr st sn sd si sk sl so su sw sv tg "
            + "ta tt te ti ts tr tk ak uk ur ug uz cy xh yi yo zu").split(" ");

    // Whole-page translation through Google's translate proxy (pages come back on *.translate.goog)
    private void chooseTranslate() {
        String url = web.getUrl();
        if (url == null || !isWeb(Uri.parse(url))) return;
        Locale thai = new Locale("th");
        String[] names = new String[LANGS.length];
        for (int i = 0; i < LANGS.length; i++) {
            String n = Locale.forLanguageTag(LANGS[i]).getDisplayName(thai);
            names[i] = n.isEmpty() || n.equalsIgnoreCase(LANGS[i]) ? LANGS[i] : n + " (" + LANGS[i] + ")";
        }
        new AlertDialog.Builder(this)
                .setTitle("แปลหน้านี้เป็น")
                .setItems(names, (d, i) -> appLoad(web, "https://translate.google.com/translate?sl=auto&tl="
                        + LANGS[i] + "&u=" + Uri.encode(url)))
                .setNegativeButton("ยกเลิก", null)
                .show();
    }

    private void chooseDark() {
        new AlertDialog.Builder(this)
                .setTitle("โหมดมืด")
                .setSingleChoiceItems(new String[]{"ตามระบบ", "เปิด", "ปิด"}, prefs.getInt("dark", 0), (d, i) -> {
                    prefs.edit().putInt("dark", i).apply();
                    d.dismiss();
                    recreate(); // onPause saves the open tabs first
                })
                .show();
    }

    private static void add(Menu m, String title, Runnable action) {
        m.add(title).setOnMenuItemClickListener(i -> { action.run(); return true; });
    }

    private void toggleDesktop() {
        cur.desktop = !cur.desktop;
        applyDesktop(cur);
        web.reload();
    }

    private void share() {
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, web.getUrl());
        startActivity(Intent.createChooser(i, "แชร์ลิงก์"));
    }

    private void openFind() {
        findBar.setVisibility(View.VISIBLE);
        findText.requestFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(findText, 0);
    }

    private void closeFind() {
        if (findBar.getVisibility() != View.VISIBLE) return;
        findBar.setVisibility(View.GONE);
        findText.setText("");
        findCount.setText("");
        web.clearMatches();
        hideKeyboard(findText);
    }

    // ---- user blacklist ----

    private boolean isUserBlocked(String host) {
        return isAd(host, userBlocked);
    }

    private void blockSite(String host) {
        if (host == null) return;
        String site = baseDomain(host);
        userBlocked.add(site);
        saveBlocked();
        toast("บล็อก " + site + " แล้ว จะไม่เปิดหรือเด้งมาอีก");
    }

    private void blockHost(String host) {
        userBlocked.add(PublicSuffix.normalize(host));
        saveBlocked();
        toast("บล็อก " + host + " แล้ว");
    }

    // Every outside server the current page pulled from, busiest first, so ad servers can be spotted and blocked.
    private void showRequested() {
        Map<String, Integer> counting = requested.get(web);
        // a copy, since the network thread keeps counting and the sort needs counts that hold still
        Map<String, Integer> seen = counting == null ? new HashMap<>() : new HashMap<>(counting);
        String site = siteOf(web.getUrl());
        List<String> hosts = new ArrayList<>();
        for (String h : seen.keySet()) if (!baseDomain(h).equals(site)) hosts.add(h);
        hosts.sort((a, b) -> seen.get(b) - seen.get(a));
        String[] rows = new String[hosts.size()];
        for (int i = 0; i < rows.length; i++) {
            String h = hosts.get(i);
            String tag = isUserBlocked(h) ? "🚫 " : isAd(h, adHosts) ? "🛡 " : "";
            rows[i] = tag + h + "  (" + seen.get(h) + ")";
        }
        AlertDialog.Builder d = new AlertDialog.Builder(this)
                .setTitle("เว็บที่หน้านี้โหลด")
                .setNegativeButton("ปิด", null);
        if (rows.length == 0) d.setMessage("หน้านี้ไม่ได้โหลดอะไรจากเว็บอื่น");
        else d.setItems(rows, (dlg, i) -> {
            String h = hosts.get(i);
            if (isUserBlocked(h)) {
                new AlertDialog.Builder(this).setTitle(h)
                        .setMessage("บล็อกอยู่ เลิกบล็อกได้ที่เมนู \"เว็บที่บล็อกไว้\"")
                        .setPositiveButton("ตกลง", null).show();
                return;
            }
            if (isAd(h, adHosts)) {
                toast("ลิสต์ในแอปบล็อกตัวนี้อยู่แล้ว");
                return;
            }
            String base = baseDomain(h);
            new AlertDialog.Builder(this)
                    .setTitle("บล็อก " + h + "?")
                    .setMessage("บล็อกแล้วจะโหลดหน้านี้ใหม่ ถ้าหน้าเว็บพัง ให้เลิกบล็อกที่เมนู \"เว็บที่บล็อกไว้\"")
                    .setPositiveButton("บล็อกตัวนี้", (x, y) -> {
                        blockHost(h);
                        web.reload();
                    })
                    .setNeutralButton(h.equals(base) ? null : "บล็อกทั้ง " + base, h.equals(base) ? null : (x, y) -> {
                        blockHost(base);
                        web.reload();
                    })
                    .setNegativeButton("ยกเลิก", null)
                    .show();
        });
        d.show();
    }

    // A new page starts a new count. The map itself stays, since only the main thread may add one (see attach).
    private void clearRequested(WebView v) {
        Map<String, Integer> seen = requested.get(v);
        if (seen != null) seen.clear();
    }

    private void saveBlocked() {
        JSONArray a = new JSONArray();
        for (String site : userBlocked) a.put(site);
        save("blocklist", a);
    }

    // The block list and the hidden-ad rules are keyed by host and by site. Builds before the Public Suffix List
    // saved some sites with their "www." (a block meant for abc.to was saved as www.abc.to) and kept upper case or
    // a trailing dot. Runs again whenever the bundled list changes, since a new list can move where a site starts.
    private void migrateHosts() {
        String version = psl == null ? "" : psl.version;
        if (version.equals(prefs.getString("pslVersion", null))) return;
        JSONArray old = load("blocklist"), hosts = new JSONArray();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < old.length(); i++) {
            String h = PublicSuffix.normalize(old.optString(i).trim());
            if (h.startsWith("www.") && baseDomain(h).equals(h.substring(4))) h = h.substring(4);
            if (!h.isEmpty() && seen.add(h)) hosts.put(h);
        }
        JSONObject rules = hiddenRules(), bySite = new JSONObject();
        try {
            for (java.util.Iterator<String> keys = rules.keys(); keys.hasNext(); ) {
                String key = keys.next();
                JSONArray from = rules.optJSONArray(key);
                if (from == null) continue;
                String site = baseDomain(key);
                JSONArray to = bySite.optJSONArray(site);
                if (to == null) bySite.put(site, to = new JSONArray());
                Set<String> have = new HashSet<>();
                for (int i = 0; i < to.length(); i++) have.add(to.optString(i));
                for (int i = 0; i < from.length(); i++) if (have.add(from.optString(i))) to.put(from.optString(i));
            }
        } catch (JSONException e) {
            bySite = rules;
        }
        prefs.edit().putString("blocklist", hosts.toString()).putString("hidden", bySite.toString())
                .putString("pslVersion", version).apply();
    }

    private void showBlocked() {
        String[] sites = userBlocked.toArray(new String[0]);
        java.util.Arrays.sort(sites);
        AlertDialog.Builder d = new AlertDialog.Builder(this).setTitle("เว็บที่บล็อกไว้").setNegativeButton("ปิด", null);
        if (sites.length == 0) d.setMessage("ยังไม่ได้บล็อกเว็บไหน\n\nกดค้างที่ลิงก์แล้วเลือก \"บล็อกเว็บนี้\" หรือกด \"เพิ่มเอง\"");
        else d.setItems(sites, (dlg, i) -> new AlertDialog.Builder(this)
                .setTitle("เลิกบล็อก " + sites[i] + "?")
                .setPositiveButton("เลิกบล็อก", (x, y) -> {
                    userBlocked.remove(sites[i]);
                    saveBlocked();
                })
                .setNegativeButton("ยกเลิก", null)
                .show());
        d.setNeutralButton("เพิ่มเอง", (dlg, i) -> {
            EditText in = new EditText(this);
            in.setHint("เช่น badsite.com");
            in.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_URI);
            new AlertDialog.Builder(this)
                    .setTitle("บล็อกเว็บ")
                    .setView(in)
                    .setPositiveButton("บล็อก", (x, y) -> {
                        String t = in.getText().toString().trim();
                        // a name in Thai or another script is stored as punycode (xn--...), the form pages load it by
                        String h = PublicSuffix.normalize(Uri.parse(t.contains("://") ? t : "https://" + t).getHost());
                        if (h == null || !h.contains(".") || !h.matches("[a-z0-9._-]+")) toast("ชื่อเว็บไม่ถูกต้อง");
                        else blockSite(h);
                    })
                    .setNegativeButton("ยกเลิก", null)
                    .show();
        });
        d.show();
    }

    // ---- tap-to-hide element picker (like uBlock's element picker) ----

    // Taps are swallowed while picking so ads can't open anything; the red box shows what will be hidden.
    private static final String PICKER_JS = "(function(){if(window.__sbP)return;var P=window.__sbP={el:null};"
            + "var b=document.createElement('div');b.style.cssText='position:fixed;z-index:2147483647;pointer-events:none;"
            + "border:3px solid #d93025;background:rgba(217,48,37,.25);display:none;box-sizing:border-box';"
            + "document.documentElement.appendChild(b);"
            + "P.show=function(){if(!P.el)return;var r=P.el.getBoundingClientRect();b.style.display='block';"
            + "b.style.left=r.left+'px';b.style.top=r.top+'px';b.style.width=r.width+'px';b.style.height=r.height+'px';};"
            + "var ev=['click','mousedown','mouseup','pointerup','touchend','auxclick','contextmenu'];"
            + "P.h=function(e){e.preventDefault();e.stopPropagation();e.stopImmediatePropagation();"
            + "if(e.type!=='click')return;var el=document.elementFromPoint(e.clientX,e.clientY);if(el&&el!==b){P.el=el;P.show();}};"
            + "ev.forEach(function(n){window.addEventListener(n,P.h,true);});window.addEventListener('scroll',P.show,true);"
            + "P.stop=function(){ev.forEach(function(n){window.removeEventListener(n,P.h,true);});"
            + "window.removeEventListener('scroll',P.show,true);b.remove();delete window.__sbP;};"
            + "P.pick=function(x,y){var el=document.elementFromPoint(x,y);if(el&&el!==b){P.el=el;P.show();}};"
            + "P.grow=function(){var q=P.el&&P.el.parentElement;if(q&&q!==document.body&&q!==document.documentElement){P.el=q;P.show();}};"
            + "function seg(e){if(e.id&&!/\\d{3,}/.test(e.id))return '#'+CSS.escape(e.id);var s=e.tagName.toLowerCase();"
            + "var c=[].slice.call(e.classList).filter(function(x){return !/\\d{3,}/.test(x);}).slice(0,3);"
            + "if(c.length)s+='.'+c.map(function(x){return CSS.escape(x);}).join('.');var p=e.parentElement;"
            + "if(p){var same=[].filter.call(p.children,function(x){return x.tagName===e.tagName;});"
            + "if(same.length>1)s+=':nth-of-type('+(same.indexOf(e)+1)+')';}return s;}"
            + "P.sel=function(){var e=P.el,parts=[];if(!e)return '';while(e&&e!==document.body&&e!==document.documentElement){"
            + "var s=seg(e);parts.unshift(s);if(s[0]==='#')return parts.join(' > ');e=e.parentElement;}"
            + "return 'body > '+parts.join(' > ');};})()";

    private void startPicker() {
        if (pickerBar != null || web.getUrl() == null || !isWeb(Uri.parse(web.getUrl()))) return;
        WebView target = web;
        target.evaluateJavascript(PICKER_JS, null);
        float d = getResources().getDisplayMetrics().density;
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(0xEE202124);
        bar.setClickable(true);
        TextView hint = new TextView(this);
        hint.setText("แตะโฆษณาที่จะซ่อน ถ้ากรอบเล็กไปให้กด \"ขยายกรอบ\"");
        hint.setTextColor(0xFFFFFFFF);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), 0);
        bar.addView(hint);
        LinearLayout row = new LinearLayout(this);
        Button cancel = new Button(this), grow = new Button(this), hide = new Button(this);
        cancel.setText("ยกเลิก");
        grow.setText("ขยายกรอบ");
        hide.setText("ซ่อน");
        cancel.setOnClickListener(v -> stopPicker());
        grow.setOnClickListener(v -> target.evaluateJavascript("window.__sbP&&__sbP.grow()", null));
        hide.setOnClickListener(v -> target.evaluateJavascript("window.__sbP?__sbP.sel():''", json -> {
            String sel = unquote(json);
            if (sel.isEmpty()) {
                toast("แตะโฆษณาบนหน้าเว็บก่อน");
                return;
            }
            if (!addHidden(target.getUrl(), sel)) {
                toast("ซ่อนส่วนนี้ไม่ได้ ลองแตะเลือกใหม่");
                return;
            }
            stopPicker();
            applyHidden(target, target.getUrl());
            toast("ซ่อนแล้ว เข้าเว็บนี้ครั้งหน้าก็จะไม่เห็นอีก");
        }));
        for (Button b : new Button[]{cancel, grow, hide}) row.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(row);
        pickerBar = bar;
        ((ViewGroup) findViewById(android.R.id.content)).addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    }

    // long-press entry: open the picker with the pressed element already boxed
    private void startPickerAt(float x, float y) {
        startPicker();
        web.evaluateJavascript("window.__sbP&&__sbP.pick(" + x + "," + y + ")", null);
    }

    private void stopPicker() {
        if (pickerBar == null) return;
        ((ViewGroup) pickerBar.getParent()).removeView(pickerBar);
        pickerBar = null;
        for (Tab t : allTabs()) if (t.view != null) t.view.evaluateJavascript("window.__sbP&&__sbP.stop()", null);
    }

    // evaluateJavascript hands strings back JSON-quoted
    private static String unquote(String json) {
        try {
            return new JSONArray("[" + json + "]").optString(0, "");
        } catch (JSONException e) {
            return "";
        }
    }

    private static String siteOf(String url) {
        String host = url == null ? null : Uri.parse(url).getHost();
        return host == null ? "" : baseDomain(host);
    }

    private JSONObject hiddenCache; // the "hidden" pref, parsed once

    private JSONObject hiddenRules() {
        if (hiddenCache == null) {
            try {
                hiddenCache = new JSONObject(prefs.getString("hidden", "{}"));
            } catch (JSONException e) {
                hiddenCache = new JSONObject();
            }
        }
        return hiddenCache;
    }

    private JSONArray hiddenFor(String url) {
        JSONArray a = hiddenRules().optJSONArray(siteOf(url));
        return a == null ? new JSONArray() : a;
    }

    private void setHiddenFor(String url, JSONArray selectors) {
        JSONObject all = hiddenRules();
        try {
            if (selectors.length() == 0) all.remove(siteOf(url));
            else all.put(siteOf(url), selectors);
        } catch (JSONException ignored) {
        }
        prefs.edit().putString("hidden", all.toString()).apply();
    }

    // The page answers the picker itself and can answer anything, so a rule that could close the selector
    // and start CSS of its own ({ } ; @) is refused. false when refused.
    private boolean addHidden(String url, String selector) {
        if (!safeSelector(selector)) return false;
        JSONArray a = hiddenFor(url);
        for (int i = 0; i < a.length(); i++) if (selector.equals(a.optString(i))) return true;
        setHiddenFor(url, a.put(selector));
        return true;
    }

    private static boolean safeSelector(String s) {
        for (int i = 0; i < s.length(); i++) if ("{};@".indexOf(s.charAt(i)) >= 0) return false;
        return true;
    }

    private static final String GENERIC_CSS;

    static {
        StringBuilder css = new StringBuilder();
        for (String sel : GENERIC_HIDE) css.append(sel).append("{display:none!important}");
        GENERIC_CSS = css.toString();
    }

    // the hidden rules each WebView's page got last, with its URL, so pageDone can skip sending them again
    private final Map<WebView, String> appliedCss = new WeakHashMap<>();

    private void applyHidden(WebView view, String url) {
        applyHidden(view, url, true);
    }

    // One <style> per page, rewritten when its rules change, so removed rules disappear too. always is false for
    // the second call on the same document (pageDone after onPageCommitVisible), which is skipped when nothing changed.
    private void applyHidden(WebView view, String url, boolean always) {
        if (url == null || !isWeb(Uri.parse(url))) return;
        JSONArray a = hiddenFor(url);
        StringBuilder css = new StringBuilder(GENERIC_CSS);
        for (int i = 0; i < a.length(); i++) if (safeSelector(a.optString(i))) css.append(a.optString(i)).append("{display:none!important}");
        String done = url + "\n" + css;
        if (!always && done.equals(appliedCss.get(view))) return;
        appliedCss.put(view, done);
        if (!docStart) view.evaluateJavascript(cleanScript, null); // where it can't go in at document start
        tellBlocked(view);
        view.evaluateJavascript("(function(c){var s=document.getElementById('__sbHide');if(!s){s=document.createElement('style');"
                + "s.id='__sbHide';(document.head||document.documentElement).appendChild(s);}if(s.textContent!==c)s.textContent=c;})("
                + JSONObject.quote(css.toString()) + ")", null);
    }

    // The user's block list is private, so it never goes into pages whole. A page only hears which of its own
    // requests hit the list (it can tell that already from the empty answers it got) plus any hosts in more,
    // and its cleaner hides their boxes (see AD_CLEAN).
    private void tellBlocked(WebView view, String... more) {
        JSONArray hosts = new JSONArray();
        Map<String, Integer> seen = requested.get(view);
        if (seen != null) for (String h : seen.keySet()) if (isUserBlocked(h) && !isAd(h, adHosts)) hosts.put(h);
        for (String h : more) hosts.put(h);
        if (hosts.length() > 0) view.evaluateJavascript("window.__sbBad&&__sbBad(" + hosts + ")", null);
    }

    // network thread: the page asks for this host for the first time since it started
    private boolean firstAsk(WebView view, String host) {
        Map<String, Integer> seen = requested.get(view);
        Integer n = seen == null ? null : seen.get(host.toLowerCase());
        return n != null && n == 1;
    }

    private final Set<WebView> tellSoon = ConcurrentHashMap.newKeySet();

    // network thread: a request the user's list blocked after the page loaded, like a lazy ad, reaches the page within half a second
    private void tellBlockedSoon(WebView view) {
        if (!tellSoon.add(view)) return;
        ui.postDelayed(() -> {
            tellSoon.remove(view);
            if (tabOf.containsKey(view)) tellBlocked(view);
        }, 500);
    }

    private void showHidden() {
        String url = web.getUrl();
        JSONArray a = hiddenFor(url);
        String[] rules = new String[a.length()];
        for (int i = 0; i < rules.length; i++) rules[i] = a.optString(i);
        new AlertDialog.Builder(this)
                .setTitle("โฆษณาที่ซ่อนใน " + siteOf(url))
                .setItems(rules, (d, i) -> {
                    a.remove(i);
                    setHiddenFor(url, a);
                    applyHidden(web, url);
                    toast("เลิกซ่อนแล้ว");
                })
                .setNeutralButton("เลิกซ่อนทั้งหมด", (d, i) -> {
                    setHiddenFor(url, new JSONArray());
                    applyHidden(web, url);
                })
                .setNegativeButton("ปิด", null)
                .show();
    }

    // ---- bookmarks & history (stored as JSON arrays of [title, url]) ----

    private void toggleBookmark() {
        String url = web.getUrl();
        if (url == null) return;
        JSONArray b = load("bookmarks");
        int i = indexOf(b, url);
        if (i >= 0) b.remove(i);
        else b.put(new JSONArray().put(String.valueOf(web.getTitle())).put(url));
        save("bookmarks", b);
        toast(i >= 0 ? "ลบบุ๊กมาร์กแล้ว" : "เพิ่มบุ๊กมาร์กแล้ว");
    }

    private void showBookmarks() {
        showList("บุ๊กมาร์ก", load("bookmarks"), false, null, null);
    }

    private History history() {
        if (history == null) history = new History(new File(getFilesDir(), "history.json"), IO, ui, prefs, "history");
        return history;
    }

    // Newest first, split into day sections, one card per visit. Tap opens, long-press removes. A RecyclerView
    // makes cards only for the rows on screen, not all 300 visits at once.
    private void showHistory() {
        History h = history();
        float d = getResources().getDisplayMetrics().density;
        int pad = Math.round(12 * d);
        java.text.DateFormat dayFmt = new java.text.SimpleDateFormat("EEEE d MMM yyyy", new Locale("th", "TH"));
        java.text.DateFormat timeFmt = new java.text.SimpleDateFormat("HH:mm", Locale.getDefault());
        List<Object> rows = new ArrayList<>(); // a String is a day heading, a Visit a card
        Runnable fill = () -> {
            rows.clear();
            String lastDay = null;
            List<History.Visit> all = h.all();
            for (int i = all.size() - 1; i >= 0; i--) {
                History.Visit v = all.get(i);
                String day = v.time == 0 ? "ก่อนหน้านี้" : dayLabel(v.time, dayFmt);
                if (!day.equals(lastDay)) rows.add(lastDay = day);
                rows.add(v);
            }
        };
        fill.run();
        AlertDialog[] dlg = new AlertDialog[1];
        RecyclerView list = new RecyclerView(this);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setPadding(pad, 0, pad, pad);
        list.setClipToPadding(false);
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override
            public int getItemCount() {
                return rows.size();
            }

            @Override
            public int getItemViewType(int i) {
                return rows.get(i) instanceof String ? 0 : 1;
            }

            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                RecyclerView.ViewHolder[] holder = new RecyclerView.ViewHolder[1];
                if (type == 0) {
                    TextView head = new TextView(MainActivity.this);
                    head.setTypeface(null, android.graphics.Typeface.BOLD);
                    head.setPadding(Math.round(4 * d), pad, 0, Math.round(6 * d));
                    head.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    return new RecyclerView.ViewHolder(head) {
                    };
                }
                LinearLayout card = new LinearLayout(MainActivity.this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(pad, Math.round(10 * d), pad, Math.round(10 * d));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0x22888888);
                bg.setCornerRadius(12 * d);
                card.setBackground(bg);
                TextView name = new TextView(MainActivity.this);
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                name.setTextSize(15);
                TextView sub = new TextView(MainActivity.this);
                sub.setSingleLine(true);
                sub.setTextSize(12);
                sub.setAlpha(0.6f);
                card.addView(name);
                card.addView(sub);
                RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = Math.round(6 * d);
                card.setLayoutParams(lp);
                card.setOnClickListener(x -> {
                    History.Visit v = visitAt(holder[0]);
                    if (v == null) return;
                    dlg[0].dismiss();
                    appLoad(web, v.url);
                });
                card.setOnLongClickListener(x -> {
                    History.Visit v = visitAt(holder[0]);
                    if (v == null) return true;
                    h.remove(v);
                    fill.run();
                    notifyDataSetChanged(); // a day heading may go with the card
                    if (rows.isEmpty()) dlg[0].dismiss();
                    toast("ลบออกจากประวัติแล้ว");
                    return true;
                });
                return holder[0] = new RecyclerView.ViewHolder(card) {
                };
            }

            private History.Visit visitAt(RecyclerView.ViewHolder vh) {
                int pos = vh.getBindingAdapterPosition();
                return pos >= 0 && pos < rows.size() && rows.get(pos) instanceof History.Visit ? (History.Visit) rows.get(pos) : null;
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder vh, int i) {
                Object row = rows.get(i);
                if (row instanceof String) {
                    ((TextView) vh.itemView).setText((String) row);
                    return;
                }
                History.Visit v = (History.Visit) row;
                LinearLayout card = (LinearLayout) vh.itemView;
                ((TextView) card.getChildAt(0)).setText(v.title.isEmpty() ? v.url : v.title);
                String host = Uri.parse(v.url).getHost();
                ((TextView) card.getChildAt(1)).setText((v.time == 0 ? "" : timeFmt.format(new java.util.Date(v.time)) + "  ·  ") + (host == null ? v.url : host));
            }
        });
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("ประวัติ").setNegativeButton("ปิด", null)
                .setNeutralButton("ล้างข้อมูลทั้งหมด", (x, y) -> confirmClearData());
        if (rows.isEmpty()) b.setMessage("ยังไม่มีรายการ");
        else b.setView(list);
        dlg[0] = b.show();
    }

    private void confirmClearData() {
        new AlertDialog.Builder(this)
                .setTitle("ล้างข้อมูลทั้งหมด?")
                .setMessage("ประวัติ คุกกี้ แคช และข้อมูลที่เว็บเก็บไว้ในเครื่องจะหายหมด ทุกเว็บที่ล็อกอินไว้จะออกจากระบบ "
                        + "แท็บที่เปิดอยู่จะกดย้อนกลับไปหน้าก่อนๆ ไม่ได้ และรูปตัวอย่างของแท็บจะหายไปด้วย")
                .setPositiveButton("ล้างเลย", (d, w) -> clearData())
                .setNegativeButton("ยกเลิก", null)
                .show();
    }

    private void clearData() {
        history().clear();
        prefs.edit().remove("history").apply();
        CookieManager.getInstance().removeAllCookies(null);
        WebStorage.getInstance().deleteAllData();
        web.clearCache(true);
        // a sleeping tab's back history and every switcher snapshot hold pages seen too
        for (Tab t : allTabs()) {
            t.state = null;
            if (t.view != null) t.view.clearHistory();
        }
        thumbs.clear();
        toast("ล้างประวัติ คุกกี้ และแคชแล้ว");
    }

    private static String dayLabel(long t, java.text.DateFormat fmt) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        long today = c.getTimeInMillis();
        if (t >= today) return "วันนี้";
        if (t >= today - 86_400_000L) return "เมื่อวาน";
        return fmt.format(new java.util.Date(t));
    }

    private void showList(String title, JSONArray items, boolean newestFirst, String extra, Runnable extraAction) {
        int n = items.length();
        String[] names = new String[n];
        String[] urls = new String[n];
        for (int i = 0; i < n; i++) {
            JSONArray e = items.optJSONArray(newestFirst ? n - 1 - i : i);
            urls[i] = e.optString(1);
            names[i] = e.optString(0).isEmpty() ? urls[i] : e.optString(0);
        }
        AlertDialog.Builder d = new AlertDialog.Builder(this).setTitle(title).setNegativeButton("ปิด", null);
        if (n == 0) d.setMessage("ยังไม่มีรายการ");
        else d.setItems(names, (dlg, i) -> appLoad(web, urls[i]));
        if (extra != null) d.setNeutralButton(extra, (dlg, i) -> extraAction.run());
        d.show();
    }

    private void addHistory(String title, String url) {
        if (url == null || !isWeb(Uri.parse(url))) return;
        history().add(String.valueOf(title), url);
    }

    private static int indexOf(JSONArray list, String url) {
        for (int i = 0; i < list.length(); i++) if (url.equals(list.optJSONArray(i).optString(1))) return i;
        return -1;
    }

    private JSONArray load(String key) {
        try {
            return new JSONArray(prefs.getString(key, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private void save(String key, JSONArray a) {
        prefs.edit().putString(key, a.toString()).apply();
    }

    // ---- misc ----

    private void exitFullscreen() {
        if (customView == null) return;
        fullscreen.removeAllViews(); // the video and our search button
        fullscreen.setVisibility(View.GONE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        customCallback.onCustomViewHidden();
        customView = null;
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_IMAGE && result == RESULT_OK && data != null && data.getData() != null) {
            Uri picked = data.getData();
            new Thread(() -> { // a photo from the cloud may still have to download
                Bitmap b = null;
                try (InputStream in = getContentResolver().openInputStream(picked)) {
                    if (in != null) b = decodeScaled(readAll(in));
                } catch (IOException | RuntimeException ignored) {
                }
                Bitmap got = b;
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    if (got == null) toast("เปิดรูปนี้ไม่ได้");
                    else searchImage(got);
                });
            }).start();
        }
        if (req == REQ_FILE && fileCallback != null) {
            fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            fileCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (pickerBar != null) stopPicker();
        else if (cropLayer != null) closeCrop();
        else if (customView != null) exitFullscreen();
        else if (groupOverlay.getVisibility() == View.VISIBLE) closeGroupSheet();
        else if (selecting) setSelecting(false);
        else if (switcher.getVisibility() == View.VISIBLE) hideSwitcher();
        else if (findBar.getVisibility() == View.VISIBLE) closeFind();
        else if (web.canGoBack()) web.goBack();
        else if (allTabs().contains(openedFrom.get(cur))) closeToOpener(cur); // a tab a link just opened: close it, back to that link's page
        else moveTaskToBack(true); // a kept tab: leave the app, tabs stay open
    }

    private void copy(String text) {
        ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("link", text));
        toast("คัดลอกแล้ว");
    }

    private void hideKeyboard(View v) {
        v.clearFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    // A page's service worker fetches outside any WebView, where shouldInterceptRequest never sees the request.
    // Static, so the worker client doesn't keep a finished activity alive; each new activity sets its own.
    private static void blockInServiceWorkers(Set<String> ads, Set<String> mine) {
        android.webkit.ServiceWorkerController.getInstance().setServiceWorkerClient(new android.webkit.ServiceWorkerClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebResourceRequest req) {
                String host = req.getUrl().getHost();
                if (!isAd(host, ads) && !isAd(host, mine)) return null;
                return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
            }
        });
    }

    private void blocked(String what) {
        toast("บล็อกแล้ว: " + what);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private static boolean isWeb(Uri u) {
        return "http".equals(u.getScheme()) || "https".equals(u.getScheme());
    }

    static String toUrl(String input) {
        String t = input.trim();
        if (t.matches("(?i)https?://.*")) return t;
        if (!t.contains(" ") && t.matches("[^/]+\\.[a-zA-Z]{2,}(/.*)?")) return "https://" + t;
        return "https://www.google.com/search?q=" + Uri.encode(t);
    }

    static boolean isAd(String host, Set<String> list) {
        if (host == null) return false;
        // "popads.net." is the same host as "popads.net"; left as it is, its suffixes would match no entry
        for (String h = PublicSuffix.normalize(host); ; h = h.substring(h.indexOf('.') + 1)) {
            if (list.contains(h)) return true;
            if (h.indexOf('.') < 0) return false;
        }
    }

    // what follows "google." in each domain of https://www.google.com/supported_domains
    private static final Set<String> GOOGLE_DOMAINS = new HashSet<>(java.util.Arrays.asList((
            "com ad ae com.af com.ag al am co.ao com.ar as at com.au az ba com.bd be bf bg com.bh bi bj com.bn com.bo "
            + "com.br bs bt co.bw by com.bz ca cd cf cg ch ci co.ck cl cm cn com.co co.cr com.cu cv com.cy cz de dj dk dm "
            + "com.do dz com.ec ee com.eg es com.et fi com.fj fm fr ga ge gg com.gh com.gi gl gm gr com.gt gy com.hk hn hr "
            + "ht hu co.id ie co.il im co.in iq is it je com.jm jo co.jp co.ke com.kh ki kg co.kr com.kw kz la com.lb li lk "
            + "co.ls lt lu lv com.ly co.ma md me mg mk ml com.mm mn com.mt mu mv mw com.mx com.my co.mz com.na com.ng com.ni "
            + "ne nl no com.np nr nu co.nz com.om com.pa com.pe com.pg com.ph com.pk pl pn com.pr ps pt com.py com.qa ro ru "
            + "rw com.sa com.sb sc se com.sg sh si sk com.sl sn so sm sr st com.sv td tg co.th com.tj tl tm tn to com.tr tt "
            + "com.tw co.tz com.ua co.ug co.uk com.uy co.uz com.vc co.ve co.vi com.vn vu ws rs co.za co.zm co.zw cat").split(" ")));

    // Google's own sites only; google.xyz.tv or google.github.io belong to someone else
    static boolean isGoogle(String host) {
        String site = baseDomain(host);
        return site != null && site.startsWith("google.") && GOOGLE_DOMAINS.contains(site.substring(7));
    }

    static boolean sameSite(String a, String b) {
        return a != null && b != null && baseDomain(a).equals(baseDomain(b));
    }

    // the Public Suffix List, read in onCreate; unit tests set it themselves
    static volatile PublicSuffix psl;

    // Unicode host to punycode the way Chromium does it: UTS #46, nontransitional (see PublicSuffix.toAscii)
    static String uts46(String host) {
        StringBuilder out = new StringBuilder();
        android.icu.text.IDNA.Info info = new android.icu.text.IDNA.Info();
        Uts46.IDNA.nameToASCII(host, out, info);
        if (info.hasErrors()) throw new IllegalArgumentException("not a valid host: " + host);
        return out.toString();
    }

    // loaded on first use, so the unit tests, which run without Android, never touch it
    private static final class Uts46 {
        static final android.icu.text.IDNA IDNA = android.icu.text.IDNA.getUTS46Instance(
                android.icu.text.IDNA.NONTRANSITIONAL_TO_ASCII | android.icu.text.IDNA.NONTRANSITIONAL_TO_UNICODE);
    }

    // The registrable domain: news.sanook.co.th gives sanook.co.th, and a.github.io stays a.github.io because
    // github.io hands out names to anyone. A host with none (an IP address, a bare suffix) stands for itself.
    static String baseDomain(String host) {
        String h = PublicSuffix.normalize(host);
        PublicSuffix list = psl;
        String site = list == null || h == null ? null : list.registrable(h);
        return site != null ? site : h;
    }
}
