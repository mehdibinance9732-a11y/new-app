package ir.harvest;

import java.util.ArrayList;
import java.util.List;

/** One raw observation of a window. Also the journal and dump format (see HEADER). */
public final class Frame {
    public static final int VISIBLE = 1, CLICKABLE = 2, CHECKABLE = 4, CHECKED = 8, SCROLLABLE = 16, SELECTED = 32, PASSWORD = 64, IMPORTANT = 128;
    public static final String HEADER = "# F: time pkg windowId screenW screenH moving\n"
            + "# N: parent depth left top right bottom flags(1vis,2click,4checkable,8checked,16scroll,32selected,64password,128important) row col collRows class text contentDescription hint stateDescription paneTitle viewId\n"
            + "# E: end of frame. Fields are TAB separated; \\t \\n \\r \\\\ are escaped.\n";

    public static final class Node {
        public int parent = -1, depth, l, t, r, b, flags, row = -1, col = -1, rows = -1;
        public String cls = "", text = "", desc = "", hint = "", state = "", pane = "", id = "";
        public boolean is(int f) { return (flags & f) != 0; }
        /** Visible content, in priority order. Passwords are never returned. */
        public String content() {
            if (is(PASSWORD)) return "";
            if (text.trim().length() > 0) return text;
            if (desc.trim().length() > 0) return desc;
            if (state.trim().length() > 0 && !is(CHECKABLE)) return state;
            return hint.trim().length() > 0 ? hint : "";
        }
    }

    public long time;
    public String pkg = "";
    public int win, w = 1080, h = 2400;
    public boolean moving;
    public final List<Node> nodes = new ArrayList<Node>();

    public Node add(int parent, String cls, String text, int l, int t, int r, int b, int flags) {
        Node n = new Node();
        n.parent = parent; n.cls = cls; n.text = text; n.l = l; n.t = t; n.r = r; n.b = b; n.flags = flags;
        n.depth = parent < 0 ? 0 : nodes.get(parent).depth + 1;
        nodes.add(n);
        return n;
    }

    static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }

    static String unesc(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder o = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char d = s.charAt(++i);
                o.append(d == 't' ? '\t' : d == 'n' ? '\n' : d == 'r' ? '\r' : d);
            } else o.append(c);
        }
        return o.toString();
    }

    public void write(StringBuilder o) {
        o.append("F\t").append(time).append('\t').append(esc(pkg)).append('\t').append(win).append('\t').append(w).append('\t').append(h).append('\t').append(moving ? 1 : 0).append('\n');
        for (Node n : nodes) {
            int[] v = {n.parent, n.depth, n.l, n.t, n.r, n.b, n.flags, n.row, n.col, n.rows};
            o.append('N');
            for (int x : v) o.append('\t').append(x);
            String[] s = {n.cls, n.text, n.desc, n.hint, n.state, n.pane, n.id};
            for (String x : s) o.append('\t').append(esc(x));
            o.append('\n');
        }
        o.append("E\n");
    }

    /** Incremental parser; returns a frame when its E line arrives. Truncated or damaged frames are dropped and counted. */
    public static final class Parser {
        private Frame cur;
        public int damaged;
        public Frame line(String s) {
            try {
                String[] p = s.split("\t", -1);
                if (p[0].equals("F")) {
                    if (cur != null) damaged++;
                    cur = new Frame();
                    cur.time = Long.parseLong(p[1]); cur.pkg = unesc(p[2]); cur.win = Integer.parseInt(p[3]);
                    cur.w = Integer.parseInt(p[4]); cur.h = Integer.parseInt(p[5]); cur.moving = p[6].equals("1");
                } else if (p[0].equals("N") && cur != null) {
                    Node n = new Node();
                    int[] v = new int[10];
                    for (int i = 0; i < 10; i++) v[i] = Integer.parseInt(p[i + 1]);
                    n.parent = v[0]; n.depth = v[1]; n.l = v[2]; n.t = v[3]; n.r = v[4]; n.b = v[5]; n.flags = v[6]; n.row = v[7]; n.col = v[8]; n.rows = v[9];
                    n.cls = unesc(p[11]); n.text = unesc(p[12]); n.desc = unesc(p[13]); n.hint = unesc(p[14]); n.state = unesc(p[15]); n.pane = unesc(p[16]); n.id = unesc(p[17]);
                    if (n.parent >= cur.nodes.size()) throw new IllegalStateException("bad parent");
                    cur.nodes.add(n);
                } else if (p[0].equals("E") && cur != null) {
                    Frame f = cur; cur = null; return f;
                }
            } catch (RuntimeException e) {
                damaged++; cur = null;
            }
            return null;
        }
    }
}
