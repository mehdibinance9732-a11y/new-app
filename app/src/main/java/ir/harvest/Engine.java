package ir.harvest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Routes frames to datasets. Replaying the journal through a new Engine reproduces the session exactly. */
public final class Engine {
    public final List<Dataset> sets = new ArrayList<Dataset>();
    public Dataset current;
    public int frames, damaged;
    private boolean forceNew;

    public void newSheet() { forceNew = true; }

    public Dataset add(Frame f) {
        Layout.Page p = Layout.analyze(f);
        if (p.items.isEmpty()) return current;
        frames++;
        Dataset d = null;
        if (!forceNew) {
            if (current != null && (same(current, f, p) || (current.pkg.equals(f.pkg) && current.overlaps(p)))) d = current;
            else for (Dataset x : sets) if (same(x, f, p)) d = x;
        }
        if (d == null) {
            d = new Dataset(f.pkg);
            d.keyTexts.addAll(p.keyTexts);
            for (String s : p.keyTexts) if (Txt.hasLetter(s) && d.title.length() == 0) d.title = s.replace("*", "");
            sets.add(d);
            forceNew = false;
        }
        current = d;
        d.add(p);
        return d;
    }

    private static boolean same(Dataset d, Frame f, Layout.Page p) {
        if (!d.pkg.equals(f.pkg)) return false;
        Set<String> a = new HashSet<String>(d.keyTexts), b = new HashSet<String>(p.keyTexts);
        if (a.isEmpty() && b.isEmpty()) return true;
        Set<String> both = new HashSet<String>(a);
        both.retainAll(b);
        a.addAll(b);
        return both.size() * 10 >= a.size() * 6;
    }
}
