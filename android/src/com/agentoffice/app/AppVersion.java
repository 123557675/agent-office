package com.agentoffice.app;

/**
 * Single source of truth for the app version and the GitHub release endpoint.
 * scripts/build_apk.sh verifies AndroidManifest.xml matches these constants.
 */
public final class AppVersion {
    public static final String VERSION_NAME = "1.3.0";
    public static final int VERSION_CODE = 6;
    public static final String GITHUB_REPO = "123557675/agent-office";
    public static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/" + GITHUB_REPO + "/releases/latest";

    private AppVersion() {}

    public static String normalized(String value) {
        if (value == null) return "";
        String s = value.trim();
        while (s.startsWith("v") || s.startsWith("V")) s = s.substring(1).trim();
        int plus = s.indexOf('+');
        if (plus >= 0) s = s.substring(0, plus);
        return s;
    }

    /** Compares dotted numeric versions (optional leading v, optional -prerelease). */
    public static int compare(String a, String b) {
        String na = normalized(a);
        String nb = normalized(b);
        String[] apre = splitPre(na);
        String[] bpre = splitPre(nb);
        long[] ac = numericParts(apre[0]);
        long[] bc = numericParts(bpre[0]);
        int len = Math.max(ac.length, bc.length);
        for (int i = 0; i < len; i++) {
            long x = i < ac.length ? ac[i] : 0;
            long y = i < bc.length ? bc[i] : 0;
            if (x != y) return x < y ? -1 : 1;
        }
        boolean ap = !apre[1].isEmpty();
        boolean bp = !bpre[1].isEmpty();
        if (!ap && !bp) return 0;
        if (!ap) return 1;   // 1.1.0 > 1.1.0-beta
        if (!bp) return -1;
        String[] ai = apre[1].split("\\.");
        String[] bi = bpre[1].split("\\.");
        int n = Math.max(ai.length, bi.length);
        for (int i = 0; i < n; i++) {
            if (i >= ai.length) return -1;
            if (i >= bi.length) return 1;
            int c = compareIdentifier(ai[i], bi[i]);
            if (c != 0) return c;
        }
        return 0;
    }

    public static boolean isNewer(String candidate, String current) {
        return compare(candidate, current) > 0;
    }

    private static String[] splitPre(String s) {
        int dash = s.indexOf('-');
        if (dash < 0) return new String[]{s, ""};
        return new String[]{s.substring(0, dash), s.substring(dash + 1)};
    }

    private static long[] numericParts(String core) {
        if (core.isEmpty()) return new long[]{0};
        String[] parts = core.split("\\.");
        long[] out = new long[parts.length];
        for (int i = 0; i < parts.length; i++) out[i] = leadingNumber(parts[i]);
        return out;
    }

    private static long leadingNumber(String part) {
        long value = 0;
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (c < '0' || c > '9') break;
            if (value > (Long.MAX_VALUE - 9) / 10) return Long.MAX_VALUE;
            value = value * 10 + (c - '0');
        }
        return value;
    }

    private static int compareIdentifier(String a, String b) {
        boolean an = isNumeric(a);
        boolean bn = isNumeric(b);
        if (an && bn) {
            long x = leadingNumber(a), y = leadingNumber(b);
            return x == y ? 0 : (x < y ? -1 : 1);
        }
        if (an) return -1; // numeric identifiers sort before non-numeric
        if (bn) return 1;
        return a.compareTo(b);
    }

    private static boolean isNumeric(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }
}
