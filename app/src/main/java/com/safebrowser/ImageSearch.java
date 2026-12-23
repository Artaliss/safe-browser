package com.safebrowser;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.Gravity;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

import static com.safebrowser.Hosts.isGoogle;
import static com.safebrowser.Urls.isWeb;

// Search by image: crop part of the page or of a fullscreen video, or pick a picture, and send it to Google Lens or
// Bing; a long-pressed image is fetched with the page's cookies first.
final class ImageSearch {
    private final MainActivity act;

    ImageSearch(MainActivity act) {
        this.act = act;
    }

    View cropLayer;

    // ---- search by image: find where a picture or video frame comes from ----

    final Set<Tab> lensExact = new HashSet<>();
    private static final int TIMEOUT_MS = 15_000; // to fetch a picture from its URL
    private static final int MAX_DOWNLOAD = 20 << 20; // bytes; a bigger picture is refused
    private static final int MAX_SIDE = 2048; // px; bigger pictures are decoded at a fraction of their size
    private static final int JPEG_QUALITY = 80; // for the copy sent to Lens or Bing

    void chooseImageSearch() {
        new AlertDialog.Builder(act)
                .setTitle(R.string.image_search)
                .setItems(new String[]{act.getString(R.string.image_crop), act.getString(R.string.image_upload)}, (d, i) -> {
                    if (i == 0) startCrop();
                    else pickImage();
                })
                .show();
    }

    private void pickImage() {
        try {
            act.startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE), MainActivity.REQ_IMAGE);
        } catch (ActivityNotFoundException e) {
            act.toast(R.string.image_no_picker);
        }
    }

    private void startCrop() {
        act.hideKeyboard(act.bar);
        captureScreen(act.web, this::showCrop);
    }

    // Copies what is actually on screen. A software draw() of a WebView leaves playing video black,
    // because video is composited on the GPU; PixelCopy reads the real frame instead.
    void captureScreen(View target, Consumer<Bitmap> done) {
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
        PixelCopy.request(act.getWindow(), new Rect(at[0], at[1], at[0] + target.getWidth(), at[1] + target.getHeight()), shot, r -> {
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
    void showCrop(Bitmap shot) {
        closeCrop();
        float d = act.getResources().getDisplayMetrics().density;
        CropView crop = new CropView(act, shot);
        LinearLayout layer = new LinearLayout(act);
        layer.setOrientation(LinearLayout.VERTICAL);
        layer.setBackgroundColor(0xFF000000);
        layer.setClickable(true);
        TextView hint = new TextView(act);
        hint.setText(R.string.image_crop_hint);
        hint.setTextColor(0xFFFFFFFF);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, Math.round(14 * d), 0, Math.round(14 * d));
        layer.addView(hint, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        layer.addView(crop, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout buttons = new LinearLayout(act);
        Button cancel = new Button(act), go = new Button(act);
        cancel.setText(R.string.cancel);
        go.setText(R.string.image_crop_search);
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
        ((ViewGroup) act.findViewById(android.R.id.content)).addView(layer,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    void closeCrop() {
        if (cropLayer == null) return;
        ((ViewGroup) cropLayer.getParent()).removeView(cropLayer);
        cropLayer = null;
    }

    // A picture the user chose to search with (see pickImage).
    void imagePicked(Uri picked) {
        new Thread(() -> { // a photo from the cloud may still have to download
            Bitmap b = null;
            try (InputStream in = act.getContentResolver().openInputStream(picked)) {
                if (in != null) b = decodeScaled(readAll(in));
            } catch (IOException | RuntimeException ignored) {
            }
            Bitmap got = b;
            act.runOnUiThread(() -> {
                if (act.isDestroyed()) return;
                if (got == null) act.toast(R.string.image_open_failed);
                else searchImage(got);
            });
        }).start();
    }

    // Long-pressed image: fetch it ourselves (with the page's cookies) so the search gets the actual pixels,
    // which also works for images the search engine can't download on its own.
    void searchImageUrl(String imageUrl, String referer) {
        act.toast(R.string.image_loading);
        String ua = act.web.getSettings().getUserAgentString();
        String cookie = CookieManager.getInstance().getCookie(imageUrl);
        Group g = act.tabs.groupOf(act.cur);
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
                    c.setConnectTimeout(TIMEOUT_MS);
                    c.setReadTimeout(TIMEOUT_MS);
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
                act.onUi(() -> searchImage(b));
            } catch (IOException | RuntimeException e) {
                act.onUi(() -> act.tabs.newTab("https://lens.google.com/uploadbyurl?url=" + Uri.encode(imageUrl), g, true));
            }
        }).start();
    }

    // The picture is shrunk and encoded on a worker thread; the choice opens once that is done.
    private void searchImage(Bitmap b) {
        new AlertDialog.Builder(act)
                .setTitle(R.string.image_search_with)
                .setItems(new String[]{
                        act.getString(R.string.image_lens_exact),
                        act.getString(R.string.image_lens_similar),
                        act.getString(R.string.image_bing)}, (d, i) -> new Thread(() -> {
                    String b64 = jpegBase64(b);
                    act.runOnUiThread(() -> {
                        if (act.isDestroyed()) return;
                        if (i == 2) bingUpload(b64);
                        else lensUpload(b64, i == 0);
                    });
                }).start())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static String jpegBase64(Bitmap b) {
        float scale = Math.min(1f, 1600f / Math.max(b.getWidth(), b.getHeight()));
        if (scale < 1f) b = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * scale), Math.round(b.getHeight() * scale), true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out);
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    // Uploads the picture to Lens the same way lens.google.com's own upload does: a multipart form with
    // field encoded_image. Lens redirects to its visual matches (udm=26); exact mode swaps that for udm=48.
    private void lensUpload(String b64, boolean exact) {
        String html = "<!doctype html><meta name=viewport content='width=device-width'><body style='font-family:sans-serif;padding:24px'>"
                + act.getString(R.string.image_sending) + "<form id=f method=post enctype='multipart/form-data' "
                + "action='https://lens.google.com/v3/upload?hl=th&st=" + System.currentTimeMillis() + "'>"
                + "<input type=file name=encoded_image id=i hidden></form><script>"
                + "var s=atob('" + b64 + "'),a=new Uint8Array(s.length);for(var k=0;k<s.length;k++)a[k]=s.charCodeAt(k);"
                + "var t=new DataTransfer();t.items.add(new File([a],'image.jpg',{type:'image/jpeg'}));"
                + "document.getElementById('i').files=t.files;document.getElementById('f').submit();</script>";
        Tab t = act.tabs.newTab("about:blank", act.tabs.groupOf(act.cur), true);
        if (exact) lensExact.add(t);
        t.view.loadDataWithBaseURL("https://lens.google.com/", html, "text/html", "utf-8", null);
    }

    // Lens's redirect lands on visual matches; for exact mode reopen the same result on the exact-match tab.
    boolean lensExactTab(WebView view, String url) {
        Tab t = act.tabs.tabOf.get(view);
        if (!lensExact.contains(t) || url == null || !url.contains("udm=26")) return false;
        Uri u = Uri.parse(url);
        if (!isGoogle(u.getHost()) || !"/search".equals(u.getPath())) return false;
        lensExact.remove(t);
        view.post(() -> view.loadUrl(url.replace("udm=26", "udm=48")));
        return true;
    }

    // Bing Visual Search takes the image as a base64 form field
    private void bingUpload(String b64) {
        act.tabs.newTab("about:blank", act.tabs.groupOf(act.cur), true).view.postUrl("https://www.bing.com/images/search?view=detailv2&iss=sbiupload", ("imageBin=" + Uri.encode(b64)).getBytes());
    }

    // at most 20 MB, so a huge file or an endless download can't run the app out of memory
    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) {
            if (out.size() + n > MAX_DOWNLOAD) throw new IOException("image too big");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    // decodes at most ~MAX_SIDE px on the long side so huge images don't run out of memory
    private static Bitmap decodeScaled(byte[] bytes) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / sample > MAX_SIDE) sample *= 2;
        BitmapFactory.Options real = new BitmapFactory.Options();
        real.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, real);
    }
}
