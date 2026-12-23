package com.safebrowser;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.webkit.WebView;

import java.net.URISyntaxException;

import static com.safebrowser.Hosts.siteOf;
import static com.safebrowser.Urls.isWeb;

// Links into other apps: tel:, mailto:, sms:, geo:, market:, intent: and any scheme an app claims. One opens only
// after a tap in the tab and a question that names the app or what will happen; a page can't send the user out of
// the app on its own. AppLinks decides the kinds and the rules.
final class ExternalLinks {
    private final MainActivity act;
    private AlertDialog ask;

    ExternalLinks(MainActivity act) {
        this.act = act;
    }

    private static final int MAX_SHOWN = 200; // characters of the link shown in the question
    private static final int GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;

    // A tab (view, showing tab) is headed for a link that is not http or https. True when this took care of it: it
    // asks, sends an intent: link that wraps a web address to the guard, or quietly drops it while a question is up.
    // False when the caller blocks it as before: no tap, a scheme that never leaves the app, or a link that won't parse.
    boolean open(WebView view, Tab tab, Uri to, boolean gesture) {
        String url = to.toString();
        AppLinks.Kind kind = AppLinks.kind(url);
        if (kind == AppLinks.Kind.REFUSE || tab == null) return false;
        if (!AppLinks.mayAsk(gesture, act.fingers.fingerSites(tab) != null)) return false;
        if (ask != null && ask.isShowing()) return true; // one question at a time
        Intent intent = intentFor(url, kind);
        if (intent == null) return false;
        String fallback = kind == AppLinks.Kind.INTENT ? AppLinks.webFallback(intent.getStringExtra("browser_fallback_url")) : null;
        Uri data = intent.getData();
        if (kind == AppLinks.Kind.INTENT && intent.getPackage() == null && data != null && isWeb(data)) {
            // intent://site/page#Intent;scheme=https;end only wraps a web page, so it opens here, through the guard
            web(view, tab, data.toString());
            return true;
        }
        String app = appName(intent);
        String target = AppLinks.target(url);
        String title;
        switch (kind) {
            case CALL:
                title = target.isEmpty() ? act.getString(R.string.ext_call_blank) : act.getString(R.string.ext_call, target);
                break;
            case EMAIL:
                title = target.isEmpty() ? act.getString(R.string.ext_email_blank) : act.getString(R.string.ext_email, target);
                break;
            case SMS:
                title = target.isEmpty() ? act.getString(R.string.ext_sms_blank) : act.getString(R.string.ext_sms, target);
                break;
            case MAP:
                title = target.isEmpty() ? act.getString(R.string.ext_map_blank) : act.getString(R.string.ext_map, target);
                break;
            case STORE:
                title = act.getString(R.string.ext_store);
                break;
            default:
                title = app != null ? act.getString(R.string.ext_app_named, app) : act.getString(R.string.ext_app);
        }
        StringBuilder msg = new StringBuilder();
        if (app != null && kind != AppLinks.Kind.INTENT && kind != AppLinks.Kind.APP)
            msg.append(act.getString(R.string.ext_with, app)).append("\n");
        String site = siteOf(view.getUrl());
        msg.append(site.isEmpty() ? act.getString(R.string.ext_asks_blank) : act.getString(R.string.ext_asks, site));
        msg.append("\n\n").append(Urls.cap(url, MAX_SHOWN));
        ask = new AlertDialog.Builder(act)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton(R.string.ext_open, (d, i) -> launch(view, tab, intent, fallback))
                .setNegativeButton(R.string.cancel, null)
                .show();
        return true;
    }

    // The link as an intent that only apps meant for links from a browser can take, with nothing that would reach
    // into this app: no component or selector picked by the page, no URI grants, no file: or content: data.
    private Intent intentFor(String url, AppLinks.Kind kind) {
        Intent i;
        try {
            i = kind == AppLinks.Kind.INTENT ? Intent.parseUri(url, Intent.URI_INTENT_SCHEME) : new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        } catch (URISyntaxException | RuntimeException e) {
            return null;
        }
        i.addCategory(Intent.CATEGORY_BROWSABLE);
        i.setComponent(null);
        i.setSelector(null);
        i.setClipData(null);
        i.removeFlags(GRANTS);
        Uri data = i.getData();
        String scheme = data == null ? null : data.getScheme();
        if ("file".equalsIgnoreCase(scheme) || "content".equalsIgnoreCase(scheme)) return null;
        if (act.getPackageName().equals(i.getPackage())) return null;
        return i;
    }

    // The app that would take the intent, when Android lets this app see it (see <queries> in the manifest); null
    // when it is unknown or when Android would ask which app to use.
    private String appName(Intent i) {
        PackageManager pm = act.getPackageManager();
        try {
            ResolveInfo r = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
            if (r != null && r.activityInfo != null && !"android".equals(r.activityInfo.packageName)
                    && !act.getPackageName().equals(r.activityInfo.packageName)) {
                CharSequence label = r.loadLabel(pm);
                if (label != null && label.length() > 0) return label.toString();
            }
            String pkg = i.getPackage();
            if (pkg != null) return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
        }
        return null;
    }

    // "เปิด": the app, or when none takes it, the web page the link named for that case.
    private void launch(WebView view, Tab tab, Intent intent, String fallback) {
        try {
            act.startActivity(intent);
        } catch (RuntimeException e) { // no app for it, or one that refuses links from outside
            if (fallback != null) web(view, tab, fallback);
            else act.toast(R.string.ext_no_app);
        }
    }

    // A web address a link into an app stood for. The page chose it, so it goes through the guard like a jump by
    // script: it goes ahead without a question when it stays on the page's site, and otherwise the guard asks first.
    private void web(WebView view, Tab tab, String url) {
        if (tab.view != view || !act.tabs.allTabs().contains(tab)) return; // closed or asleep since
        act.guard.checkJump(view, url, true);
    }
}
