package ir.harvest;

import java.util.LinkedHashMap;
import java.util.Map;

/** Remembered user corrections, keyed by package and column key. Survives re-scrolling and new sessions. */
public final class Profile {
    public static final class Fix {
        public String name = "", type = "", into = "";
        public boolean hidden;
        public int move;
    }

    private final Map<String, Fix> fixes = new LinkedHashMap<String, Fix>();

    public Fix get(String pkg, String key) {
        Fix f = fixes.get(pkg + "\t" + key);
        if (f != null || !(key.startsWith("G:") || key.startsWith("T:"))) return f;
        // Geometric keys may differ by a few percent between sessions.
        int at = key.lastIndexOf(':');
        try {
            int x = Integer.parseInt(key.substring(at + 1));
            for (int d = 1; d <= 4; d++) for (int s = -1; s <= 1; s += 2) {
                f = fixes.get(pkg + "\t" + key.substring(0, at + 1) + (x + d * s));
                if (f != null) return f;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return null;
    }

    /** The fix that currently applies to a column, creating one if none does. */
    public Fix edit(String pkg, String key) {
        Fix f = get(pkg, key);
        return f != null ? f : exact(pkg, key);
    }

    private Fix exact(String pkg, String key) {
        Fix f = fixes.get(pkg + "\t" + key);
        if (f == null) { f = new Fix(); fixes.put(pkg + "\t" + key, f); }
        return f;
    }

    public String save() {
        StringBuilder o = new StringBuilder();
        for (Map.Entry<String, Fix> e : fixes.entrySet()) {
            Fix f = e.getValue();
            o.append(e.getKey()).append('\t').append(Frame.esc(f.name)).append('\t').append(f.type).append('\t').append(f.into).append('\t').append(f.hidden ? 1 : 0).append('\t').append(f.move).append('\n');
        }
        return o.toString();
    }

    public static Profile load(String s) {
        Profile p = new Profile();
        for (String line : s.split("\n")) {
            String[] a = line.split("\t", -1);
            if (a.length != 7) continue;
            Fix f = p.exact(a[0], a[1]);
            f.name = Frame.unesc(a[2]); f.type = a[3]; f.into = a[4]; f.hidden = a[5].equals("1");
            try { f.move = Integer.parseInt(a[6]); } catch (NumberFormatException e) { f.move = 0; }
        }
        return p;
    }
}
