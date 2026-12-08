package ir.harvest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Infers the structure of a single frame: scroll area, records, cells, context. No app-specific rules. */
public final class Layout {
    public static final class Cell {
        public String label = "", raw = "";
        public char type = 'T';
        public int l, t, r, b;
        public boolean check;
    }

    public static final class Item {
        public final List<Cell> cells = new ArrayList<Cell>();
        public int l, r, top, bottom, row = -1;
        public String visual = "";
        public boolean edge, cutTop, cutBottom;
    }

    public static final class Page {
        public final List<Item> items = new ArrayList<Item>();
        /** Cells outside the record area: titles, pinned bars, counters, overlays. */
        public final List<Cell> context = new ArrayList<Cell>();
        public final List<String> keyTexts = new ArrayList<String>();
        public int left, top, right, bottom;
        public boolean table, scrolling;
        public String mode = "none";
    }

    private static final Comparator<Cell> ORDER = new Comparator<Cell>() {
        public int compare(Cell a, Cell b) { return a.t != b.t ? a.t - b.t : b.r - a.r; }
    };

    private final Frame f;
    private final List<List<Integer>> kids = new ArrayList<List<Integer>>();
    private final int[] count;
    private final boolean[] isLeaf;

    private Layout(Frame f) {
        this.f = f;
        int n = f.nodes.size();
        count = new int[n];
        isLeaf = new boolean[n];
        for (int i = 0; i < n; i++) {
            kids.add(new ArrayList<Integer>());
            int p = f.nodes.get(i).parent;
            if (p >= 0) kids.get(p).add(i);
        }
        for (int i = n - 1; i >= 0; i--) {
            isLeaf[i] = test(i);
            if (isLeaf[i]) count[i]++;
            int p = f.nodes.get(i).parent;
            if (p >= 0) count[p] += count[i];
        }
    }

    /** A node that carries its own content. Containers whose description only aggregates children are skipped. */
    private boolean test(int i) {
        Frame.Node n = f.nodes.get(i);
        if (!n.is(Frame.VISIBLE) || n.r <= n.l || n.b <= n.t) return false;
        if (n.is(Frame.CHECKABLE)) return true;
        if (n.content().length() == 0) return false;
        return n.text.trim().length() > 0 || count[i] == 0;
    }

    private void leaves(int i, List<Integer> out) {
        if (isLeaf[i]) out.add(i);
        for (int k : kids.get(i)) leaves(k, out);
    }

    private static Cell cell(Frame.Node n, String raw) {
        Cell c = new Cell();
        c.raw = raw; c.l = n.l; c.t = n.t; c.r = n.r; c.b = n.b;
        if (raw.equals(n.hint) && n.text.trim().length() == 0 && n.desc.trim().length() == 0 && raw.trim().length() > 0) { c.label = Txt.clean(raw); c.raw = ""; }
        return c;
    }

    private static Cell checkbox(Frame.Node n) {
        Cell c = cell(n, "");
        c.label = ""; c.check = true; c.raw = n.is(Frame.CHECKED) ? "✓" : "✗";
        return c;
    }

    private List<Cell> cellsOf(List<Integer> ids) {
        List<Cell> out = new ArrayList<Cell>();
        for (int i : ids) {
            Frame.Node n = f.nodes.get(i);
            String s = n.content();
            if (n.is(Frame.CHECKABLE)) {
                out.add(checkbox(n));
                if (s.length() == 0) continue;
            }
            if (s.indexOf('\n') >= 0 && ids.size() <= 2) {
                int line = 0;
                for (String part : s.split("\n")) if (part.trim().length() > 0) {
                    Cell c = cell(n, part);
                    c.t = n.t + line; c.b = c.t + 1; line++;
                    out.add(c);
                }
            } else out.add(cell(n, s));
        }
        Collections.sort(out, ORDER);
        return out;
    }

    static boolean sameLine(Cell a, Cell b) {
        int mid = (a.t + a.b) / 2, other = (b.t + b.b) / 2;
        return (mid >= b.t && mid < b.b) || (other >= a.t && other < a.b);
    }

    /** Joins "label:" nodes with their values, splits inline "label: value", attaches lone unit words, types cells. */
    static List<Cell> pair(List<Cell> in) {
        List<Cell> list = new ArrayList<Cell>(in);
        for (int i = 0; i < list.size(); i++) {
            Cell c = list.get(i);
            String unit = c.check ? null : Txt.unitOf(Txt.value(c.raw));
            if (unit == null) continue;
            Cell best = near(list, c, true);
            if (best != null) {
                best.raw = best.raw + " " + unit;
                best.l = Math.min(best.l, c.l); best.r = Math.max(best.r, c.r);
                list.remove(i--);
            }
        }
        for (int i = 0; i < list.size(); i++) {
            Cell c = list.get(i);
            if (c.check) continue;
            String s = Txt.clean(c.raw);
            int at = Math.max(s.indexOf(':'), s.indexOf('：'));
            if (at <= 0 || at > 40 || !Txt.hasLetter(s.substring(0, at))) continue;
            String label = s.substring(0, at).trim(), rest = s.substring(at + 1).trim();
            if (rest.length() > 0) {
                // A colon inside a name ("set: spoon") is not a label. Split only "label : value" or a numeric value.
                boolean spaced = Character.isWhitespace(s.charAt(at - 1));
                boolean numeric = Txt.number(rest) != null && !(Character.isDigit(label.charAt(label.length() - 1)));
                if (spaced || numeric) { c.label = label; c.raw = rest; }
                continue;
            }
            Cell v = near(list, c, false);
            c.label = label;
            if (v == null) { c.raw = ""; continue; }
            c.raw = v.raw; c.l = Math.min(c.l, v.l); c.r = Math.max(c.r, v.r);
            int j = list.indexOf(v);
            list.remove(j);
            if (j < i) i--;
        }
        for (Cell c : list) c.type = c.check ? 'C' : Txt.type(c.raw);
        return list;
    }

    /** The adjacent value of a label, or the adjacent number of a unit. Never reaches across a wide gap. */
    private static Cell near(List<Cell> list, Cell c, boolean unit) {
        Cell best = null;
        int bestD = Integer.MAX_VALUE;
        // Width is included because clipping at the list edge shrinks the height.
        int limit = Math.max((c.b - c.t) * 5 / 2, (c.r - c.l) / 2);
        boolean rtl = false;
        for (char ch : c.raw.toCharArray()) if (ch >= '\u0600' && ch <= '\u06FF') rtl = true;
        for (Cell o : list) {
            if (o == c || o.check || !sameLine(c, o)) continue;
            if (unit ? (Txt.number(o.raw) == null || Txt.type(o.raw) == 'I') : (o.label.length() > 0 || o.raw.indexOf(':') >= 0)) continue;
            int d = Math.max(0, Math.max(c.l - o.r, o.l - c.r));
            if (d > limit) continue;
            // The value sits after its label in reading order.
            if (!unit && (rtl ? o.l > c.l : o.l < c.l)) d += 10000;
            if (d < bestD) { bestD = d; best = o; }
        }
        return best;
    }

    public static Page analyze(Frame f) {
        Layout a = new Layout(f);
        Page p = new Page();
        if (f.nodes.isEmpty()) return p;
        int scroller = -1, most = 0;
        for (int i = 0; i < f.nodes.size(); i++) {
            Frame.Node n = f.nodes.get(i);
            if (n.is(Frame.SCROLLABLE) && n.is(Frame.VISIBLE) && n.b - n.t >= f.h / 4 && a.count[i] > most) { most = a.count[i]; scroller = i; }
        }
        // Prefer the innermost list: a pager or page scroller around it must not define the clipping edges.
        for (int i = scroller + 1; scroller >= 0 && i < f.nodes.size(); i++) {
            Frame.Node n = f.nodes.get(i);
            if (!n.is(Frame.SCROLLABLE) || !n.is(Frame.VISIBLE) || n.b - n.t < f.h / 4 || a.count[i] * 10 < a.count[scroller] * 7) continue;
            for (int q = n.parent; q >= 0; q = f.nodes.get(q).parent) if (q == scroller) { scroller = i; most = a.count[i]; break; }
        }
        p.scrolling = scroller >= 0;
        int root = p.scrolling ? scroller : 0;
        Frame.Node area = f.nodes.get(root);
        p.left = area.l; p.top = area.t; p.right = area.r; p.bottom = area.b;

        List<Integer> inside = new ArrayList<Integer>();
        a.leaves(root, inside);
        boolean[] in = new boolean[f.nodes.size()];
        for (int i : inside) in[i] = true;
        List<Cell> outside = new ArrayList<Cell>();
        for (int i = 0; i < f.nodes.size(); i++) {
            if (!in[i] && a.isLeaf[i]) {
                Frame.Node n = f.nodes.get(i);
                if (n.is(Frame.CHECKABLE)) outside.add(checkbox(n));
                if (n.content().length() > 0) outside.add(cell(n, n.content()));
                if (n.b <= p.top + 1) p.keyTexts.add((n.is(Frame.SELECTED) ? "*" : "") + Txt.digits(Txt.clean(n.content())).replaceAll("\\d", ""));
            }
        }
        Collections.sort(outside, ORDER);
        p.context.addAll(pair(outside));

        int container = a.container(root);
        List<Integer> blocks = new ArrayList<Integer>();
        boolean tree;
        if (container >= 0) {
            for (int k : a.kids.get(container)) if (a.count[k] > 0) blocks.add(k);
            tree = true;
            // Anything beside the list (page header, footer) is context, never a record.
            boolean[] listed = new boolean[f.nodes.size()];
            List<Integer> ids = new ArrayList<Integer>();
            a.leaves(container, ids);
            for (int i : ids) listed[i] = true;
            List<Integer> rest = new ArrayList<Integer>();
            for (int i : inside) if (!listed[i]) rest.add(i);
            p.context.addAll(pair(a.cellsOf(rest)));
        } else {
            // Too few records to show repetition (one card, or a flat tree): descend through wrappers.
            int cur = root;
            while (true) {
                blocks.clear();
                for (int k : a.kids.get(cur)) if (a.count[k] > 0) blocks.add(k);
                if (blocks.size() != 1) break;
                Frame.Node only = f.nodes.get(blocks.get(0));
                if (a.count[blocks.get(0)] >= 2 && only.b - only.t < (p.bottom - p.top) * 6 / 10 && p.scrolling) break;
                if (a.kids.get(blocks.get(0)).isEmpty()) break;
                cur = blocks.get(0);
            }
            int rich = 0, merged = 0;
            for (int k : blocks) {
                if (a.count[k] >= 2) rich++;
                else if (f.nodes.get(k).content().indexOf('\n') >= 0) merged++;
            }
            tree = rich >= 2 || (merged >= 2 && merged * 3 >= blocks.size() * 2) || (p.scrolling && blocks.size() == 1 && rich == 1);
        }
        if (tree) {
            p.mode = "tree";
            for (int k : blocks) {
                List<Integer> ids = new ArrayList<Integer>();
                a.leaves(k, ids);
                Item it = item(pair(a.cellsOf(ids)), f.nodes.get(k).l, f.nodes.get(k).r);
                if (it == null) continue;
                it.top = f.nodes.get(k).t;
                it.bottom = f.nodes.get(k).b;
                it.row = a.rowOf(k);
                it.visual = a.visual(k);
                p.items.add(it);
            }
        } else flat(p, pair(a.cellsOf(inside)));

        Collections.sort(p.items, new Comparator<Item>() {
            public int compare(Item x, Item y) { return x.top / 12 != y.top / 12 ? x.top - y.top : y.r - x.r; }
        });
        int single = 0;
        for (Item it : p.items) {
            boolean one = it.cells.size() >= 2;
            for (Cell c : it.cells) if (!sameLine(c, it.cells.get(0))) one = false;
            if (one) single++;
            it.cutTop = p.scrolling && it.top <= p.top + 2;
            it.cutBottom = p.scrolling && it.bottom >= p.bottom - 2;
            it.edge = it.cutTop || it.cutBottom;
        }
        boolean boxed = p.scrolling && p.mode.equals("tree");
        p.table = p.items.size() > 1 && single * 10 >= p.items.size() * 6;
        if (!boxed && p.scrolling && !p.items.isEmpty()) {
            p.items.get(0).edge = true;
            p.items.get(p.items.size() - 1).edge = true;
        }
        return p;
    }

    /** The node whose children look most like repeated records, or -1. */
    private int container(int root) {
        int best = -1, bestCover = 0;
        for (int i = root; i < f.nodes.size(); i++) {
            if (kids.get(i).size() < 2 || count[i] <= bestCover || !under(i, root)) continue;
            for (int ref : kids.get(i)) {
                if (!rich(ref)) continue;
                List<Frame.Node> group = new ArrayList<Frame.Node>();
                int cover = 0;
                for (int k : kids.get(i)) {
                    int max = Math.max(count[k], count[ref]);
                    if (!rich(k) || !f.nodes.get(k).cls.equals(f.nodes.get(ref).cls) || Math.abs(count[k] - count[ref]) > Math.max(2, max * 2 / 5)) continue;
                    group.add(f.nodes.get(k));
                    cover += count[k];
                }
                if (group.size() >= 2 && cover > bestCover && cover * 2 >= count[root] && records(group)) { best = i; bestCover = cover; }
            }
        }
        return best;
    }

    private boolean under(int i, int root) {
        while (i > root) i = f.nodes.get(i).parent;
        return i == root;
    }

    private boolean rich(int k) { return count[k] >= 2 || (count[k] == 1 && f.nodes.get(k).content().indexOf('\n') >= 0); }

    /** Stacked rows, or a grid with at least two rows. Side-by-side columns of one card are neither. */
    private static boolean records(List<Frame.Node> g) {
        boolean stacked = true, disjoint = true, twoRows = false;
        for (int i = 0; i < g.size(); i++) for (int j = i + 1; j < g.size(); j++) {
            Frame.Node x = g.get(i), y = g.get(j);
            boolean apartY = x.b <= y.t + 2 || y.b <= x.t + 2;
            if (!apartY) stacked = false;
            else twoRows = true;
            if (!apartY && !(x.r <= y.l + 2 || y.r <= x.l + 2)) disjoint = false;
        }
        return stacked || (disjoint && twoRows);
    }

    private int rowOf(int i) {
        if (f.nodes.get(i).row >= 0) return f.nodes.get(i).row;
        for (int k : kids.get(i)) { int r = rowOf(k); if (r >= 0) return r; }
        return -1;
    }

    /** Image-like nodes with no text: meaning carried only visually. Recorded, never interpreted. */
    private String visual(int i) {
        Frame.Node n = f.nodes.get(i);
        String v = n.cls.contains("Image") && n.content().length() == 0 && n.is(Frame.VISIBLE)
                ? n.cls.substring(n.cls.lastIndexOf('.') + 1) + (n.id.length() > 0 ? "#" + n.id.substring(n.id.lastIndexOf('/') + 1) : "")
                + "[" + n.l + "," + n.t + "," + n.r + "," + n.b + "]" + (n.is(Frame.SELECTED) ? " selected" : "") + " " : "";
        for (int k : kids.get(i)) v += visual(k);
        return v;
    }

    private static Item item(List<Cell> cells, int l, int r) {
        if (cells.isEmpty()) return null;
        Item it = new Item();
        it.cells.addAll(cells);
        it.l = l; it.r = r; it.top = Integer.MAX_VALUE;
        for (Cell c : cells) { it.top = Math.min(it.top, c.t); it.bottom = Math.max(it.bottom, c.b); }
        return it;
    }

    /** Geometry fallback for flat trees (all text nodes are siblings). */
    private static void flat(Page p, List<Cell> cells) {
        List<List<Cell>> lines = new ArrayList<List<Cell>>();
        for (Cell c : cells) {
            List<Cell> last = lines.isEmpty() ? null : lines.get(lines.size() - 1);
            if (last != null && sameLine(c, last.get(0))) last.add(c);
            else { List<Cell> n = new ArrayList<Cell>(); n.add(c); lines.add(n); }
        }
        if (lines.isEmpty()) return;
        // A label that repeats marks one record per occurrence.
        Map<String, List<Integer>> labels = new HashMap<String, List<Integer>>();
        for (int i = 0; i < lines.size(); i++) for (Cell c : lines.get(i)) if (c.label.length() > 0) {
            if (!labels.containsKey(c.label)) labels.put(c.label, new ArrayList<Integer>());
            labels.get(c.label).add(i);
        }
        List<Integer> anchor = null;
        for (List<Integer> v : labels.values()) if (v.size() >= 2 && (anchor == null || v.size() > anchor.size() || (v.size() == anchor.size() && v.get(0) < anchor.get(0)))) anchor = v;
        List<Integer> cuts = new ArrayList<Integer>();
        int wide = 0;
        for (List<Cell> l : lines) if (l.size() >= 2) wide++;
        List<Integer> gaps = new ArrayList<Integer>();
        for (int i = 1; i < lines.size(); i++) gaps.add(gap(lines, i));
        List<Integer> sorted = new ArrayList<Integer>(gaps);
        Collections.sort(sorted);
        int median = sorted.isEmpty() ? 0 : Math.max(1, sorted.get(sorted.size() / 2));
        if (anchor != null) {
            p.mode = "flat-anchor";
            for (int a = 1; a < anchor.size(); a++) {
                int best = anchor.get(a);
                for (int i = anchor.get(a - 1) + 1; i <= anchor.get(a); i++) if (gap(lines, i) > gap(lines, best)) best = i;
                cuts.add(best);
            }
            // Rows clipped before the first or after the last anchor must not be glued to a neighbour:
            // cut wherever the spacing is at least the smallest spacing seen between two records.
            int between = Integer.MAX_VALUE;
            for (int c : cuts) between = Math.min(between, gap(lines, c));
            if (between > 0) for (int i = 1; i < lines.size(); i++) if (gap(lines, i) >= between && !cuts.contains(i)) cuts.add(i);
            Collections.sort(cuts);
        } else if (wide * 2 >= lines.size()) {
            p.mode = "flat-lines";
            for (int i = 1; i < lines.size(); i++) cuts.add(i);
        } else {
            p.mode = "flat-gaps";
            boolean any = false;
            for (int g : gaps) if (g > median * 18 / 10) any = true;
            for (int i = 1; i < lines.size(); i++) if (!any || gap(lines, i) > median * 18 / 10) cuts.add(i);
        }
        cuts.add(lines.size());
        int from = 0;
        for (int to : cuts) {
            List<Cell> c = new ArrayList<Cell>();
            for (int i = from; i < to; i++) c.addAll(lines.get(i));
            Item it = item(c, p.left, p.right);
            if (it != null) p.items.add(it);
            from = to;
        }
    }

    private static int gap(List<List<Cell>> lines, int i) {
        int bottom = 0, top = Integer.MAX_VALUE;
        for (Cell c : lines.get(i - 1)) bottom = Math.max(bottom, c.b);
        for (Cell c : lines.get(i)) top = Math.min(top, c.t);
        return top - bottom;
    }
}
