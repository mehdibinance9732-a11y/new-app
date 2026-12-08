package ir.harvest;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Capture, probe and floating control. All tree walking and engine work runs on one background thread. */
public class HarvestService extends AccessibilityService {
    public static volatile HarvestService instance;
    public static volatile String overlayError = "";
    private static final int WANTED = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler work;
    private volatile long lastEvent;
    private volatile int scrollEvents, eventCount;

    // Capture-thread state.
    private Engine engine;
    private File session;
    private FileOutputStream journal;
    private String lockedPkg = "";
    private int lastSignature, lastBounds, previousBounds, shownGaps, staleChildren;
    private long lastBeat, lastWalkAt, walkMs, intervalMs;
    private boolean truncated;
    private String windows = "", failure = "", done = "";

    // Overlay (main thread).
    private LinearLayout panel, body;
    private TextView line, preview;
    private Button toggle;
    private WindowManager.LayoutParams params;
    private volatile boolean recording, collapsed;
    private boolean expanded;

    private final Runnable tick = new Runnable() {
        public void run() {
            try {
                step();
            } catch (Throwable t) {
                // Never fail silently: the overlay shows the exception.
                show(Color.RED, "خطای داخلی: " + t, "");
            }
            work.removeCallbacks(this);
            work.postDelayed(this, recording ? 80 : 700);
        }
    };

    @Override
    protected void onServiceConnected() {
        instance = this;
        thread = new HandlerThread("capture");
        thread.start();
        work = new Handler(thread.getLooper());
        overlay();
        work.post(tick);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        lastEvent = SystemClock.uptimeMillis();
        eventCount++;
        if (e.getEventType() == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            scrollEvents++;
        }
    }

    @Override
    public void onInterrupt() {}

    @Override
    public boolean onUnbind(Intent intent) {
        shutdown();
        return false;
    }

    @Override
    public void onDestroy() {
        shutdown();
        super.onDestroy();
    }

    private void shutdown() {
        instance = null;
        recording = false;
        if (thread != null) thread.quitSafely();
        if (panel != null) {
            getSystemService(WindowManager.class).removeView(panel);
            panel = null;
        }
    }

    // ---------------------------------------------------------------- capture

    private static final class Target {
        AccessibilityNodeInfo root;
        String pkg = "";
        int id = -1;
    }

    private Target target() {
        Target best = new Target();
        long bestScore = -1;
        StringBuilder list = new StringBuilder();
        for (AccessibilityWindowInfo w : getWindows()) {
            AccessibilityNodeInfo root = w.getRoot();
            String pkg = root == null || root.getPackageName() == null ? "?" : root.getPackageName().toString();
            Rect b = new Rect();
            w.getBoundsInScreen(b);
            int type = w.getType();
            list.append(type == AccessibilityWindowInfo.TYPE_APPLICATION ? "app" : type == AccessibilityWindowInfo.TYPE_INPUT_METHOD ? "ime"
                    : type == AccessibilityWindowInfo.TYPE_SYSTEM ? "sys" : type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY ? "ovl" : "t" + type)
                    .append(':').append(pkg).append(" L").append(w.getLayer()).append(w.isActive() ? " A" : "").append(w.isFocused() ? " F" : "")
                    .append(root == null ? " root=null" : "").append(' ').append(b.toShortString()).append("; ");
            if (type != AccessibilityWindowInfo.TYPE_APPLICATION || pkg.equals(getPackageName())) continue;
            long score = (long) b.width() * b.height() + (w.isActive() ? 1L << 40 : 0) + (w.isFocused() ? 1L << 39 : 0);
            if (score > bestScore) {
                bestScore = score;
                best.root = root; best.pkg = pkg; best.id = w.getId();
            }
        }
        windows = list.toString();
        if (best.root == null) {
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r != null && r.getPackageName() != null && !r.getPackageName().toString().equals(getPackageName())) {
                best.root = r; best.pkg = r.getPackageName().toString(); best.id = r.getWindowId();
            }
        }
        return best;
    }

    private static String str(CharSequence c) { return c == null ? "" : c.toString(); }

    private void walk(AccessibilityNodeInfo n, int parent, int depth, Frame f) {
        if (f.nodes.size() >= 8000 || depth > 80) { truncated = true; return; }
        Frame.Node x = new Frame.Node();
        Rect b = new Rect();
        n.getBoundsInScreen(b);
        x.parent = parent; x.depth = depth; x.l = b.left; x.t = b.top; x.r = b.right; x.b = b.bottom;
        x.flags = (n.isVisibleToUser() ? Frame.VISIBLE : 0) | (n.isClickable() ? Frame.CLICKABLE : 0) | (n.isCheckable() ? Frame.CHECKABLE : 0)
                | (n.isChecked() ? Frame.CHECKED : 0) | (n.isScrollable() ? Frame.SCROLLABLE : 0) | (n.isSelected() ? Frame.SELECTED : 0)
                | (n.isPassword() ? Frame.PASSWORD : 0) | (n.isImportantForAccessibility() ? Frame.IMPORTANT : 0);
        x.cls = str(n.getClassName());
        if (!n.isPassword()) {
            x.text = str(n.getText());
            x.desc = str(n.getContentDescription());
        }
        // getText() returns the hint while a field shows it; keep it as a hint, not as data.
        x.hint = str(n.getHintText());
        if (n.isShowingHintText()) x.text = "";
        if (Build.VERSION.SDK_INT >= 30) x.state = str(n.getStateDescription());
        x.pane = str(n.getPaneTitle());
        x.id = str(n.getViewIdResourceName());
        AccessibilityNodeInfo.CollectionItemInfo item = n.getCollectionItemInfo();
        if (item != null) { x.row = item.getRowIndex(); x.col = item.getColumnIndex(); }
        AccessibilityNodeInfo.CollectionInfo coll = n.getCollectionInfo();
        if (coll != null) x.rows = coll.getRowCount();
        int me = f.nodes.size();
        f.nodes.add(x);
        int count = n.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c == null) staleChildren++;
            else walk(c, me, depth + 1, f);
        }
    }

    private Frame snapshot(Target t) {
        Frame f = new Frame();
        f.time = System.currentTimeMillis();
        f.pkg = t.pkg;
        f.win = t.id;
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(m);
        f.w = m.widthPixels;
        f.h = m.heightPixels;
        staleChildren = 0;
        truncated = false;
        int before = scrollEvents;
        long start = SystemClock.uptimeMillis();
        if (t.root != null) {
            // Cached nodes can lag behind a fast scroll.
            if (Build.VERSION.SDK_INT >= 33 && recording) clearCache();
            t.root.refresh();
            walk(t.root, -1, 0, f);
        }
        walkMs = SystemClock.uptimeMillis() - start;
        f.moving = scrollEvents != before;
        return f;
    }

    private static int signature(Frame f) {
        int h = f.pkg.hashCode();
        for (Frame.Node n : f.nodes) if (n.is(Frame.VISIBLE) && (n.content().length() > 0 || n.is(Frame.CHECKABLE)))
            h = 31 * (31 * h + n.content().hashCode()) + (n.flags & (Frame.CHECKED | Frame.SELECTED));
        return h;
    }

    private void step() {
        long now = SystemClock.uptimeMillis();
        if (now - lastBeat > 5000) {
            lastBeat = now;
            getSharedPreferences("h", MODE_PRIVATE).edit().putLong("beat", System.currentTimeMillis()).apply();
        }
        // Collapsed and idle: do not walk other apps' trees at all.
        if (collapsed && !recording) return;
        Target t = target();
        Frame f = snapshot(t);
        if (recording) {
            intervalMs = lastWalkAt == 0 ? 0 : now - lastWalkAt;
            lastWalkAt = now;
        }

        int text = 0, descOnly = 0, other = 0, important = 0, items = 0, collRows = -1;
        StringBuilder marks = new StringBuilder();
        for (Frame.Node n : f.nodes) {
            if (n.is(Frame.IMPORTANT)) important++;
            if (n.row >= 0) items++;
            if (n.rows >= 0) collRows = Math.max(collRows, n.rows);
            marks.append(n.cls.contains("Flutter") ? "F" : n.cls.contains("SurfaceView") || n.cls.contains("TextureView") || n.cls.contains("Unity") ? "S" : n.cls.contains("WebView") ? "W" : "");
            if (!n.is(Frame.VISIBLE) || n.content().length() == 0) continue;
            text++;
            if (n.text.trim().length() == 0) { if (n.desc.trim().length() > 0) descOnly++; else other++; }
        }

        String classes = marks.toString();
        AccessibilityServiceInfo info = getServiceInfo();
        int granted = info == null ? 0 : info.flags;
        boolean canRead = info != null && (info.getCapabilities() & AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT) != 0;

        boolean paused = recording && lockedPkg.length() > 0 && !t.pkg.equals(lockedPkg);
        if (recording && !paused && text > 0) record(f);

        int color = Color.GREEN;
        String verdict = "هدف " + text + " نود متنی دارد";
        if (info == null) { color = Color.RED; verdict = "سرویس وصل نیست (serviceInfo=null)؛ دسترس‌پذیری را خاموش و روشن کنید"; }
        else if (!canRead) { color = Color.RED; verdict = "canRetrieveWindowContent داده نشده؛ سرویس را خاموش و روشن کنید"; }
        else if (t.root == null && windows.length() == 0) { color = Color.RED; verdict = "هیچ پنجره‌ای گزارش نشد (flagRetrieveInteractiveWindows یا محدودیت دستگاه)"; }
        else if (t.root == null) { color = Color.YELLOW; verdict = "root=null: پنجره‌ی برنامه‌ی هدف پیدا نشد؛ برنامه‌ی هدف را جلو بیاورید"; }
        else if (text == 0) {
            color = Color.RED;
            String why = classes.contains("F") ? "Flutter بدون semantics" : classes.contains("S") ? "رسم روی Surface/canvas (بازی یا رندر اختصاصی)"
                    : classes.contains("W") ? "WebView هنوز درخت نداده؛ صفحه را کمی اسکرول کنید"
                    : f.nodes.size() <= 2 ? "درخت خالی/هرس‌شده (Compose بدون semantics، یا محافظت accessibilityDataSensitive در Android 14+)"
                    : "نودها متن ندارند (canvas یا آیکنی)";
            verdict = "0 text nodes: accessibility این صفحه را نمی‌خواند — " + why;
        } else if ((granted & WANTED) != WANTED) { color = Color.YELLOW; verdict += "؛ ولی پرچم‌های داده‌نشده=0x" + Integer.toHexString(WANTED & ~granted); }

        Dataset d = recording && engine != null ? engine.current : null;
        if (paused) { color = Color.YELLOW; verdict = "مکث: ضبط قفل روی " + lockedPkg + " است"; }
        if (recording && !paused && text > 0 && (d == null || d.rowCount() == 0)) { color = Color.YELLOW; verdict += "؛ هنوز ردیفی تشخیص داده نشده — Dump بزنید"; }

        StringBuilder rows = new StringBuilder();
        String look = "";
        if (d != null) {
            rows.append(d.rowCount()).append(d.expected >= 0 ? "/" + d.expected : "").append(" برگه ").append(engine.sets.size());
            int gaps = Math.max(0, d.segments.size() - 1);
            if (gaps > 0) {
                color = Color.RED;
                List<Dataset.Row> a = d.segments.get(d.segments.size() - 2), b = d.segments.get(d.segments.size() - 1);
                look = "⚠ " + gaps + " شکاف. برگرد به بعد از «" + d.label(Dataset.last(a)) + "» تا «" + d.label(b.get(0)) + "» و آهسته رد شو\n";
            }
            if (gaps > shownGaps) {
                Vibrator v = getSystemService(Vibrator.class);
                if (v != null) v.vibrate(VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE));
            }
            shownGaps = gaps;
            if (!d.segments.isEmpty()) {
                List<Dataset.Row> s = d.segments.get(d.segments.size() - 1);
                for (int i = Math.max(0, s.size() - 2); i < s.size(); i++) {
                    StringBuilder one = new StringBuilder();
                    for (Dataset.Val v : s.get(i).v.values()) one.append(v.norm).append(" | ");
                    look += (one.length() > 90 ? one.substring(0, 90) : one.toString()) + "\n";
                }
            }
        }
        if (failure.length() > 0) { color = Color.RED; verdict = failure; }
        if (!recording && done.length() > 0) look = done;

        String age = lastEvent == 0 ? "هیچ" : (now - lastEvent) / 1000 + "s";
        String shortPkg = t.pkg.substring(t.pkg.lastIndexOf('.') + 1);
        String status = (recording ? "● " : "○ ") + verdict + " | ردیف " + (rows.length() == 0 ? "0" : rows)
                + " | bound flags=0x" + Integer.toHexString(granted) + (canRead ? " read✓" : " read✗") + " | " + shortPkg
                + " | win " + getWindows().size() + " | nodes " + f.nodes.size() + " text " + text + " | ev " + age + " | " + walkMs + "ms";
        if (expanded) {
            status += "\nrequested=0x" + Integer.toHexString(WANTED) + " granted=0x" + Integer.toHexString(granted)
                    + " notificationTimeout=" + (info == null ? -1 : info.notificationTimeout) + " events=" + eventCount + " scrollEvents=" + scrollEvents
                    + "\ncontentDescription-only=" + descOnly + " hint/state-only=" + other + " important=" + important + "/" + f.nodes.size()
                    + "\ncollectionRows=" + collRows + " itemInfo=" + items + " nullChildren=" + staleChildren + (truncated ? " TRUNCATED" : "")
                    + " sample interval=" + intervalMs + "ms"
                    + "\nrootInActiveWindow=" + (getRootInActiveWindow() == null ? "null" : "ok") + "\n" + windows;
        }
        if (truncated) { color = Color.RED; status = "⚠ درخت بزرگ‌تر از حد بود و بریده شد | " + status; }
        show(color, status, look);
    }

    private void record(Frame f) {
        int sig = signature(f), bounds = 1;
        for (Frame.Node n : f.nodes) if (n.is(Frame.VISIBLE)) bounds = 31 * (31 * bounds + n.t) + n.b;
        // New text, or the same text settled at a new position (a clipped last card now fully in view).
        boolean settled = bounds == previousBounds && bounds != lastBounds;
        previousBounds = bounds;
        if (sig == lastSignature && !settled) return;
        lastSignature = sig;
        lastBounds = bounds;
        if (lockedPkg.length() == 0) lockedPkg = f.pkg;
        try {
            StringBuilder s = new StringBuilder();
            f.write(s);
            journal.write(Store.utf8(s.toString()));
            journal.flush();
            failure = "";
        } catch (IOException e) {
            failure = "نوشتن روی دیسک ناموفق (فضای خالی؟): " + e.getMessage();
        }
        engine.add(f);
    }

    private static String stamp() { return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()); }

    private void start() {
        try {
            Target t = target();
            session = new File(getFilesDir(), "sessions/" + stamp());
            if (!session.mkdirs()) throw new IOException("mkdir " + session);
            journal = new FileOutputStream(new File(session, "journal.txt"), true);
            journal.write(Store.utf8(Frame.HEADER));
            engine = new Engine();
            lockedPkg = t.pkg;
            lastSignature = 0; shownGaps = 0; lastWalkAt = 0;
            failure = ""; done = "";
            recording = true;
        } catch (IOException e) {
            failure = "شروع ناموفق: " + e.getMessage();
        }
    }

    private void stop() {
        // One last sample so that whatever is on screen at the moment of Stop is included.
        Target last = target();
        if (journal != null && last.pkg.equals(lockedPkg)) {
            try {
                lastSignature = 0;
                Frame f = snapshot(last);
                if (!f.nodes.isEmpty()) record(f);
            } catch (RuntimeException e) {
                failure = "نمونه‌ی آخر گرفته نشد: " + e;
            }
        }
        recording = false;
        long t0 = SystemClock.uptimeMillis();
        try {
            journal.close();
            Profile p = Profile.load(Store.read(new File(getFilesDir(), "profiles.txt")));
            List<File> files = Store.export(engine, p, session);
            if (files.isEmpty()) done = "هیچ ردیفی ثبت نشد. روی همان صفحه Dump بزنید و فایل را بفرستید.";
            else {
                StringBuilder s = new StringBuilder("✔ " + files.size() + " فایل در " + (SystemClock.uptimeMillis() - t0) + "ms آماده شد (دکمه‌ی «فایل‌ها»)\n");
                for (Export.Table x : Export.tables(engine, p)) s.append(x.name).append(": ").append(x.rows.size()).append(" ردیف — ").append(x.status).append('\n');
                done = s.toString();
            }
        } catch (Throwable e) {
            done = "خروجی ناموفق: " + e + " (داده‌ی خام در ژورنال سالم است)";
        }
    }

    private void newSheet() {
        if (!recording) return;
        try { journal.write(Store.utf8("S\n")); } catch (IOException e) { failure = "نوشتن ناموفق: " + e.getMessage(); }
        engine.newSheet();
        lastSignature = 0;
    }

    private void dump() {
        try {
            Target t = target();
            Frame f = snapshot(t);
            AccessibilityServiceInfo info = getServiceInfo();
            StringBuilder s = new StringBuilder(Frame.HEADER);
            s.append("# device ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" sdk ").append(Build.VERSION.SDK_INT).append('\n');
            s.append("# service ").append(info == null ? "null" : "flags=0x" + Integer.toHexString(info.flags) + " capabilities=" + info.getCapabilities() + " notificationTimeout=" + info.notificationTimeout).append('\n');
            s.append("# windows ").append(windows).append('\n');
            s.append("# target ").append(t.pkg).append(" nodes=").append(f.nodes.size()).append(" nullChildren=").append(staleChildren).append(" walkMs=").append(walkMs).append(" truncated=").append(truncated).append('\n');
            Layout.Page p = Layout.analyze(f);
            s.append("# layout mode=").append(p.mode).append(" items=").append(p.items.size()).append(" table=").append(p.table).append(" scrollContainer=").append(p.scrolling).append('\n');
            f.write(s);
            File dir = new File(getFilesDir(), "dumps");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("mkdir");
            File out = new File(dir, "dump-" + stamp() + ".txt");
            Store.write(out, Store.utf8(s.toString()));
            done = "✔ Dump ذخیره شد: " + out.getName() + " (" + f.nodes.size() + " نود). با «فایل‌ها» ارسالش کنید.\n";
        } catch (Throwable e) {
            done = "Dump ناموفق: " + e;
        }
    }

    // ---------------------------------------------------------------- overlay

    private void guarded(final Runnable r) {
        work.post(new Runnable() {
            public void run() {
                try { r.run(); } catch (Throwable t) { failure = "خطای داخلی: " + t; }
            }
        });
    }

    private Button button(LinearLayout row, String label, View.OnClickListener on) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(12);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnClickListener(on);
        row.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return b;
    }

    private void overlay() {
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xE6101418);
        panel.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        line = new TextView(this);
        line.setTextSize(11);
        line.setTextColor(Color.WHITE);
        line.setPadding(16, 8, 16, 8);
        line.setText("Harvest…");
        panel.addView(line);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        preview = new TextView(this);
        preview.setTextSize(11);
        preview.setTextColor(0xFFB0BEC5);
        preview.setPadding(16, 0, 16, 0);
        preview.setMaxLines(4);
        body.addView(preview);
        LinearLayout row = new LinearLayout(this);
        toggle = button(row, "شروع", new View.OnClickListener() {
            public void onClick(View v) {
                final boolean on = recording;
                guarded(new Runnable() { public void run() { if (on) stop(); else start(); } });
                toggle.setText(on ? "شروع" : "توقف");
            }
        });
        button(row, "برگه نو", new View.OnClickListener() {
            public void onClick(View v) { guarded(new Runnable() { public void run() { newSheet(); } }); }
        });
        button(row, "Dump", new View.OnClickListener() {
            public void onClick(View v) { guarded(new Runnable() { public void run() { dump(); } }); }
        });
        button(row, "فایل‌ها", new View.OnClickListener() {
            public void onClick(View v) { startActivity(new Intent(HarvestService.this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        });
        button(row, "جزئیات", new View.OnClickListener() {
            public void onClick(View v) { expanded = !expanded; line.setMaxLines(expanded ? 30 : 3); }
        });
        body.addView(row);
        panel.addView(body);
        line.setMaxLines(3);
        params = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP;
        // Drag the status text to move the panel; tap it to collapse to one strip.
        line.setOnTouchListener(new View.OnTouchListener() {
            private float downY;
            private int startY;
            private boolean moved;
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) { downY = e.getRawY(); startY = params.y; moved = false; }
                else if (e.getAction() == MotionEvent.ACTION_MOVE && (moved || Math.abs(e.getRawY() - downY) > 20)) {
                    moved = true;
                    params.y = Math.max(0, startY + (int) (e.getRawY() - downY));
                    if (panel != null) getSystemService(WindowManager.class).updateViewLayout(panel, params);
                } else if (e.getAction() == MotionEvent.ACTION_UP && !moved) {
                    collapsed = !collapsed;
                    body.setVisibility(collapsed ? View.GONE : View.VISIBLE);
                    line.setMaxLines(collapsed ? 1 : expanded ? 30 : 3);
                }
                return true;
            }
        });
        try {
            getSystemService(WindowManager.class).addView(panel, params);
            overlayError = "";
        } catch (RuntimeException e) {
            overlayError = "نمایش دکمه‌ی شناور ناموفق: " + e;
            panel = null;
        }
    }

    private void show(final int color, final String status, final String look) {
        ui.post(new Runnable() {
            public void run() {
                if (panel == null) return;
                line.setTextColor(color == Color.RED ? 0xFFFF6E6E : color == Color.YELLOW ? 0xFFFFD54F : 0xFF69F0AE);
                line.setText(status);
                preview.setText(look);
                toggle.setText(recording ? "توقف" : "شروع");
            }
        });
    }
}
