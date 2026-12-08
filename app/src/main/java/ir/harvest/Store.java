package ir.harvest;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Files: sessions/<id>/journal.txt is the source of truth; everything else is derived from it. */
public final class Store {
    private Store() {}

    public static byte[] utf8(String s) {
        try { return s.getBytes("UTF-8"); } catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    public static String read(File f) {
        if (!f.exists()) return "";
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                return o.toString("UTF-8");
            } finally { in.close(); }
        } catch (IOException e) {
            return "";
        }
    }

    public static void write(File f, byte[] data) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        FileOutputStream o = new FileOutputStream(tmp);
        try { o.write(data); o.getFD().sync(); } finally { o.close(); }
        if (!tmp.renameTo(f)) throw new IOException("rename failed: " + f);
    }

    /** Line "S" in the journal is the user's "new sheet" mark. */
    public static Engine replay(File journal) throws IOException {
        Engine e = new Engine();
        Frame.Parser p = new Frame.Parser();
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(journal), "UTF-8"));
        try {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.equals("S")) e.newSheet();
                else {
                    Frame f = p.line(line);
                    if (f != null) e.add(f);
                }
            }
        } finally { r.close(); }
        e.damaged = p.damaged;
        return e;
    }

    public static List<File> export(Engine e, Profile prof, File dir) throws IOException {
        List<Export.Table> t = Export.tables(e, prof);
        List<File> out = new ArrayList<File>();
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) if (f.getName().startsWith("harvest") && !f.delete()) throw new IOException("cannot replace " + f);
        if (t.isEmpty()) return out;
        File x = new File(dir, "harvest.xlsx");
        OutputStream o = new FileOutputStream(x);
        try { Export.xlsx(t, o); } finally { o.close(); }
        out.add(x);
        for (int i = 0; i < t.size(); i++) {
            File c = new File(dir, "harvest-sheet" + (i + 1) + ".csv");
            write(c, utf8(Export.csv(t.get(i))));
            out.add(c);
        }
        File s = new File(dir, "harvest-simple.json"), full = new File(dir, "harvest-full.json");
        write(s, utf8(Export.json(t, false)));
        write(full, utf8(Export.json(t, true)));
        out.add(s);
        out.add(full);
        return out;
    }
}
