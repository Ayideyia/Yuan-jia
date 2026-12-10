package tv.yuanjia;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.TimeZone;

/**
 * App catalog of this app version: the bundled {@code assets/catalog.json}, a
 * cached copy downloaded from the GitHub release of the installed version
 * ({@code releases/download/v<versionName>/catalog.json}), and the silent
 * background refresh that keeps the cache fresh (24 h).
 *
 * <p>The cache and its timestamps are kept per release tag, so a new app
 * version starts from its own bundled catalog instead of the previous
 * version's downloaded one.
 */
final class CatalogSync {
    private static final String RELEASE_BASE = "https://github.com/Ayideyia/Yuan-jia/releases/download/";
    private static final String PREFS = "catalog_sync";
    private static final String DIR = "catalog";
    private static final long MAX_AGE_MS = 24L * 60L * 60L * 1000L;
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 20000;

    interface Listener {
        /** Main thread. The remote catalog of this version was fetched and stored. */
        void onCatalogFetched(Result result);
    }

    /** The catalog shown at startup and the JSON text it was parsed from. */
    static final class Local {
        final Catalog catalog;
        final String raw;

        Local(Catalog catalog, String raw) {
            this.catalog = catalog;
            this.raw = raw;
        }
    }

    static final class Result {
        final Catalog catalog;
        final String raw;
        /** True when {@link #raw} differs from the catalog text shown before this fetch. */
        final boolean changed;

        Result(Catalog catalog, String raw, boolean changed) {
            this.catalog = catalog;
            this.raw = raw;
            this.changed = changed;
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();
    /** Process-wide: only one fetch in flight. */
    private static boolean inFlight;
    /** Process-wide: a fetch failed since this process started; retry on the next cold start. */
    private static boolean failedThisProcess;
    private static Listener listener;
    /** JSON text of the catalog currently shown by the UI; main thread only. */
    private static String shownRaw;

    private CatalogSync() {
    }

    static void setListener(Listener value) {
        listener = value;
    }

    /**
     * Startup catalog, never touching the network: the cached download of this
     * version if it exists and parses, otherwise the bundled asset.
     */
    static Local loadLocal(Context context) throws Exception {
        Context app = context.getApplicationContext();
        File cached = cacheFile(app);
        if (cached.isFile()) {
            try {
                String raw = readUtf8(new FileInputStream(cached));
                Catalog catalog = Catalog.parse(raw);
                shownRaw = raw;
                return new Local(catalog, raw);
            } catch (Exception broken) {
                // Unreadable cache: fall back to the bundled catalog and fetch again.
                cached.delete();
                prefs(app).edit().remove(fetchedKey(app)).remove(updatedKey(app)).apply();
            }
        }
        String raw = readUtf8(app.getAssets().open("catalog.json"));
        Catalog catalog = Catalog.parse(raw);
        shownRaw = raw;
        return new Local(catalog, raw);
    }

    /** The UI now shows this catalog text (after applying a fetched catalog). */
    static void markShown(String raw) {
        shownRaw = raw;
    }

    /**
     * Start one background fetch of this version's catalog when it is due:
     * never fetched successfully, 24 h since the last success, or the cached
     * file is gone. After a failure nothing is retried until the next cold start.
     */
    static void refreshIfDue(Context context) {
        final Context app = context.getApplicationContext();
        synchronized (LOCK) {
            if (inFlight || failedThisProcess || !due(app)) {
                return;
            }
            inFlight = true;
        }
        Thread worker = new Thread(() -> fetch(app), "catalog-sync");
        worker.start();
    }

    private static boolean due(Context app) {
        long fetched = prefs(app).getLong(fetchedKey(app), 0L);
        if (fetched <= 0L || !cacheFile(app).isFile()) {
            return true;
        }
        long age = System.currentTimeMillis() - fetched;
        // A clock set back before the recorded fetch counts as expired.
        return age < 0L || age >= MAX_AGE_MS;
    }

    private static void fetch(Context app) {
        Result result = null;
        try {
            Download download = download(app);
            Catalog catalog = Catalog.parse(download.text);
            long now = System.currentTimeMillis();
            long updated = download.lastModified > 0L ? download.lastModified : now;
            writeAtomically(cacheFile(app), download.bytes);
            prefs(app).edit()
                    .putLong(fetchedKey(app), now)
                    .putLong(updatedKey(app), updated)
                    .apply();
            result = new Result(catalog, download.text, false);
        } catch (Exception error) {
            synchronized (LOCK) {
                failedThisProcess = true;
            }
        } finally {
            synchronized (LOCK) {
                inFlight = false;
            }
        }
        if (result == null) {
            return;
        }
        final Result fetched = result;
        MAIN.post(() -> {
            boolean changed = shownRaw == null || !sameText(shownRaw, fetched.raw);
            Listener target = listener;
            if (target != null) {
                target.onCatalogFetched(new Result(fetched.catalog, fetched.raw, changed));
            }
        });
    }

    private static boolean sameText(String a, String b) {
        return stripBom(a).equals(stripBom(b));
    }

    private static final class Download {
        final byte[] bytes;
        final String text;
        final long lastModified;

        Download(byte[] bytes, String text, long lastModified) {
            this.bytes = bytes;
            this.text = text;
            this.lastModified = lastModified;
        }
    }

    private static Download download(Context app) throws Exception {
        Proxy proxy = DownloadProxy.proxy(app);
        URL target = new URL(catalogUrl(versionName(app)));
        HttpURLConnection conn = proxy == null
                ? (HttpURLConnection) target.openConnection()
                : (HttpURLConnection) target.openConnection(proxy);
        try {
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent", "Yuanjia");
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code);
            }
            // Headers of the final response, after GitHub's redirect to the asset host.
            long lastModified = parseHttpDate(conn.getHeaderField("Last-Modified"));
            byte[] bytes = readBytes(conn.getInputStream());
            return new Download(bytes, new String(bytes, "UTF-8"), lastModified);
        } finally {
            conn.disconnect();
        }
    }

    /**
     * {@code https://github.com/Ayideyia/Yuan-jia/releases/download/v<versionName>/catalog.json}.
     * A versionName that already starts with "v" is not prefixed again.
     */
    static String catalogUrl(String versionName) {
        return RELEASE_BASE + releaseTag(versionName) + "/catalog.json";
    }

    static String releaseTag(String versionName) {
        String version = versionName == null ? "" : versionName.trim();
        if (version.startsWith("v") || version.startsWith("V")) {
            return "v" + version.substring(1);
        }
        return "v" + version;
    }

    /** Update time of the remote catalog asset of this version, 0 if never fetched. */
    static long updatedAt(Context context) {
        Context app = context.getApplicationContext();
        return prefs(app).getLong(updatedKey(app), 0L);
    }

    private static long parseHttpDate(String value) {
        if (value == null || value.trim().length() == 0) {
            return 0L;
        }
        SimpleDateFormat format = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("GMT"));
        format.setLenient(false);
        ParsePosition position = new ParsePosition(0);
        java.util.Date date = format.parse(value.trim(), position);
        if (date == null || position.getIndex() != value.trim().length()) {
            return 0L;
        }
        return date.getTime();
    }

    private static File cacheFile(Context app) {
        File dir = new File(app.getFilesDir(), DIR);
        String name = releaseTag(versionName(app)).replaceAll("[^A-Za-z0-9._-]", "_");
        return new File(dir, "catalog-" + name + ".json");
    }

    private static String fetchedKey(Context app) {
        return "fetched_at:" + releaseTag(versionName(app));
    }

    private static String updatedKey(Context app) {
        return "updated_at:" + releaseTag(versionName(app));
    }

    private static SharedPreferences prefs(Context app) {
        return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String versionName(Context context) {
        try {
            PackageInfo info;
            if (Build.VERSION.SDK_INT >= 33) {
                info = context.getPackageManager().getPackageInfo(
                        context.getPackageName(), PackageManager.PackageInfoFlags.of(0));
            } else {
                info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            }
            return info.versionName == null ? "" : info.versionName;
        } catch (PackageManager.NameNotFoundException error) {
            return "";
        }
    }

    private static void writeAtomically(File target, byte[] bytes) throws IOException {
        File dir = target.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("mkdir " + dir);
        }
        File tmp = new File(dir, target.getName() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(bytes);
            out.getFD().sync();
        } finally {
            out.close();
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            throw new IOException("rename " + target);
        }
    }

    private static String readUtf8(InputStream in) throws IOException {
        try {
            return new String(readBytes(in), "UTF-8");
        } finally {
            in.close();
        }
    }

    private static byte[] readBytes(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] tmp = new byte[8192];
        int n;
        while ((n = in.read(tmp)) >= 0) {
            if (n == 0) {
                continue;
            }
            buf.write(tmp, 0, n);
            if (buf.size() > MAX_BYTES) {
                throw new IOException("catalog too large");
            }
        }
        return buf.toByteArray();
    }

    private static String stripBom(String text) {
        if (text.length() > 0 && text.charAt(0) == '\uFEFF') {
            return text.substring(1);
        }
        return text;
    }
}
