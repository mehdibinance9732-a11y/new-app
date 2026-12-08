package ir.harvest;

import java.io.ByteArrayOutputStream;
import java.util.List;

/** Synthetic checks of the engine. Runs on device (button) and on a JVM (main). Proves logic only, not any real app. */
public final class SelfTest {
    private static final int V = Frame.VISIBLE;
    private static StringBuilder log;
    private static int failed;

    private static void check(String name, boolean ok, String detail) {
        if (!ok) failed++;
        log.append(ok ? "PASS " : "FAIL ").append(name).append(ok || detail.length() == 0 ? "" : " -> " + detail).append('\n');
    }

    private static String name(int i) { return "کالای آزمایشی شماره " + i + " گرمی"; }

    /** Card list like the inventory screen. kind 0: one container per card. kind 1: flat siblings. */
    public static Frame cards(int scroll, int total, int kind) {
        Frame f = new Frame();
        f.pkg = "demo.shop"; f.w = 540; f.h = 1200;
        f.add(-1, "FrameLayout", "", 0, 0, 540, 1200, V);
        f.add(0, "TextView", "حذف اقلام", 150, 60, 390, 90, V);
        f.add(0, "TextView", "تعداد :", 120, 295, 190, 315, V);
        f.add(0, "TextView", "" + total, 70, 295, 115, 315, V);
        f.add(0, "RecyclerView", "", 0, 340, 540, 1040, V | Frame.SCROLLABLE);
        int list = f.nodes.size() - 1;
        for (int i = 0; i < total; i++) {
            int y = 340 + i * 140 - scroll;
            if (y + 130 <= 340 || y >= 1040) continue;
            int p = list;
            if (kind == 0) { f.add(list, "ViewGroup", "", 12, Math.max(340, y), 528, Math.min(1040, y + 130), V); p = f.nodes.size() - 1; }
            put(f, p, name(i), 180, y + 10, 405, 30);
            put(f, p, "62600" + (10000000 + i), 270, y + 50, 405, 25);
            put(f, p, "موجودی : " + (i % 3), 28, y + 15, 150, 25);
            put(f, p, "درصد ضایعات ماهیانه : 0", 28, y + 55, 200, 25);
            put(f, p, (1 + i / 1000) + "," + String.valueOf(1000 + i % 1000).substring(1) + ",500 ریال", 28, y + 100, 150, 25);
            if (i % 4 != 2) put(f, p, "**بررسی موجودی " + (i % 2) + "**", 190, y + 100, 512, 25);
        }
        f.add(0, "TextView", "نظرسنجی", 200, 1080, 340, 1110, V);
        return f;
    }

    private static void put(Frame f, int p, String s, int l, int t, int r, int h) {
        if (t >= 340 && t + h <= 1040) f.add(p, "TextView", s, l, t, r, t + h, V);
    }

    private static Frame tableFrame(int from, int count) {
        Frame f = new Frame();
        f.pkg = "demo.table"; f.w = 540; f.h = 1200;
        f.add(-1, "FrameLayout", "", 0, 0, 540, 1200, V);
        String[] head = {"گروه کالا", "برند", "درصد", "فروش خالص"};
        int[][] x = {{308, 540}, {253, 307}, {154, 252}, {0, 153}};
        for (int c = 0; c < 4; c++) f.add(0, "TextView", head[c], x[c][0], 290, x[c][1], 330, V);
        f.add(0, "RecyclerView", "", 0, 350, 540, 1110, V | Frame.SCROLLABLE);
        for (int i = from; i < from + count; i++) {
            int y = 350 + (i - from) * 84;
            String[] v = {"بهداشت دهان و دندان", "برند" + (i % 5), "۱۹", "۷,۸۱۲,۰" + (10 + i)};
            for (int c = 0; c < 4; c++) f.add(5, "TextView", v[c], x[c][0] + 4, y + 25, x[c][1] - 4, y + 55, V);
        }
        return f;
    }

    private static Export.Table run(Engine e) { return Export.table(e.sets.get(0), new Profile()); }

    public static String run() {
        log = new StringBuilder();
        failed = 0;
        try {
            for (int kind = 0; kind < 2; kind++) {
                String tag = kind == 0 ? "cards/tree " : "cards/flat ";
                Engine e = new Engine();
                for (int y = 0; y <= 60 * 140 - 700; y += 190) e.add(cards(y, 60, kind));
                e.add(cards(60 * 140 - 700, 60, kind));
                Export.Table t = run(e);
                check(tag + "all 60 rows once", t.rows.size() == 60 && e.sets.size() == 1 && e.sets.get(0).segments.size() == 1, "rows=" + t.rows.size() + " sets=" + e.sets.size() + " segments=" + e.sets.get(0).segments.size());
                check(tag + "6 data columns, no drift", t.heads.size() == 6, t.heads.toString());
                check(tag + "status COMPLETE", t.status.equals("COMPLETE"), t.status + " " + t.report);
                check(tag + "counter read", e.sets.get(0).expected == 60, "" + e.sets.get(0).expected);
                String csv = Export.csv(t);
                check(tag + "values kept", csv.contains("6260010000059") && csv.contains("1059500") && csv.contains(name(0)), "");
            }
            Engine g = new Engine();
            g.add(cards(0, 60, 0));
            g.add(cards(2800, 60, 0));
            check("skip is reported as a gap", g.sets.get(0).segments.size() == 2 && run(g).status.equals("INCOMPLETE") && g.sets.get(0).lastGap.length() > 0, run(g).status);
            for (int y = 300; y < 2800; y += 200) g.add(cards(y, 60, 0));
            check("scrolling back closes the gap", g.sets.get(0).segments.size() == 1, "segments=" + g.sets.get(0).segments.size());
            Engine tb = new Engine();
            tb.add(tableFrame(0, 9));
            tb.add(tableFrame(5, 9));
            Export.Table t = run(tb);
            check("table rows with repeated values", t.rows.size() == 14, "rows=" + t.rows.size());
            check("table headers from screen", t.heads.toString().equals("[گروه کالا, برند, درصد, فروش خالص]"), t.heads.toString());
            Engine fl = new Engine();
            for (int from = 0; from <= 14; from += 2) {
                Frame m = new Frame();
                m.pkg = "demo.flutter"; m.w = 540; m.h = 1200;
                m.add(-1, "FlutterView", "", 0, 0, 540, 1200, V);
                m.add(0, "View", "", 0, 100, 540, 1100, V | Frame.SCROLLABLE);
                for (int i = from; i < from + 6; i++) m.add(1, "View", "", 10, 110 + (i - from) * 160, 530, 250 + (i - from) * 160, V).desc = name(i) + "\n62600" + (10000000 + i) + "\nموجودی : 1";
                fl.add(m);
            }
            Export.Table ft = run(fl);
            check("contentDescription-only merged cards", ft.rows.size() == 20 && ft.heads.size() == 3, ft.rows.size() + " " + ft.heads);
            Frame form = new Frame();
            form.pkg = "demo.form";
            form.add(-1, "FrameLayout", "", 0, 0, 1080, 2400, V);
            form.add(0, "TextView", "نام : علی", 100, 100, 900, 160, V);
            form.add(0, "EditText", "", 100, 300, 900, 360, V).hint = "کد ملی";
            form.add(0, "Switch", "فعال", 100, 500, 900, 560, V | Frame.CHECKABLE | Frame.CHECKED);
            Engine fm = new Engine();
            fm.add(form);
            String fc = Export.csv(run(fm));
            check("placeholder is not a value, switch keeps its text", !fc.contains("\"کد ملی\",\"کد ملی\"") && fc.contains("فعال") && fc.contains("✓") && fc.contains("علی"), fc);
            Engine ch = new Engine();
            ch.add(cards(0, 8, 0));
            Frame changed = cards(0, 8, 0);
            for (Frame.Node q : changed.nodes) if (q.text.startsWith("1,001")) q.text = "9,999,999 ریال";
            ch.add(changed);
            check("a changed value is flagged, not silently replaced", Export.csv(run(ch)).contains("تعارض") && Export.csv(run(ch)).contains("1001500"), Export.csv(run(ch)));
            Frame f = cards(0, 5, 0);
            StringBuilder s = new StringBuilder();
            f.nodes.get(1).text = "a\tb\nc\\d";
            f.write(s);
            Frame.Parser ps = new Frame.Parser();
            Frame back = null;
            for (String line : s.toString().split("\n")) { Frame x = ps.line(line); if (x != null) back = x; }
            check("journal round trip", back != null && back.nodes.size() == f.nodes.size() && back.nodes.get(1).text.equals("a\tb\nc\\d"), "");
            check("formula guard", Txt.dangerous("=1+1") && Txt.dangerous("@x") && Txt.dangerous("-cmd") && !Txt.dangerous("-15") && !Txt.dangerous("626001"), "");
            check("digits and grouping", Txt.number("۷,۸۱۲,۰۰۰")[0].equals("7812000") && Txt.number("\u200F2,623,897 ریال")[0].equals("2623897") && Txt.number("1405/07") == null, "");
            Engine big = new Engine();
            for (int y = 0; y <= 5000 * 140 - 700; y += 420) big.add(cards(y, 5000, 0));
            long t0 = System.currentTimeMillis();
            List<Export.Table> all = Export.tables(big, new Profile());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Export.xlsx(all, out);
            Export.json(all, true);
            Export.csv(all.get(0));
            long ms = System.currentTimeMillis() - t0;
            check("5000 rows export under 2000 ms (" + ms + " ms, " + all.get(0).rows.size() + " rows)", ms < 2000 && all.get(0).rows.size() == 5000, "");
        } catch (Exception ex) {
            check("exception " + ex, false, "");
        }
        try { failed += Regression.run(log); } catch (RuntimeException ex) { check("regression " + ex, false, ""); }
        return log.append(failed == 0 ? "ALL PASS" : failed + " FAILED").toString();
    }

    public static void main(String[] a) {
        System.out.println(run());
        if (failed > 0) System.exit(1);
    }
}
