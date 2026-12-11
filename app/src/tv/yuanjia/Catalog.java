package tv.yuanjia;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

final class Catalog {
    static final String HOME = "home";
    static final String SETTINGS = "settings";
    static final String DOWNLOADS = "downloads";
    static final String ALL = "all";
    static final int TV_NO = 0;
    static final int TV_YES = 1;
    static final int TV_PARTIAL = 2;
    private static final int RECENT = 6;
    private static final int RECOMMENDED = 4;

    private static final int[] COLORS = {
            0xFF2B6BFF, 0xFFFF8A00, 0xFF00B341, 0xFFEC4141,
            0xFF2E9BFF, 0xFFFB7299, 0xFF3B7CFF, 0xFFFF6A2C,
            0xFF14B8A6, 0xFF7C5CFF, 0xFFF5A623, 0xFF5C6B86
    };

    final List<String> categories = new ArrayList<String>();
    final List<AppEntry> apps = new ArrayList<AppEntry>();

    /** Bundled catalog shipped inside the APK. */
    static Catalog load(Context context) throws Exception {
        return parse(readUtf8(context.getAssets().open("catalog.json")));
    }

    /** Parse catalog JSON text; throws when it is not a catalog. */
    static Catalog parse(String json) throws Exception {
        String text = json == null ? "" : json;
        if (text.length() > 0 && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        JSONObject root = new JSONObject(text);
        Catalog catalog = new Catalog();
        JSONArray categories = root.getJSONArray("categories");
        for (int i = 0; i < categories.length(); i++) {
            JSONObject category = categories.getJSONObject(i);
            String categoryId = category.getString("id");
            if (!catalog.categories.contains(categoryId)) {
                catalog.categories.add(categoryId);
            }
            JSONArray apps = category.getJSONArray("apps");
            for (int j = 0; j < apps.length(); j++) {
                catalog.apps.add(AppEntry.from(apps.getJSONObject(j), categoryId));
            }
        }
        return catalog;
    }

    private static String readUtf8(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] tmp = new byte[8192];
        int n;
        while ((n = in.read(tmp)) >= 0) {
            if (n == 0) {
                continue;
            }
            buf.write(tmp, 0, n);
        }
        in.close();
        return new String(buf.toByteArray(), "UTF-8");
    }

    List<AppEntry> hot() {
        return take(sortedByStars(apps), 8);
    }

    List<AppEntry> recent() {
        List<AppEntry> list = new ArrayList<AppEntry>(apps);
        Collections.sort(list, (a, b) -> {
            int byDate = b.published.compareTo(a.published);
            if (byDate != 0) {
                return byDate;
            }
            return b.stars - a.stars;
        });
        return take(list, RECENT);
    }

    List<AppEntry> recommended(AppEntry poster) {
        List<AppEntry> used = new ArrayList<AppEntry>();
        used.addAll(hot());
        used.addAll(recent());
        if (poster != null) {
            used.add(poster);
        }
        Random random = new Random();
        List<String> fresh = new ArrayList<String>(categories);
        List<String> drawn = new ArrayList<String>();
        List<AppEntry> picks = new ArrayList<AppEntry>();
        while (picks.size() < RECOMMENDED) {
            List<String> pool = categoriesWithEligible(fresh, used);
            if (pool.isEmpty()) {
                pool = categoriesWithEligible(drawn, used);
            }
            if (pool.isEmpty()) {
                break;
            }
            String nav = pool.get(random.nextInt(pool.size()));
            if (fresh.remove(nav)) {
                drawn.add(nav);
            }
            List<AppEntry> eligible = eligibleIn(nav, used);
            AppEntry pick = eligible.get(random.nextInt(eligible.size()));
            picks.add(pick);
            used.add(pick);
        }
        return picks;
    }

    private List<String> categoriesWithEligible(List<String> navs, List<AppEntry> used) {
        List<String> list = new ArrayList<String>();
        for (int i = 0; i < navs.size(); i++) {
            if (!eligibleIn(navs.get(i), used).isEmpty()) {
                list.add(navs.get(i));
            }
        }
        return list;
    }

    private List<AppEntry> eligibleIn(String nav, List<AppEntry> used) {
        List<AppEntry> list = new ArrayList<AppEntry>();
        for (int i = 0; i < apps.size(); i++) {
            AppEntry app = apps.get(i);
            if (nav.equals(app.nav) && app.tvKind == TV_YES && !used.contains(app)) {
                list.add(app);
            }
        }
        return list;
    }

    List<AppEntry> inNav(String nav) {
        List<AppEntry> list = new ArrayList<AppEntry>();
        for (int i = 0; i < apps.size(); i++) {
            AppEntry app = apps.get(i);
            if (nav.equals(app.nav)) {
                list.add(app);
            }
        }
        return sortedByStars(list);
    }

    List<AppEntry> allByStars() {
        return sortedByStars(apps);
    }

    AppEntry find(String name) {
        for (int i = 0; i < apps.size(); i++) {
            AppEntry app = apps.get(i);
            if (name.equals(app.name)) {
                return app;
            }
        }
        return null;
    }

    private static List<AppEntry> sortedByStars(List<AppEntry> source) {
        List<AppEntry> list = new ArrayList<AppEntry>(source);
        sortByStars(list);
        return list;
    }

    private static void sortByStars(List<AppEntry> list) {
        Collections.sort(list, (a, b) -> b.stars - a.stars);
    }

    private static List<AppEntry> take(List<AppEntry> list, int count) {
        if (list.size() <= count) {
            return list;
        }
        return new ArrayList<AppEntry>(list.subList(0, count));
    }

    interface Opener {
        void open(AppEntry app);
    }

    static final class AppEntry {
        /** Package name from catalog {@code id}; empty when an old catalog omits it. */
        final String id;
        final String name;
        final String description;
        /** Display version from {@code latest_release.version}. */
        final String version;
        /** APK {@code versionName} from {@code latest_release.version_name}; empty when missing. */
        final String versionName;
        final String published;
        final String license;
        final String notes;
        final String nav;
        final int stars;
        final int color;
        final int tvKind;
        final boolean prerelease;
        final String[] apkKeys;
        final String[] apkUrls;

        AppEntry(String id, String name, String description, String version, String versionName,
                 String published, String license, String notes,
                 String nav, int stars, int color, int tvKind, boolean prerelease,
                 String[] apkKeys, String[] apkUrls) {
            this.id = id;
            this.name = name;
            this.description = description;
            this.version = version;
            this.versionName = versionName;
            this.published = published;
            this.license = license;
            this.notes = notes;
            this.nav = nav;
            this.stars = stars;
            this.color = color;
            this.tvKind = tvKind;
            this.prerelease = prerelease;
            this.apkKeys = apkKeys;
            this.apkUrls = apkUrls;
        }

        String apkUrl(String[] abis) {
            if (abis != null) {
                for (int i = 0; i < abis.length; i++) {
                    String tv = findUrl("tv_" + abis[i]);
                    if (tv != null) {
                        return tv;
                    }
                    String exact = findUrl(abis[i]);
                    if (exact != null) {
                        return exact;
                    }
                }
            }
            String tvUniversal = findUrl("tv_universal");
            if (tvUniversal != null) {
                return tvUniversal;
            }
            String universal = findUrl("universal");
            if (universal != null) {
                return universal;
            }
            String soft = null;
            String any = null;
            for (int i = 0; i < apkKeys.length; i++) {
                if (any == null) {
                    any = apkUrls[i];
                }
                String key = apkKeys[i];
                if (key.endsWith("universal")
                        && key.indexOf("phone") < 0
                        && key.indexOf("mobile") < 0
                        && key.indexOf("legacy") < 0
                        && key.indexOf("root") < 0) {
                    soft = apkUrls[i];
                    break;
                }
            }
            return soft != null ? soft : any;
        }

        private String findUrl(String key) {
            for (int i = 0; i < apkKeys.length; i++) {
                if (key.equals(apkKeys[i])) {
                    return apkUrls[i];
                }
            }
            return null;
        }

        String letter() {
            if (name.length() == 0) {
                return "?";
            }
            int cp = name.codePointAt(0);
            if (cp >= 'a' && cp <= 'z') {
                cp = cp - 32;
            }
            return new String(Character.toChars(cp));
        }

        String starsLabel() {
            if (stars >= 10000) {
                int whole = stars / 10000;
                int frac = (stars % 10000) / 1000;
                if (frac == 0) {
                    return whole + "万";
                }
                return whole + "." + frac + "万";
            }
            return String.valueOf(stars);
        }

        static AppEntry from(JSONObject app, String nav) {
            String id = app.optString("id", "");
            String name = app.optString("name", "");
            String description = app.optString("description", "");
            JSONObject release = app.optJSONObject("latest_release");
            String version = release == null ? "" : release.optString("version", "");
            if (version.startsWith("v") || version.startsWith("V")) {
                version = version.substring(1);
            }
            String versionName = release == null ? "" : release.optString("version_name", "");
            String published = release == null ? "" : release.optString("published_at", "");
            boolean prerelease = release != null && release.optBoolean("prerelease", false);
            Object tv = app.opt("tv_friendly");
            int tvKind = TV_NO;
            if (Boolean.TRUE.equals(tv)) {
                tvKind = TV_YES;
            } else if ("partial".equals(tv)) {
                tvKind = TV_PARTIAL;
            }
            ArrayList<String> keys = new ArrayList<String>();
            ArrayList<String> urls = new ArrayList<String>();
            JSONObject downloads = app.optJSONObject("downloads");
            if (downloads != null) {
                Iterator<String> it = downloads.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    String url = downloads.optString(key, "");
                    if (isApk(url)) {
                        keys.add(key);
                        urls.add(url);
                    }
                }
            }
            int color = COLORS[Math.floorMod(name.hashCode(), COLORS.length)];
            return new AppEntry(
                    id,
                    name,
                    description,
                    version,
                    versionName,
                    published,
                    app.optString("license", ""),
                    app.optString("notes", ""),
                    nav,
                    app.optInt("stars", 0),
                    color,
                    tvKind,
                    prerelease,
                    keys.toArray(new String[keys.size()]),
                    urls.toArray(new String[urls.size()]));
        }

        private static boolean isApk(String url) {
            int query = url.indexOf('?');
            String path = query >= 0 ? url.substring(0, query) : url;
            return path.endsWith(".apk");
        }
    }
}
