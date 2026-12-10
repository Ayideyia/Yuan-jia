package tv.yuanjia;

import java.util.ArrayList;
import java.util.List;

/**
 * Catalog / package version helpers. Leading {@code v}/{@code V} is ignored;
 * letter suffixes on a numeric segment (for example {@code 32.80s}) are ignored;
 * missing segments count as {@code 0} so {@code 1.0} equals {@code 1.0.0}.
 */
final class Versions {
    private Versions() {
    }

    /** Strip a single leading {@code v} or {@code V}. */
    static String strip(String version) {
        if (version == null) {
            return "";
        }
        if (version.length() > 0 && (version.charAt(0) == 'v' || version.charAt(0) == 'V')) {
            return version.substring(1);
        }
        return version;
    }

    /**
     * Whether {@code catalogVersion} is numerically newer than {@code installedVersion}.
     * Returns false when the values are equal, when the catalog is older, or when they
     * cannot be compared as dotted numeric versions.
     */
    static boolean catalogNewer(String catalogVersion, String installedVersion) {
        Integer cmp = compareNumeric(catalogVersion, installedVersion);
        return cmp != null && cmp > 0;
    }

    /**
     * Compare two versions by numeric segments.
     *
     * @return negative / zero / positive when left is older / equal / newer than right;
     *         {@code null} when either side has no numeric segment to compare
     */
    static Integer compareNumeric(String left, String right) {
        List<Integer> a = numericSegments(strip(left));
        List<Integer> b = numericSegments(strip(right));
        if (a.isEmpty() || b.isEmpty()) {
            return null;
        }
        int n = Math.max(a.size(), b.size());
        for (int i = 0; i < n; i++) {
            int av = i < a.size() ? a.get(i) : 0;
            int bv = i < b.size() ? b.get(i) : 0;
            if (av != bv) {
                return av < bv ? -1 : 1;
            }
        }
        return 0;
    }

    /**
     * Leading digits of each dot-separated segment; letter suffixes are dropped.
     * Segments with no digits are skipped.
     */
    static List<Integer> numericSegments(String version) {
        ArrayList<Integer> out = new ArrayList<Integer>();
        if (version == null || version.length() == 0) {
            return out;
        }
        int start = 0;
        while (start <= version.length()) {
            int dot = version.indexOf('.', start);
            String part = dot < 0 ? version.substring(start) : version.substring(start, dot);
            Integer value = leadingDigits(part);
            if (value != null) {
                out.add(value);
            }
            if (dot < 0) {
                break;
            }
            start = dot + 1;
        }
        return out;
    }

    private static Integer leadingDigits(String part) {
        if (part == null || part.length() == 0) {
            return null;
        }
        int i = 0;
        while (i < part.length()) {
            char c = part.charAt(i);
            if (c < '0' || c > '9') {
                break;
            }
            i++;
        }
        if (i == 0) {
            return null;
        }
        try {
            return Integer.parseInt(part.substring(0, i));
        } catch (NumberFormatException error) {
            return null;
        }
    }
}
