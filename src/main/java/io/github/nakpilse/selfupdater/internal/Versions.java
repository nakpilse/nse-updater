package io.github.nakpilse.selfupdater.internal;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Compares dotted version strings such as {@code 1.10.2}, {@code 2.0.0-RC1} or {@code v3.1}. */
public final class Versions {

    private static final Pattern NUM = Pattern.compile("\\d+");

    private Versions() {
    }

    /** @return negative, zero or positive like {@link Comparable#compareTo}. A missing version is the lowest. */
    public static int compare(String a, String b) {
        if (a == null || a.isBlank()) return (b == null || b.isBlank()) ? 0 : -1;
        if (b == null || b.isBlank()) return 1;
        String[] pa = core(a).split("\\.");
        String[] pb = core(b).split("\\.");
        for (int k = 0; k < Math.max(pa.length, pb.length); k++) {
            long x = k < pa.length ? num(pa[k]) : 0;
            long y = k < pb.length ? num(pb[k]) : 0;
            if (x != y) return Long.compare(x, y);
        }
        // equal numeric core: a release beats a pre-release (1.0.0 > 1.0.0-RC1)
        String qa = qualifier(a);
        String qb = qualifier(b);
        if (qa.isEmpty() != qb.isEmpty()) return qa.isEmpty() ? 1 : -1;
        return qa.compareToIgnoreCase(qb);
    }

    public static boolean isNewer(String candidate, String current) {
        return compare(candidate, current) > 0;
    }

    private static String strip(String v) {
        v = v.trim();
        return (v.startsWith("v") || v.startsWith("V")) ? v.substring(1) : v;
    }

    private static String core(String v) {
        String s = strip(v);
        int dash = s.indexOf('-');
        return dash >= 0 ? s.substring(0, dash) : s;
    }

    private static String qualifier(String v) {
        String s = strip(v);
        int dash = s.indexOf('-');
        return dash >= 0 ? s.substring(dash + 1) : "";
    }

    private static long num(String part) {
        Matcher m = NUM.matcher(part);
        return m.find() ? Long.parseLong(m.group()) : 0;
    }
}
