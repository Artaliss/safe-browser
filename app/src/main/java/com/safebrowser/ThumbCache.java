package com.safebrowser;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.util.LruCache;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

// Tab snapshots for the switcher, by tab id. About maxBytes of them stay in memory and the rest wait in a
// folder as WebP, so a hundred tabs don't hold a hundred bitmaps and cards keep their pictures across
// restarts. Call it from the main thread only; file work goes to io, one job at a time in order, so a
// delete queued after a write always wins.
final class ThumbCache {
    private final File dir;
    private final Executor io;
    private final Handler ui;
    private final LruCache<Long, Bitmap> mem;
    private final Set<Long> unsaved = new HashSet<>(); // in memory, not in the folder yet
    private final Set<Long> saved = new HashSet<>(); // in the folder, or queued to be written there
    private final Set<Long> loading = new HashSet<>();
    private final Map<Long, Integer> versions = new HashMap<>();

    ThumbCache(File dir, int maxBytes, Executor io, Handler ui) {
        this.dir = dir;
        this.io = io;
        this.ui = ui;
        mem = new LruCache<Long, Bitmap>(maxBytes) {
            @Override
            protected int sizeOf(Long id, Bitmap b) {
                return b.getAllocationByteCount();
            }

            @Override
            protected void entryRemoved(boolean evicted, Long id, Bitmap old, Bitmap now) {
                if (evicted && unsaved.remove(id)) write(id, old);
            }
        };
    }

    private File file(long id) {
        return new File(dir, Long.toString(id, 36) + ".webp");
    }

    // memory only; see load
    Bitmap get(long id) {
        return mem.get(id);
    }

    // goes up each time the tab's snapshot in memory is replaced or read back, so its card knows to redraw
    int version(long id) {
        Integer v = versions.get(id);
        return v == null ? 0 : v;
    }

    void put(long id, Bitmap b) {
        loading.remove(id); // a fresh snapshot beats one still being read
        mem.put(id, b);
        unsaved.add(id);
        versions.put(id, version(id) + 1);
    }

    // Reads the tab's snapshot back from the folder, if it is there; done runs once it is in memory.
    void load(long id, Runnable done) {
        if (!saved.contains(id) || !loading.add(id)) return;
        File f = file(id);
        io.execute(() -> {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565; // opaque, so half the memory costs nothing
            Bitmap b = f.exists() ? BitmapFactory.decodeFile(f.getPath(), o) : null;
            ui.post(() -> {
                if (!loading.remove(id)) return; // removed, or a new snapshot came first
                if (b == null) {
                    saved.remove(id);
                    return;
                }
                mem.put(id, b);
                versions.put(id, version(id) + 1);
                done.run();
            });
        });
    }

    private void write(long id, Bitmap b) {
        saved.add(id);
        File out = file(id);
        io.execute(() -> {
            File tmp = new File(dir, out.getName() + ".tmp");
            dir.mkdirs();
            boolean ok;
            try (FileOutputStream f = new FileOutputStream(tmp)) {
                ok = b.compress(Build.VERSION.SDK_INT >= 30 ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP, 70, f);
            } catch (IOException e) {
                ok = false;
            }
            if (!ok || !tmp.renameTo(out)) tmp.delete();
        });
    }

    void remove(long id) {
        unsaved.remove(id);
        loading.remove(id);
        saved.remove(id);
        versions.remove(id);
        mem.remove(id);
        File f = file(id);
        io.execute(f::delete);
    }

    void clear() {
        unsaved.clear();
        loading.clear();
        saved.clear();
        versions.clear();
        mem.evictAll();
        io.execute(() -> {
            File[] all = dir.listFiles();
            if (all != null) for (File f : all) f.delete();
        });
    }

    // writes what is only in memory, e.g. before the app goes to the background
    void flush() {
        for (Map.Entry<Long, Bitmap> e : mem.snapshot().entrySet())
            if (unsaved.remove(e.getKey())) write(e.getKey(), e.getValue());
    }

    // for low memory: everything goes to the folder and memory keeps nothing
    void trim() {
        mem.evictAll(); // entryRemoved writes what isn't saved yet
    }

    // Deletes the files of tabs that no longer exist and notes which tabs have one; done runs after that.
    void keepOnly(Set<Long> ids, Runnable done) {
        Set<Long> keep = new HashSet<>(ids);
        io.execute(() -> {
            Set<Long> found = new HashSet<>();
            File[] all = dir.listFiles();
            if (all != null) for (File f : all) {
                String n = f.getName();
                Long id = null;
                try {
                    if (n.endsWith(".webp")) id = Long.parseLong(n.substring(0, n.length() - 5), 36);
                } catch (NumberFormatException ignored) {
                }
                if (id != null && keep.contains(id)) found.add(id);
                else f.delete();
            }
            ui.post(() -> {
                saved.addAll(found);
                done.run();
            });
        });
    }

    // What a card shows for a tab without a snapshot: the site's name on a plain tile, drawn straight onto
    // the card, so it costs no bitmap.
    static final class SiteTile extends Drawable {
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint();
        private String name = "";

        SiteTile(int background, int text) {
            fill.setColor(background);
            ink.setColor(text);
            ink.setTextAlign(Paint.Align.CENTER);
        }

        void setName(String n) {
            if (n.equals(name)) return;
            name = n;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas c) {
            Rect r = getBounds();
            c.drawRect(r, fill);
            // about the size the old 300x400 picture gave it, smaller when the name is too long to fit
            float size = r.width() * 0.093f;
            ink.setTextSize(size);
            float w = ink.measureText(name);
            if (w > r.width() * 0.9f) ink.setTextSize(size * r.width() * 0.9f / w);
            c.drawText(name, r.exactCenterX(), r.exactCenterY() - (ink.ascent() + ink.descent()) / 2, ink);
        }

        @Override
        public void setAlpha(int alpha) {
            fill.setAlpha(alpha);
            ink.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter f) {
            fill.setColorFilter(f);
            ink.setColorFilter(f);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }
}
