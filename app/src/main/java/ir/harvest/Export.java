package ir.harvest;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Derives tables from datasets and writes XLSX, CSV and JSON. */
public final class Export {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    public static final class Table {
        public String name = "", status = "";
        public final List<String> keys = new ArrayList<String>(), heads = new ArrayList<String>(), report = new ArrayList<String>();
        public final List<Character> types = new ArrayList<Character>();
        public final List<List<Dataset.Val>> rows = new ArrayList<List<Dataset.Val>>();
        public final List<String> flags = new ArrayList<String>(), groups = new ArrayList<String>();
        public boolean grouped;
    }

    private Export() {}

    public static Table table(final Dataset d, final Profile prof) {
        Table t = new Table();
        t.name = d.title.length() > 0 ? d.title : d.pkg;
        final List<Integer> order = new ArrayList<Integer>();
        for (int i = 0; i < d.cols.size(); i++) {
            Profile.Fix f = prof.get(d.scope(), d.cols.get(i).key);
            if (f == null || (!f.hidden && f.into.length() == 0)) order.add(i);
        }
        // A merge whose target is gone or hidden must not swallow its data.
        final Map<Integer, Integer> merged = new HashMap<Integer, Integer>();
        List<Integer> orphans = new ArrayList<Integer>();
        for (int i = 0; i < d.cols.size(); i++) {
            Profile.Fix f = prof.get(d.scope(), d.cols.get(i).key);
            if (f == null) continue;
            if (f.hidden) { t.report.add("ستون پنهان‌شده توسط شما (در خروجی نیست): " + (f.name.length() > 0 ? f.name : d.cols.get(i).key)); continue; }
            if (f.into.length() == 0) continue;
            int to = -1;
            for (int j : order) if (near(d.cols.get(j).key, f.into) && (to < 0 || d.cols.get(j).key.equals(f.into))) to = j;
            if (to < 0) orphans.add(i); else merged.put(i, to);
        }
        order.addAll(orphans);
        // Right-to-left reading order, adjusted by user moves.
        Collections.sort(order, new Comparator<Integer>() {
            public int compare(Integer a, Integer b) {
                Dataset.Col x = d.cols.get(a), y = d.cols.get(b);
                Profile.Fix p = prof.get(d.scope(), x.key), q = prof.get(d.scope(), y.key);
                int m = (p == null || p.move == 0 ? 1000 : p.move) - (q == null || q.move == 0 ? 1000 : q.move);
                if (m != 0) return m;
                if ((x.type == 'C') != (y.type == 'C')) return x.type == 'C' ? 1 : -1;
                int c = Double.compare(y.cr, x.cr);
                return c != 0 ? c : x.order - y.order;
            }
        });
        int unnamed = 1;
        for (int i : order) {
            Dataset.Col c = d.cols.get(i);
            Profile.Fix f = prof.get(d.scope(), c.key);
            String name = f != null && f.name.length() > 0 ? f.name : c.header.length() > 0 ? c.header : c.label.length() > 0 ? c.label
                    : c.type == 'C' ? "انتخاب (وضعیت)" : c.type == 'I' ? "کد " + unnamed++ : c.type == 'N' ? "عدد " + unnamed++ : "متن " + unnamed++;
            t.keys.add(c.key); t.heads.add(name);
            t.types.add(f != null && f.type.length() > 0 ? f.type.charAt(0) : c.type);
        }
        // Most common field count among rows seen away from the screen edges.
        Map<Integer, Integer> widths = new HashMap<Integer, Integer>();
        int typical = 0, seen = 0;
        for (List<Dataset.Row> s : d.segments) for (Dataset.Row r : s) if (r.full) {
            int c = widths.containsKey(r.v.size()) ? widths.get(r.v.size()) + 1 : 1;
            widths.put(r.v.size(), c);
            if (c > seen || (c == seen && r.v.size() > typical)) { seen = c; typical = r.v.size(); }
        }
        // A header that scrolls with the list: first row all words above columns that are otherwise numbers.
        Dataset.Row header = null;
        if (d.table && !d.segments.isEmpty() && d.rows(d.segments.get(0)).size() >= 3) {
            Dataset.Row first = d.rows(d.segments.get(0)).get(0);
            boolean words = true;
            int numericBelow = 0;
            for (Map.Entry<Integer, Dataset.Val> e : first.v.entrySet()) {
                if (Txt.number(e.getValue().raw) != null) words = false;
                int num = 0, all = 0;
                for (List<Dataset.Row> s : d.segments) for (Dataset.Row r : s) if (r != first && r.v.containsKey(e.getKey())) { all++; if (Txt.number(r.v.get(e.getKey()).raw) != null) num++; }
                if (all > 0 && num * 5 >= all * 4) numericBelow++;
            }
            if (words && numericBelow > 0) {
                header = first;
                for (int k = 0; k < order.size(); k++) {
                    Dataset.Val v = first.v.get(order.get(k));
                    Profile.Fix f = prof.get(d.scope(), t.keys.get(k));
                    if (v != null && (f == null || f.name.length() == 0)) t.heads.set(k, v.norm);
                }
                t.report.add("ردیف اول لیست به‌عنوان سرستون استفاده شد: " + d.label(first));
            }
        }
        int partial = 0, conflicts = 0, ambiguous = 0, visual = 0, clash = 0, headings = 0;
        Map<String, Integer> ids = new HashMap<String, Integer>();
        String group = "";
        for (int s = 0; s < d.segments.size(); s++) {
            for (Dataset.Row r : d.rows(d.segments.get(s))) {
                if (r == header) continue;
                if (d.scrolling && r.full && typical >= 3 && r.v.size() == 1) {
                    Map.Entry<Integer, Dataset.Val> e = r.v.entrySet().iterator().next();
                    if (d.cols.get(e.getKey()).type == 'T') { group = e.getValue().norm; t.grouped = true; headings++; t.report.add("سرگروه (ردیف داده حساب نشد): " + group); continue; }
                }
                List<Dataset.Val> out = new ArrayList<Dataset.Val>();
                StringBuilder flag = new StringBuilder();
                for (int k = 0; k < order.size(); k++) {
                    Dataset.Val v = r.v.get(order.get(k));
                    // Columns merged by the user fill this one when it is empty.
                    for (Map.Entry<Integer, Dataset.Val> e : r.v.entrySet()) {
                        Integer to = merged.get(e.getKey());
                        if (to == null || !to.equals(order.get(k))) continue;
                        if (v == null) v = e.getValue();
                        else { Dataset.Val j = new Dataset.Val(); j.raw = v.raw + " | " + e.getValue().raw; j.norm = v.norm + " | " + e.getValue().norm; j.conflict = true; v = j; }
                    }
                    out.add(v);
                    if (v != null && v.conflict) { flag.append("تعارض در «").append(t.heads.get(k)).append("»").append(v.other.length() > 0 ? " (خوانش دیگر: " + v.other + ")" : "").append("; "); conflicts++; }
                    if (v != null && t.types.get(k) == 'I') ids.put(v.norm, ids.containsKey(v.norm) ? ids.get(v.norm) + 1 : 1);
                }
                if (!r.full) { flag.append("فقط لبه‌ی صفحه دیده شد (احتمال ناقص بودن); "); partial++; }
                if (r.ambiguous) { flag.append("ردیف‌های یکسان: تعداد تکرار قطعی نیست; "); ambiguous++; }
                if (r.indexClash) { flag.append("rowIndex ناسازگار; "); clash++; }
                if (r.visual.length() > 0) { flag.append("visual-only, not captured: ").append(r.visual).append("; "); visual++; }
                t.rows.add(out); t.flags.add(flag.toString()); t.groups.add(group);
            }
        }
        // Units must survive: one unit goes to the column name, mixed units stay beside each value.
        for (int k = 0; k < t.heads.size(); k++) {
            String unit = null;
            boolean mixed = false;
            for (List<Dataset.Val> row : t.rows) {
                Dataset.Val v = row.get(k);
                if (v == null || v.norm.length() == 0) continue;
                if (unit == null) unit = v.unit; else if (!unit.equals(v.unit)) mixed = true;
            }
            if (mixed) t.types.set(k, 'T');
            else if (unit != null && unit.length() > 0) t.heads.set(k, t.heads.get(k) + " (" + unit + ")");
        }
        int gaps = Math.max(0, d.segments.size() - 1);
        long got = t.rows.size();
        if (gaps > 0 || (d.expected >= 0 && got != d.expected) || partial > 0) t.status = "INCOMPLETE";
        else if (d.expected >= 0 && ambiguous == 0 && conflicts == 0) t.status = "COMPLETE";
        else t.status = "UNVERIFIED";
        List<String> head = new ArrayList<String>();
        head.add("وضعیت: " + t.status);
        head.add("ردیف ثبت‌شده: " + got + (d.expected >= 0 ? " از " + d.expected + " (شمارنده‌ی روی صفحه)" : " (شمارنده‌ای روی صفحه پیدا نشد؛ کامل بودن قابل اثبات نیست)"));
        if (d.expected >= 0 && got < d.expected) head.add("کمبود: " + (d.expected - got) + " ردیف. اگر ابتدا/انتهای لیست را ندیده‌اید تا آن‌جا اسکرول کنید.");
        if (d.expected >= 0 && got > d.expected) head.add("اضافه: " + (got - d.expected) + " ردیف بیشتر از شمارنده (تکرار یا ردیف غیرداده).");
        for (int s = 1; s < d.segments.size(); s++)
            head.add("شکاف " + s + ": بین «" + d.label(Dataset.last(d.segments.get(s - 1))) + "» و «" + d.label(d.segments.get(s).get(0)) + "»؛ آن‌جا را آهسته دوباره اسکرول کنید.");
        for (int i = 0; i < t.rows.size(); i++) if (t.flags.get(i).contains("لبه") && head.size() < 60) head.add("ردیف خروجی " + (i + 1) + " ناقص/فقط در لبه دیده شد؛ آن را به وسط صفحه بیاورید.");
        if (conflicts > 0) head.add("سلول‌های متعارض: " + conflicts);
        if (ambiguous > 0) head.add("ردیف‌های تکراریِ مبهم: " + ambiguous);
        if (clash > 0) head.add("ناسازگاری rowIndex: " + clash);
        if (visual > 0) head.add("ردیف‌های دارای تصویر/آیکن بدون متن (ثبت نشده): " + visual);
        if (headings > 0) head.add("سرگروه‌ها: " + headings);
        for (Map.Entry<String, Integer> e : ids.entrySet()) if (e.getValue() > 1 && head.size() < 100) head.add("کد تکراری " + e.getKey() + " × " + e.getValue() + " (حذف نشد)");
        for (Map.Entry<String, String> e : d.context.entrySet()) if (head.size() < 130) head.add("خارج از لیست — " + e.getKey() + ": " + e.getValue());
        head.add("روش تشخیص چیدمان: " + d.mode + (d.table ? " (جدول)" : ""));
        t.report.addAll(0, head);
        return t;
    }

    public static List<Table> tables(Engine e, Profile p) {
        List<Table> out = new ArrayList<Table>();
        for (Dataset d : e.sets) if (d.rowCount() > 0) out.add(table(d, p));
        if (e.damaged > 0) for (Table t : out) t.report.add("فریم‌های خراب در ژورنال: " + e.damaged);
        return out;
    }

    /** Same column key, allowing the few percent of drift between sessions. */
    private static boolean near(String a, String b) {
        if (a.equals(b)) return true;
        int i = a.lastIndexOf(':'), j = b.lastIndexOf(':');
        if (i < 2 || j < 2 || !a.substring(0, i).equals(b.substring(0, j))) return false;
        return a.substring(i + 1).matches("-?\\d+") && b.substring(j + 1).matches("-?\\d+") && Math.abs(Integer.parseInt(a.substring(i + 1)) - Integer.parseInt(b.substring(j + 1))) <= 4;
    }

    private static String shown(Dataset.Val v, char type) {
        if (v == null) return "";
        if (type == 'T') return Txt.value(v.raw);
        return v.norm;
    }

    private static String xml(String s) {
        StringBuilder o = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '&') o.append("&amp;");
            else if (c == '<') o.append("&lt;");
            else if (c == '>') o.append("&gt;");
            else if (c == '"') o.append("&quot;");
            else if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) o.append(c).append(s.charAt(++i));
            else if ((c < 32 && c != '\n' && c != '\t') || Character.isSurrogate(c) || c >= 0xFFFE) o.append(' ');
            else o.append(c);
        }
        return o.toString();
    }

    private static String ref(int col) {
        String s = "";
        for (col++; col > 0; col = (col - 1) / 26) s = (char) ('A' + (col - 1) % 26) + s;
        return s;
    }

    /** style: 0 plain, 1 header, 2 text with quotePrefix, 3 low confidence, 4 text format */
    private static void cell(StringBuilder o, int r, int c, String v, boolean number, int style) {
        o.append("<c r=\"").append(ref(c)).append(r).append('"');
        if (number) o.append(" s=\"").append(style).append("\"><v>").append(v).append("</v></c>");
        else {
            if (style == 0) style = Txt.dangerous(v) ? 2 : 4;
            if (v.length() > 32767) v = v.substring(0, 32767);
            o.append(" s=\"").append(style).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(xml(v)).append("</t></is></c>");
        }
    }

    private static void entry(ZipOutputStream z, String name, String body) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" + body).getBytes(UTF8));
        z.closeEntry();
    }

    private static String sheet(String data, int cols) {
        return "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetViews><sheetView rightToLeft=\"1\" workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" state=\"frozen\"/></sheetView></sheetViews><cols><col min=\"1\" max=\""
                + Math.max(1, cols) + "\" width=\"" + (cols == 1 ? 100 : 22) + "\" customWidth=\"1\"/></cols><sheetData>" + data + "</sheetData></worksheet>";
    }

    public static void xlsx(List<Table> tables, OutputStream out) throws IOException {
        ZipOutputStream z = new ZipOutputStream(out);
        List<String> names = new ArrayList<String>(), bodies = new ArrayList<String>();
        for (int s = 0; s < tables.size(); s++) {
            Table t = tables.get(s);
            String name = t.name.replaceAll("[\\[\\]:*?/\\\\']", " ").trim();
            if (name.length() > 25) name = name.substring(0, 25);
            names.add((s + 1) + " " + name);
            StringBuilder o = new StringBuilder("<row r=\"1\">");
            int extra = t.grouped ? 1 : 0;
            if (t.grouped) cell(o, 1, 0, "گروه", false, 1);
            for (int c = 0; c < t.heads.size(); c++) cell(o, 1, c + extra, t.heads.get(c), false, 1);
            cell(o, 1, t.heads.size() + extra, "هشدار", false, 1);
            o.append("</row>");
            for (int r = 0; r < t.rows.size(); r++) {
                o.append("<row r=\"").append(r + 2).append("\">");
                if (t.grouped) cell(o, r + 2, 0, t.groups.get(r), false, 0);
                for (int c = 0; c < t.heads.size(); c++) {
                    Dataset.Val v = t.rows.get(r).get(c);
                    if (v == null) continue;
                    String x = shown(v, t.types.get(c));
                    // Identifiers and anything Excel could round or reformat stay text.
                    boolean num = t.types.get(c) == 'N' && x.matches("-?(0|[1-9]\\d{0,14})(\\.\\d+)?") && x.replaceAll("[-.]", "").length() <= 15;
                    cell(o, r + 2, c + extra, x, num, v.conflict ? 3 : 0);
                }
                if (t.flags.get(r).length() > 0) cell(o, r + 2, t.heads.size() + extra, t.flags.get(r), false, 3);
                o.append("</row>");
            }
            bodies.add(sheet(o.toString(), t.heads.size() + extra + 1));
        }
        StringBuilder rep = new StringBuilder();
        int line = 1;
        for (int s = 0; s < tables.size(); s++) {
            List<String> lines = new ArrayList<String>();
            lines.add("=== " + names.get(s));
            lines.addAll(tables.get(s).report);
            for (String x : lines) {
                rep.append("<row r=\"").append(line).append("\">");
                cell(rep, line++, 0, x, false, 0);
                rep.append("</row>");
            }
        }
        names.add("Report");
        bodies.add(sheet(rep.toString(), 1));
        StringBuilder types = new StringBuilder("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
        StringBuilder wb = new StringBuilder("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>");
        StringBuilder rels = new StringBuilder("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
        for (int i = 1; i <= names.size(); i++) {
            types.append("<Override PartName=\"/xl/worksheets/sheet").append(i).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
            wb.append("<sheet name=\"").append(xml(names.get(i - 1))).append("\" sheetId=\"").append(i).append("\" r:id=\"rId").append(i).append("\"/>");
            rels.append("<Relationship Id=\"rId").append(i).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet").append(i).append(".xml\"/>");
            entry(z, "xl/worksheets/sheet" + i + ".xml", bodies.get(i - 1));
        }
        rels.append("<Relationship Id=\"rId").append(names.size() + 1).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>");
        entry(z, "[Content_Types].xml", types.append("</Types>").toString());
        entry(z, "_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
        entry(z, "xl/workbook.xml", wb.append("</sheets></workbook>").toString());
        entry(z, "xl/_rels/workbook.xml.rels", rels.toString());
        entry(z, "xl/styles.xml", "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts><fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill><fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFFFE699\"/></patternFill></fill></fills><borders count=\"1\"><border/></borders><cellStyleXfs count=\"1\"><xf/></cellStyleXfs><cellXfs count=\"5\"><xf/><xf fontId=\"1\" applyFont=\"1\"/><xf numFmtId=\"49\" quotePrefix=\"1\" applyNumberFormat=\"1\"/><xf fillId=\"2\" applyFill=\"1\"/><xf numFmtId=\"49\" applyNumberFormat=\"1\"/></cellXfs></styleSheet>");
        z.finish();
    }

    private static void csvCell(StringBuilder o, String v) {
        if (Txt.dangerous(v)) v = "'" + v;
        o.append('"').append(v.replace("\"", "\"\"")).append('"');
    }

    public static String csv(Table t) {
        StringBuilder o = new StringBuilder("\uFEFF");
        if (t.grouped) { csvCell(o, "گروه"); o.append(','); }
        for (String h : t.heads) { csvCell(o, h); o.append(','); }
        csvCell(o, "هشدار");
        o.append("\r\n");
        for (int r = 0; r < t.rows.size(); r++) {
            if (t.grouped) { csvCell(o, t.groups.get(r)); o.append(','); }
            for (int c = 0; c < t.heads.size(); c++) { csvCell(o, shown(t.rows.get(r).get(c), t.types.get(c))); o.append(','); }
            csvCell(o, t.flags.get(r));
            o.append("\r\n");
        }
        return o.toString();
    }

    static String js(String s) {
        StringBuilder o = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') o.append('\\').append(c);
            else if (c < 32) o.append("\\u00").append(c < 16 ? "0" : "1").append(Integer.toHexString(c & 15));
            else o.append(c);
        }
        return o.append('"').toString();
    }

    /** full=false: name->value objects. full=true: raw, normalized, unit, flags, report. */
    public static String json(List<Table> tables, boolean full) {
        StringBuilder o = new StringBuilder("{\"datasets\":[");
        for (int s = 0; s < tables.size(); s++) {
            Table t = tables.get(s);
            o.append(s > 0 ? "," : "").append("\n{\"name\":").append(js(t.name)).append(",\"status\":").append(js(t.status));
            if (full) {
                o.append(",\"report\":[");
                for (int i = 0; i < t.report.size(); i++) o.append(i > 0 ? "," : "").append(js(t.report.get(i)));
                o.append("],\"columns\":[");
                for (int i = 0; i < t.heads.size(); i++) o.append(i > 0 ? "," : "").append("{\"key\":").append(js(t.keys.get(i))).append(",\"name\":").append(js(t.heads.get(i))).append(",\"type\":").append(js(String.valueOf(t.types.get(i)))).append('}');
                o.append(']');
            }
            o.append(",\"rows\":[");
            for (int r = 0; r < t.rows.size(); r++) {
                o.append(r > 0 ? "," : "").append("\n{");
                boolean first = true;
                if (t.grouped) { o.append("\"گروه\":").append(js(t.groups.get(r))); first = false; }
                if (full) { o.append(first ? "" : ",").append("\"flags\":").append(js(t.flags.get(r))).append(",\"cells\":["); first = true; }
                List<String> used = new ArrayList<String>();
                for (int c = 0; c < t.heads.size(); c++) {
                    Dataset.Val v = t.rows.get(r).get(c);
                    if (v == null) continue;
                    o.append(first ? "" : ",");
                    first = false;
                    if (full) o.append("{\"column\":").append(js(t.keys.get(c))).append(",\"raw\":").append(js(v.raw)).append(",\"normalized\":").append(js(v.norm))
                            .append(",\"unit\":").append(js(v.unit)).append(",\"confidence\":").append(js(v.conflict || t.flags.get(r).contains("لبه") || t.flags.get(r).contains("یکسان") ? "low" : "ok")).append('}');
                    else {
                        String name = t.heads.get(c);
                        while (used.contains(name)) name += " 2";
                        used.add(name);
                        o.append(js(name)).append(':').append(js(shown(v, t.types.get(c))));
                    }
                }
                o.append(full ? "]}" : "}");
            }
            o.append("]}");
        }
        return o.append("\n]}\n").toString();
    }
}
