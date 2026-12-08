package ir.harvest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Column identity and the completeness engine for one screen. */
public final class Dataset {
    public static final class Col {
        public String key = "", label = "", header = "";
        public char type = 'T';
        public double lr, rr, cr, dt = Double.NaN, db = Double.NaN;
        public int order;
    }

    public static final class Val {
        public String raw = "", norm = "", unit = "";
        public boolean conflict;
        /** The other reading when two frames disagree. */
        public String other = "";
    }

    public static final class Row {
        public final Map<Integer, Val> v = new LinkedHashMap<Integer, Val>();
        public boolean full, ambiguous, indexClash;
        public int row = -1, seen;
        public String visual = "";
    }

    private static final Pattern COUNTER = Pattern.compile("(?i)(?:^|\\s)(تعداد|تعداد کل|تعداد اقلام|تعداد کالا|تعداد ردیف|کل اقلام|total|count|total count)\\s*[:：]\\s*(\\d{1,3}(?:[,\u066C]\\d{3})+|\\d{1,9})(?![\\d/.])");
    public final String pkg;
    public String title = "";
    public final List<Col> cols = new ArrayList<Col>();
    /** Each segment is a run of rows proven contiguous by overlap. More than one segment means a gap. */
    public final List<List<Row>> segments = new ArrayList<List<Row>>();
    /** Clipped rows seen just before / after a segment that no full view has replaced yet. */
    public final Map<List<Row>, List<Row>> heads = new IdentityHashMap<List<Row>, List<Row>>(), tails = new IdentityHashMap<List<Row>, List<Row>>();
    private int width;
    private final Set<String> prints = new HashSet<String>();
    public final Map<String, String> context = new LinkedHashMap<String, String>();
    public final List<String> keyTexts = new ArrayList<String>();
    public long expected = -1;
    public boolean table, scrolling;
    public String mode = "";
    /** Set when the latest frame did not overlap anything captured before. */
    public String lastGap = "";

    public Dataset(String pkg) { this.pkg = pkg; }

    private static String print(Layout.Item it) {
        List<String> s = new ArrayList<String>();
        for (Layout.Cell c : it.cells) if (!c.check) { String[] n = Txt.number(c.raw); s.add(n != null ? n[0] : Txt.value(c.raw)); }
        Collections.sort(s);
        return s.toString();
    }

    /** True when several whole records of this page were already seen here (e.g. only the header collapsed). */
    public boolean overlaps(Layout.Page p) {
        int hits = 0;
        for (Layout.Item it : p.items) if (it.cells.size() >= 2 && prints.contains(print(it))) hits++;
        return hits >= 3;
    }

    /** Where remembered column fixes apply: this app and this screen title. */
    public String scope() { return pkg + "|" + Txt.digits(title).replaceAll("[\\d\t\n]", ""); }

    public int rowCount() {
        int n = 0;
        for (List<Row> s : segments) n += s.size();
        return n;
    }

    private static String xkey(double v) { return String.valueOf((int) Math.round(v * 100)); }

    private int column(Layout.Cell c, Layout.Item it, Map<Integer, Val> taken, boolean tableMode) {
        double w = Math.max(1, it.r - it.l);
        double lr = (c.l - it.l) / w, rr = (c.r - it.l) / w, cr = (lr + rr) / 2;
        if (c.check || c.label.length() > 0) {
            String key = c.check ? "check" : "L:" + c.label;
            for (int n = 1; ; n++) {
                String k = n == 1 ? key : key + "#" + n;
                int i = find(k);
                if (i < 0) return create(k, c, lr, rr, cr);
                if (!taken.containsKey(i)) return i;
            }
        }
        // Distances from the card's top and bottom; a side cut off by the list edge says nothing.
        double dt = it.cutTop ? Double.NaN : (c.t - it.top) / w, db = it.cutBottom ? Double.NaN : (it.bottom - c.b) / w;
        int best = -1;
        double bestD = Double.MAX_VALUE;
        for (int i = 0; i < cols.size(); i++) {
            Col k = cols.get(i);
            if (taken.containsKey(i) || k.label.length() > 0 || k.type == 'C') continue;
            boolean digits = (k.type == 'I' || k.type == 'N') && (c.type == 'I' || c.type == 'N');
            if (!tableMode && k.type != c.type && !digits) continue;
            // Horizontal alignment decides; vertical position only chooses between equally aligned columns.
            double x = Math.min(Math.abs(k.cr - cr), Math.min(Math.abs(k.lr - lr), Math.abs(k.rr - rr)));
            if (x >= (tableMode ? 0.09 : 0.045)) continue;
            double top = Math.abs(k.dt - dt), bottom = Math.abs(k.db - db);
            double y = Double.isNaN(top) ? bottom : Double.isNaN(bottom) ? top : Math.min(top, bottom);
            double d = tableMode ? x + Math.abs(k.cr - cr) / 4 : x + (Double.isNaN(y) ? 1 : y * 2);
            if (d < bestD) { bestD = d; best = i; }
        }
        if (best < 0) {
            String base = (tableMode ? "T:" : "G:" + c.type + ":") + xkey(tableMode ? cr : rr);
            String k = base;
            for (int n = 2; find(k) >= 0; n++) k = base + "#" + n;
            best = create(k, c, lr, rr, cr);
        }
        Col k = cols.get(best);
        if (c.type == 'I') k.type = 'I';
        if (Double.isNaN(k.dt)) k.dt = dt;
        if (Double.isNaN(k.db)) k.db = db;
        return best;
    }

    private int find(String key) {
        for (int i = 0; i < cols.size(); i++) if (cols.get(i).key.equals(key)) return i;
        return -1;
    }

    private int create(String key, Layout.Cell c, double lr, double rr, double cr) {
        Col k = new Col();
        k.key = key; k.label = c.label; k.type = c.type; k.lr = lr; k.rr = rr; k.cr = cr; k.order = cols.size();
        cols.add(k);
        return cols.size() - 1;
    }

    private Row row(Layout.Item it, boolean tableMode) {
        Row r = new Row();
        r.row = it.row; r.visual = it.visual; r.seen = 1;
        // Separate nodes are separate fields. Wrapped text inside one node is already one string.
        for (Layout.Cell c : it.cells) {
            int i = column(c, it, r.v, tableMode);
            Val v = new Val();
            v.raw = c.raw;
            String[] n = Txt.number(c.raw);
            if (n != null) { v.norm = n[0]; v.unit = n[1]; } else v.norm = Txt.value(c.raw);
            r.v.put(i, v);
        }
        return r;
    }

    /** 1 = same record (strong), 0 = compatible but weak, -2 = one value changed, -1 = different. */
    private int compare(Row a, Row b, boolean edge) {
        int shared = 0, na = 0, nb = 0, changed = 0;
        boolean sameId = false;
        for (Map.Entry<Integer, Val> e : b.v.entrySet()) {
            if (cols.get(e.getKey()).type == 'C') continue;
            nb++;
            Val x = a.v.get(e.getKey());
            if (x == null) continue;
            String p = x.norm, q = e.getValue().norm;
            if (!p.equals(q) && !((edge || !a.full) && p.length() > 3 && q.length() > 3 && (p.contains(q) || q.contains(p)))) {
                if (cols.get(e.getKey()).type == 'I' || ++changed > 1) return -1;
                continue;
            }
            shared++;
            if (cols.get(e.getKey()).type == 'I' && p.equals(q)) sameId = true;
        }
        for (Integer i : a.v.keySet()) if (cols.get(i).type != 'C') na++;
        if (changed > 0) return shared >= 3 ? -2 : -1;
        if (shared == 0) return nb == 0 || (edge && na == 0) ? 0 : -1;
        // Same identifier and nothing contradicts: one record whose other fields loaded late.
        if (sameId && (shared == na || shared == nb)) return 1;
        if (a.full && !edge && (na != nb || shared != na)) return -1;
        if (!a.full && !edge && shared != na) return -1;
        return shared >= 2 || (na == 1 && nb == 1) ? 1 : 0;
    }

    private static final class Fit { int off, matches, score = Integer.MIN_VALUE, ties; }

    private Fit align(List<Row> seg, List<Row> in) {
        Fit best = null;
        for (int off = seg.size() - 1; off > -in.size(); off--) {
            int match = 0, strong = 0, miss = 0, bonus = 0;
            boolean impossible = false;
            for (int i = Math.max(0, -off); i < in.size() && off + i < seg.size(); i++) {
                Row a = seg.get(off + i), b = in.get(i);
                int c = compare(a, b, !b.full);
                if (c == -1) { impossible = true; break; }
                if (c < 0) { miss++; continue; }
                match++;
                if (c > 0) strong++;
                if (a.row >= 0 && b.row >= 0) bonus += a.row == b.row ? 1 : 0;
            }
            if (impossible || strong == 0 || miss * 4 > match) continue;
            int score = (match - 2 * miss) * 1000 + bonus;
            if (best == null || score > best.score) { best = new Fit(); best.off = off; best.matches = match; best.score = score; }
            else if (score == best.score) best.ties++;
        }
        return best;
    }

    private void absorb(Row a, Row b) {
        a.seen++;
        for (Map.Entry<Integer, Val> e : b.v.entrySet()) {
            Val x = a.v.get(e.getKey()), y = e.getValue();
            if (x == null) { a.v.put(e.getKey(), y); continue; }
            if (x.norm.equals(y.norm)) continue;
            if (cols.get(e.getKey()).type == 'C') { a.v.put(e.getKey(), y); continue; }
            if ((!a.full || !b.full) && y.norm.contains(x.norm)) a.v.put(e.getKey(), y);
            else if ((!a.full || !b.full) && x.norm.contains(y.norm)) continue;
            else { x.conflict = true; x.other = y.raw; }
        }
        if (a.row >= 0 && b.row >= 0 && a.row != b.row) a.indexClash = true;
        if (a.row < 0) a.row = b.row;
        if (b.visual.length() > a.visual.length()) a.visual = b.visual;
        a.full |= b.full;
    }

    /** Merges rows seg[off..] with incoming; extends the segment on both sides. Returns the shift applied by prepending. */
    private int place(List<Row> seg, List<Row> in, int off) {
        int shift = Math.max(0, -off);
        for (int i = shift - 1; i >= 0; i--) seg.add(0, in.get(i));
        for (int i = shift; i < in.size(); i++) {
            int j = off + shift + i;
            if (j < seg.size()) absorb(seg.get(j), in.get(i));
            else seg.add(in.get(i));
        }
        return shift;
    }

    public void add(Layout.Page p) {
        mode = p.mode; scrolling |= p.scrolling;
        if (p.items.size() > 2) table = p.table;
        for (int i = 0; i < p.context.size(); i++) {
            Layout.Cell c = p.context.get(i);
            if (c.raw.length() == 0) continue;
            String name = c.label.length() > 0 ? c.label : "متن " + Txt.digits(Txt.value(c.raw)).replaceAll("\\d", "#");
            String value = Txt.value(c.raw), had = context.get(name);
            if (had == null || c.label.length() > 0) context.put(name, value);
            else if (!had.equals(value) && !had.contains(value)) context.put(name, had + " / " + value);
            Matcher m = COUNTER.matcher(Txt.digits(Txt.clean(c.label.length() > 0 ? c.label + ": " + c.raw : c.raw)));
            if (m.find()) expected = Long.parseLong(m.group(2).replaceAll("[,\u066C]", ""));
        }
        List<Row> all = new ArrayList<Row>();
        int here = 0;
        for (Layout.Item it : p.items) {
            Row r = row(it, table);
            r.full = !it.edge;
            if (r.full) width = Math.max(width, r.v.size());
            here = Math.max(here, r.v.size());
            all.add(r);
        }
        if (all.isEmpty()) return;
        for (Layout.Item it : p.items) if (!it.edge) prints.add(print(it));
        if (table) nameFromHeader(p);
        // An edge row that has every field is complete; the others are fragments and never decide identity.
        int need = width > 0 ? width : here;
        for (Row r : all) r.full |= r.v.size() >= need;
        int from = 0, to = all.size();
        while (from < to && !all.get(from).full) from++;
        while (to > from && !all.get(to - 1).full) to--;
        if (from == to) return;
        List<Row> in = new ArrayList<Row>(all.subList(from, to));
        for (Row r : in) r.full = true;
        List<Row> head = new ArrayList<Row>(all.subList(0, from)), tail = new ArrayList<Row>(all.subList(to, all.size()));
        int target = -1;
        Fit fit = null;
        for (int s = segments.size() - 1; s >= 0; s--) {
            Fit f = align(segments.get(s), in);
            if (f != null && (fit == null || f.score > fit.score)) { fit = f; target = s; }
        }
        if (fit == null) {
            if (!segments.isEmpty()) lastGap = "بعد از «" + label(last(segments.get(segments.size() - 1))) + "» و قبل از «" + label(in.get(0)) + "»";
            segments.add(in);
            heads.put(in, head);
            tails.put(in, tail);
            return;
        }
        lastGap = "";
        List<Row> seg = segments.get(target);
        if (fit.ties > 0) {
            for (Row r : in) r.ambiguous = true;
            for (int i = Math.max(0, fit.off); i < Math.min(seg.size(), fit.off + in.size()); i++) seg.get(i).ambiguous = true;
        }
        int size = seg.size(), length = in.size();
        int shift = place(seg, in, fit.off);
        // Growth past an end replaces the fragments there; a run touching an end may add new ones.
        if (shift > 0) heads.remove(seg);
        if (fit.off + length > size) tails.remove(seg);
        if (Math.max(0, fit.off) == 0 && !head.isEmpty()) heads.put(seg, head);
        if (Math.max(0, fit.off) + length == seg.size() && !tail.isEmpty()) tails.put(seg, tail);
        // Join other segments that this one now overlaps (a gap was closed by scrolling back).
        for (int s = 0; s < segments.size(); s++) {
            List<Row> other = segments.get(s);
            if (other == seg) continue;
            Fit f = align(seg, other);
            if (f == null) continue;
            int before = seg.size();
            int added = place(seg, other, f.off);
            if (added > 0) { heads.remove(seg); if (heads.containsKey(other)) heads.put(seg, heads.get(other)); }
            if (f.off + other.size() > before) { tails.remove(seg); if (tails.containsKey(other)) tails.put(seg, tails.get(other)); }
            heads.remove(other);
            tails.remove(other);
            segments.remove(s);
            s = -1;
        }
    }

    /** All rows of a segment including its unresolved fragments, in order. */
    public List<Row> rows(List<Row> seg) {
        List<Row> out = new ArrayList<Row>();
        if (heads.containsKey(seg)) out.addAll(heads.get(seg));
        out.addAll(seg);
        if (tails.containsKey(seg)) out.addAll(tails.get(seg));
        return out;
    }

    static Row last(List<Row> s) { return s.get(s.size() - 1); }

    /** A human-recognizable name for a row, used in gap messages. */
    public String label(Row r) {
        String best = "";
        for (Val v : r.v.values()) if (Txt.hasLetter(v.norm) && v.norm.length() > best.length()) best = v.norm;
        if (best.length() == 0) for (Val v : r.v.values()) if (v.norm.length() > best.length()) best = v.norm;
        return best.length() > 40 ? best.substring(0, 40) : best;
    }

    private void nameFromHeader(Layout.Page p) {
        List<Layout.Cell> head = new ArrayList<Layout.Cell>();
        int low = 0;
        for (Layout.Cell c : p.context) if (c.b <= p.top + 2) low = Math.max(low, c.b);
        Layout.Cell anchor = null;
        for (Layout.Cell c : p.context) if (c.b == low) anchor = c;
        if (anchor == null) return;
        for (Layout.Cell c : p.context) if (c.b <= p.top + 2 && c.label.length() == 0 && Layout.sameLine(c, anchor)) head.add(c);
        if (head.size() < 2 || p.items.isEmpty()) return;
        Layout.Item it = p.items.get(0);
        double w = Math.max(1, it.r - it.l);
        Map<Integer, String> names = new HashMap<Integer, String>();
        for (int i = 0; i < cols.size(); i++) {
            double x = it.l + cols.get(i).cr * w;
            for (Layout.Cell c : head) if (x >= c.l && x <= c.r) names.put(i, Txt.value(c.raw));
        }
        if (names.size() >= 2) for (Map.Entry<Integer, String> e : names.entrySet()) cols.get(e.getKey()).header = e.getValue();
    }
}
