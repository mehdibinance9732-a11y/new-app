package ir.harvest;

import java.util.regex.Pattern;

/** Text normalization. Raw text is always kept separately; this only derives views. */
public final class Txt {
    private static final Pattern NUM = Pattern.compile("-?\\d+(\\.\\d+)?");
    private static final Pattern GROUPED = Pattern.compile("-?\\d{1,3}([,\u066C\u060C]\\d{3})+([.\u066B]\\d+)?");
    private static final String[] UNITS = {"ریال", "ريال", "تومان", "%", "٪", "درصد"};

    private Txt() {}

    public static String digits(String s) {
        StringBuilder o = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u06F0' && c <= '\u06F9') c = (char) ('0' + c - '\u06F0');
            else if (c >= '\u0660' && c <= '\u0669') c = (char) ('0' + c - '\u0660');
            o.append(c);
        }
        return o.toString();
    }

    /** Removes bidi controls and collapses whitespace. ZWNJ is meaningful in Persian and is kept. */
    public static String clean(String s) {
        StringBuilder o = new StringBuilder(s.length());
        boolean space = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u200E' || c == '\u200F' || c == '\u061C' || c == '\uFEFF' || (c >= '\u202A' && c <= '\u202E') || (c >= '\u2066' && c <= '\u2069')) continue;
            if (Character.isWhitespace(c) || c == '\u00A0') { space = o.length() > 0; continue; }
            if (c < 32 || c == '\uFFFE' || c == '\uFFFF') continue;
            if (space) o.append(' ');
            space = false;
            o.append(c);
        }
        return o.toString();
    }

    /** clean() plus removal of decorative leading/trailing markers such as **. */
    public static String value(String s) {
        return clean(s).replaceAll("^[*•★]+\\s*|\\s*[*•★]+$", "");
    }

    public static String unitOf(String s) {
        for (String u : UNITS) if (s.equals(u)) return u;
        return null;
    }

    /** Returns {number, unit} when the whole string is a number with an optional unit, else null. */
    public static String[] number(String s) {
        String v = value(s), unit = "";
        for (String u : UNITS) {
            if (v.length() > u.length() && v.endsWith(u)) { unit = u; v = v.substring(0, v.length() - u.length()).trim(); break; }
            if (v.length() > u.length() && v.startsWith(u)) { unit = u; v = v.substring(u.length()).trim(); break; }
        }
        v = digits(v).replace('\u2212', '-');
        if (GROUPED.matcher(v).matches()) v = v.replaceAll("[,\u066C\u060C]", "");
        v = v.replace('\u066B', '.');
        return NUM.matcher(v).matches() ? new String[]{v, unit} : null;
    }

    /** 'I' identifier (barcode, leading zero), 'N' number, 'T' text. */
    public static char type(String s) {
        String[] n = number(s);
        if (n == null) return 'T';
        String d = digits(value(s));
        if (n[1].length() == 0 && d.matches("\\d+") && (d.length() >= 8 || (d.length() > 1 && d.charAt(0) == '0'))) return 'I';
        return 'N';
    }

    public static boolean hasLetter(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) return true;
        return false;
    }

    /** CSV formula-injection guard. Plain signed numbers are left untouched. */
    public static boolean dangerous(String s) {
        if (s.length() == 0) return false;
        char c = s.charAt(0);
        if ("=+-@\t\r＝＋－＠".indexOf(c) < 0) return false;
        return !s.matches("[+-]?\\d+(\\.\\d+)?");
    }
}
