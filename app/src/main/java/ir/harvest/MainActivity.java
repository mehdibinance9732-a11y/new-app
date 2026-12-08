package ir.harvest;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Onboarding, health checks, saved sessions, column fixes, preview and sharing. */
public class MainActivity extends Activity {
    private LinearLayout box;
    private File open;
    private Engine engine;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        box.setPadding(32, 32, 32, 64);
        ScrollView s = new ScrollView(this);
        s.addView(box);
        setContentView(s);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (open == null) home(); else detail();
    }

    @Override
    public void onBackPressed() {
        if (open != null) { open = null; engine = null; home(); }
        else super.onBackPressed();
    }

    private TextView text(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextIsSelectable(true);
        t.setPadding(0, 8, 0, 8);
        box.addView(t);
        return t;
    }

    private void button(String label, final Runnable r) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        box.addView(b);
    }

    private void go(final String action, final boolean withPackage) {
        try {
            Intent i = new Intent(action);
            if (withPackage) i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (RuntimeException e) {
            toast("این صفحه روی دستگاه شما باز نشد؛ از تنظیمات دستی بروید");
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private static File[] list(File dir) {
        File[] f = dir.listFiles();
        if (f == null) return new File[0];
        Arrays.sort(f, Collections.reverseOrder());
        return f;
    }

    private void home() {
        box.removeAllViews();
        text("Harvest", 24);
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean on = enabled != null && enabled.contains(getPackageName() + "/");
        boolean bound = HarvestService.instance != null;
        long beat = getSharedPreferences("h", MODE_PRIVATE).getLong("beat", 0);
        boolean exempt = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        text((on ? "✔" : "✘") + " دسترس‌پذیری در تنظیمات: " + (on ? "روشن" : "خاموش") + "\n"
                + (bound ? "✔ سرویس وصل است" : on ? "✘ روشن است ولی وصل نیست (سیستم آن را کشته): یک‌بار خاموش و روشن کنید" : "✘ سرویس وصل نیست") + "\n"
                + "آخرین ضربان سرویس: " + (beat == 0 ? "هرگز" : (System.currentTimeMillis() - beat) / 1000 + " ثانیه پیش") + "\n"
                + (exempt ? "✔ بهینه‌سازی باتری برای Harvest خاموش است" : "⚠ بهینه‌سازی باتری روشن است")
                + (HarvestService.overlayError.length() > 0 ? "\n✘ " + HarvestService.overlayError : ""), 15);
        text("۱) اگر کلید دسترس‌پذیری خاکستری بود (Android 13+): دکمه‌ی «اطلاعات برنامه» ← منوی ⋮ ← Allow restricted settings.\n"
                + "۲) دسترس‌پذیری ← Harvest ← روشن.\n۳) باتری ← بدون محدودیت. در شیائومی/هواوی/سامسونگ Autostart را هم روشن و برنامه را در Recents قفل کنید.\n"
                + "۴) به برنامه‌ی هدف بروید؛ نوار Harvest بالای صفحه است. سبز شد ← «شروع» ← آهسته اسکرول ← «توقف».\nمجوز overlay لازم نیست.", 13);
        button("تنظیمات دسترس‌پذیری", new Runnable() { public void run() { go(Settings.ACTION_ACCESSIBILITY_SETTINGS, false); } });
        button("اطلاعات برنامه (restricted settings)", new Runnable() { public void run() { go(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true); } });
        button("تنظیمات باتری", new Runnable() { public void run() { go(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, false); } });
        button("خودآزمایی موتور", new Runnable() {
            public void run() {
                toast("در حال اجرا…");
                new Thread() {
                    public void run() {
                        final String r = SelfTest.run();
                        runOnUiThread(new Runnable() { public void run() { new AlertDialog.Builder(MainActivity.this).setMessage(r).setPositiveButton("باشد", null).show(); } });
                    }
                }.start();
            }
        });
        text("نشست‌ها", 18);
        for (final File d : list(new File(getFilesDir(), "sessions")))
            button(d.getName() + "  (" + new File(d, "journal.txt").length() / 1024 + " KB)", new Runnable() {
                public void run() { open = d; engine = null; detail(); }
            });
        text("فایل‌های Dump", 18);
        for (final File f : list(new File(getFilesDir(), "dumps")))
            button("ارسال " + f.getName(), new Runnable() { public void run() { share(Collections.singletonList(f)); } });
    }

    private Profile profile() { return Profile.load(Store.read(new File(getFilesDir(), "profiles.txt"))); }

    private void save(Profile p) {
        try { Store.write(new File(getFilesDir(), "profiles.txt"), Store.utf8(p.save())); }
        catch (IOException e) { toast("ذخیره ناموفق: " + e.getMessage()); }
        detail();
    }

    private void detail() {
        box.removeAllViews();
        final File dir = open;
        if (engine == null) {
            text("در حال بازسازی از داده‌ی خام…", 15);
            new Thread() {
                public void run() {
                    Engine e = null;
                    String err = "";
                    try { e = Store.replay(new File(dir, "journal.txt")); } catch (Exception x) { err = x.toString(); }
                    final Engine result = e;
                    final String error = err;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (open != dir) return;
                            if (result == null) text("خطا: " + error, 15);
                            else { engine = result; detail(); }
                        }
                    });
                }
            }.start();
            return;
        }
        text(dir.getName(), 18);
        final Profile prof = profile();
        button("ساخت و ارسال فایل‌ها (XLSX/CSV/JSON)", new Runnable() {
            public void run() {
                try {
                    List<File> f = Store.export(engine, profile(), dir);
                    if (f.isEmpty()) toast("ردیفی وجود ندارد"); else share(f);
                } catch (IOException e) { toast("خروجی ناموفق: " + e.getMessage()); }
            }
        });
        button("ارسال داده‌ی خام (journal)", new Runnable() { public void run() { share(Collections.singletonList(new File(dir, "journal.txt"))); } });
        button("حذف این نشست", new Runnable() {
            public void run() {
                new AlertDialog.Builder(MainActivity.this).setMessage("حذف دائمی؟").setNegativeButton("نه", null).setPositiveButton("حذف", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        for (File f : list(dir)) if (!f.delete()) toast("حذف نشد: " + f.getName());
                        if (!dir.delete()) toast("حذف پوشه ناموفق");
                        onBackPressed();
                    }
                }).show();
            }
        });
        if (engine.sets.isEmpty()) text("هیچ ردیفی تشخیص داده نشد. داده‌ی خام را بفرستید.", 15);
        for (final Dataset d : engine.sets) {
            final Export.Table t = Export.table(d, prof);
            text(t.name + " — " + t.status, 18);
            StringBuilder r = new StringBuilder();
            for (int i = 0; i < Math.min(25, t.report.size()); i++) r.append(t.report.get(i)).append('\n');
            text(r.toString(), 12);
            text("ستون‌ها (برای اصلاح لمس کنید):", 14);
            List<String> keys = new ArrayList<String>(t.keys);
            for (Dataset.Col c : d.cols) if (!keys.contains(c.key)) keys.add(c.key);
            for (final String key : keys) {
                int i = t.keys.indexOf(key);
                String label = i >= 0 ? t.heads.get(i) : "(پنهان/ادغام) " + key;
                if (i >= 0) for (List<Dataset.Val> row : t.rows) if (row.get(i) != null) { label += "  —  " + row.get(i).norm; break; }
                button(label, new Runnable() { public void run() { column(d, t, key); } });
            }
            for (int i = 0; i < Math.min(40, t.rows.size()); i++) {
                StringBuilder one = new StringBuilder((i + 1) + ") ");
                for (int c = 0; c < t.heads.size(); c++) {
                    Dataset.Val v = t.rows.get(i).get(c);
                    if (v != null) one.append(t.heads.get(c)).append(": ").append(v.conflict ? "⚠" : "").append(v.norm).append(" | ");
                }
                if (t.flags.get(i).length() > 0) one.append("⚠ ").append(t.flags.get(i));
                text(one.toString(), 12).setBackgroundColor(t.flags.get(i).length() > 0 ? 0x33FFC107 : 0);
            }
        }
    }

    private void column(final Dataset d, final Export.Table t, final String key) {
        final String[] actions = {"تغییر نام", "پنهان / نمایش", "جابه‌جایی به راست", "جابه‌جایی به چپ", "نوع: متن", "نوع: عدد", "نوع: کد (متنی)", "ادغام در ستون…", "بازنشانی"};
        new AlertDialog.Builder(this).setItems(actions, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dlg, int which) {
                final Profile p = profile();
                final Profile.Fix f = p.edit(d.scope(), key);
                if (which == 0) {
                    final EditText in = new EditText(MainActivity.this);
                    in.setText(f.name);
                    new AlertDialog.Builder(MainActivity.this).setView(in).setPositiveButton("ذخیره", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface x, int w) { f.name = in.getText().toString().trim(); save(p); }
                    }).show();
                    return;
                }
                if (which == 1) { f.hidden = !(f.hidden || f.into.length() > 0); f.into = ""; }
                if (which == 2 || which == 3) {
                    List<String> keys = new ArrayList<String>(t.keys);
                    int i = keys.indexOf(key), j = which == 2 ? i - 1 : i + 1;
                    if (i >= 0 && j >= 0 && j < keys.size()) Collections.swap(keys, i, j);
                    for (int k = 0; k < keys.size(); k++) p.edit(d.scope(), keys.get(k)).move = k + 1;
                }
                if (which >= 4 && which <= 6) f.type = which == 4 ? "T" : which == 5 ? "N" : "I";
                if (which == 7) {
                    final List<String> keys = new ArrayList<String>(t.keys), names = new ArrayList<String>(t.heads);
                    int self = keys.indexOf(key);
                    if (self >= 0) { keys.remove(self); names.remove(self); }
                    new AlertDialog.Builder(MainActivity.this).setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface x, int w) { f.into = keys.get(w); f.hidden = false; save(p); }
                    }).show();
                    return;
                }
                if (which == 8) { f.name = ""; f.type = ""; f.into = ""; f.hidden = false; f.move = 0; }
                save(p);
            }
        }).show();
    }

    private void share(List<File> files) {
        ArrayList<Uri> uris = new ArrayList<Uri>();
        for (File f : files) uris.add(ShareProvider.uri(getFilesDir(), f));
        Intent i = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
        i.setType(files.size() == 1 ? ShareProvider.mime(files.get(0).getName()) : "*/*");
        if (uris.size() == 1) i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        ClipData clip = ClipData.newRawUri("harvest", uris.get(0));
        for (int k = 1; k < uris.size(); k++) clip.addItem(new ClipData.Item(uris.get(k)));
        i.setClipData(clip);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "ارسال"));
    }
}
