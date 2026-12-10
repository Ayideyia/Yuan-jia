package tv.yuanjia;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;

/** Installs an already downloaded apk. The session lives with the process, not with one page. */
final class Installer {
    static final String ACTION = "tv.yuanjia.INSTALL_COMMIT";

    private static Installer instance;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context source, Intent intent) {
            onInstallResult(intent);
        }
    };

    private WeakReference<Activity> foreground = new WeakReference<Activity>(null);
    private int waitingKey;
    private String waitingName;
    private String waitingVersion;
    private File waitingFile;
    private String pendingPackage = "";
    private String pendingName = "";
    private boolean busy;

    private Installer(Context context) {
        this.context = context.getApplicationContext();
        IntentFilter filter = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= 33) {
            this.context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            this.context.registerReceiver(receiver, filter);
        }
    }

    static Installer get(Context context) {
        if (instance == null) {
            instance = new Installer(context);
        }
        return instance;
    }

    void attach(Activity activity) {
        foreground = new WeakReference<Activity>(activity);
    }

    void detach(Activity activity) {
        Activity current = foreground.get();
        if (current == activity) {
            foreground = new WeakReference<Activity>(null);
        }
    }

    Activity foreground() {
        return foreground.get();
    }

    void install(Activity activity, String name, String version, File file) {
        if (file == null || !file.exists()) {
            Downloads.get(context).installFailed(name, activity.getString(R.string.no_apk));
            return;
        }
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            waitingKey = System.identityHashCode(activity);
            waitingName = name;
            waitingVersion = version;
            waitingFile = file;
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                intent.setData(Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(intent);
                Downloads.get(context).note(name, activity.getString(R.string.install_need_permission));
            } catch (android.content.ActivityNotFoundException error) {
                clearWaiting();
                Downloads.get(context).note(name, activity.getString(R.string.install_permission_missing));
            }
            return;
        }
        if (busy) {
            return;
        }
        begin(name, version, file);
    }

    void resumePermission(Activity activity) {
        if (waitingName == null || System.identityHashCode(activity) != waitingKey) {
            return;
        }
        String name = waitingName;
        String version = waitingVersion;
        File file = waitingFile;
        clearWaiting();
        if (activity.getPackageManager().canRequestPackageInstalls()) {
            install(activity, name, version, file);
        } else {
            Downloads.get(context).note(name, activity.getString(R.string.install_permission_denied));
        }
    }

    /**
     * Catalog row for this store itself: download URL points at
     * {@code github.com/Ayideyia/Yuan-jia} release APKs.
     */
    boolean isSelf(Catalog.AppEntry app) {
        if (app == null || app.apkUrls == null) {
            return false;
        }
        for (int i = 0; i < app.apkUrls.length; i++) {
            if (isSelfDownloadUrl(app.apkUrls[i])) {
                return true;
            }
        }
        return false;
    }

    /**
     * Installed and already at the catalog version (no update offered).
     * Own app uses PackageManager versionName vs catalog; other apps use the
     * remembered catalog version string from a prior install through this store.
     */
    boolean isCurrent(Catalog.AppEntry app) {
        if (isSelf(app)) {
            return isInstalled(app) && !hasUpdate(app);
        }
        return isInstalled(app) && app.version.equals(prefs().getString(verKey(app.name), ""));
    }

    /**
     * Present on the device. Own app is detected via PackageManager even when
     * it was not installed through this store; other apps need a remembered
     * package in prefs.
     */
    boolean isInstalled(Catalog.AppEntry app) {
        if (isSelf(app)) {
            try {
                installedInfo(context.getPackageName());
                return true;
            } catch (PackageManager.NameNotFoundException error) {
                return false;
            }
        }
        String pkg = prefs().getString(pkgKey(app.name), "");
        if (pkg.length() == 0) {
            return false;
        }
        try {
            installedInfo(pkg);
            return true;
        } catch (PackageManager.NameNotFoundException error) {
            return false;
        }
    }

    /**
     * Catalog version is newer than what is on the device. Own app uses numeric
     * version comparison against the installed package; other apps treat a
     * remembered install whose catalog version string differs as an update.
     */
    boolean hasUpdate(Catalog.AppEntry app) {
        if (isSelf(app)) {
            String installed = installedVersionName(context.getPackageName());
            if (installed == null) {
                return false;
            }
            return Versions.catalogNewer(app.version, installed);
        }
        return isInstalled(app) && !app.version.equals(prefs().getString(verKey(app.name), ""));
    }

    /**
     * Open another app installed through this store. Do not call for the own
     * app when it is already current — that would only restart ourselves.
     */
    void launch(Activity activity, Catalog.AppEntry app) {
        if (isSelf(app)) {
            return;
        }
        String pkg = prefs().getString(pkgKey(app.name), "");
        PackageManager pm = activity.getPackageManager();
        Intent launch = pkg.length() == 0 ? null : pm.getLaunchIntentForPackage(pkg);
        if (launch == null && pkg.length() > 0) {
            launch = leanbackIntent(pm, pkg);
        }
        if (launch == null) {
            Downloads.get(context).note(app.name, activity.getString(R.string.open_failed));
            return;
        }
        activity.startActivity(launch);
    }

    private static boolean isSelfDownloadUrl(String url) {
        if (url == null || url.length() == 0) {
            return false;
        }
        int scheme = url.indexOf("://");
        String path = scheme >= 0 ? url.substring(scheme + 3) : url;
        return path.startsWith("github.com/Ayideyia/Yuan-jia/releases/")
                && path.toLowerCase().contains(".apk");
    }

    private String installedVersionName(String pkg) {
        try {
            PackageInfo info = installedInfo(pkg);
            return info.versionName;
        } catch (PackageManager.NameNotFoundException error) {
            return null;
        }
    }

    private void begin(final String name, final String version, final File file) {
        busy = true;
        pendingName = name;
        Downloads.get(context).markInstalling(name);
        new Thread(() -> {
            try {
                commit(name, version, file);
            } catch (Exception error) {
                String detail = error.getMessage();
                String message = context.getString(R.string.install_failed);
                if (detail != null && detail.length() > 0 && detail.length() < 80) {
                    message = message + "：" + detail;
                }
                fail(name, message);
            }
        }, "install").start();
    }

    private void commit(String name, String version, File file) throws Exception {
        file.setReadable(true, false);
        PackageInfo archive = archiveInfo(file.getAbsolutePath());
        ApkMeta meta = ApkMeta.read(file);
        pendingPackage = packageOf(archive, meta);
        if (pendingPackage.length() > 0 && alreadyCurrent(pendingPackage, archive, meta, version)) {
            succeed(name, version, pendingPackage);
            return;
        }
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setSize(file.length());
        params.setInstallReason(PackageManager.INSTALL_REASON_USER);
        if (pendingPackage.length() > 0) {
            params.setAppPackageName(pendingPackage);
        }
        final int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);
        try {
            try (InputStream source = new FileInputStream(file);
                 OutputStream dest = session.openWrite("base.apk", 0, file.length())) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = source.read(buf)) >= 0) {
                    if (n > 0) {
                        dest.write(buf, 0, n);
                    }
                }
                session.fsync(dest);
            }
            Intent callback = new Intent(ACTION);
            callback.setPackage(context.getPackageName());
            callback.putExtra("name", name);
            callback.putExtra("version", version);
            callback.putExtra("pkg", pendingPackage);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                flags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent pending = PendingIntent.getBroadcast(context, sessionId, callback, flags);
            session.commit(pending.getIntentSender());
        } catch (Exception error) {
            session.abandon();
            throw error;
        } finally {
            session.close();
        }
    }

    private void onInstallResult(Intent intent) {
        final String name = intent.getStringExtra("name");
        final String version = intent.getStringExtra("version");
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = confirmIntent(intent);
            if (confirm != null) {
                launchConfirm(confirm);
                Downloads.get(context).note(name, context.getString(R.string.install_confirm));
            } else {
                busy = false;
                Downloads.get(context).installFailed(name, context.getString(R.string.install_failed));
            }
            return;
        }
        busy = false;
        if (status == PackageInstaller.STATUS_SUCCESS) {
            String pkg = intent.getStringExtra("pkg");
            if (pkg == null || pkg.length() == 0) {
                pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME);
            }
            if (pkg == null || pkg.length() == 0) {
                pkg = pendingPackage;
            }
            if (name != null && pkg != null && pkg.length() > 0) {
                remember(name, version == null ? "" : version, pkg);
            }
            Downloads.get(context).installed(name);
            return;
        }
        String detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String message = context.getString(R.string.install_failed);
        if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            message = context.getString(R.string.install_aborted);
        } else if (status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE) {
            message = context.getString(R.string.install_incompatible);
        } else if (detail != null && detail.length() > 0) {
            if (detail.length() > 48) {
                detail = detail.substring(0, 48);
            }
            message = message + "：" + detail;
        }
        Downloads.get(context).installFailed(name == null ? pendingName : name, message);
    }

    private void succeed(final String name, final String version, final String pkg) {
        main.post(() -> {
            busy = false;
            if (pkg != null && pkg.length() > 0) {
                remember(name, version, pkg);
            }
            Downloads.get(context).installed(name);
        });
    }

    private void fail(final String name, final String message) {
        main.post(() -> {
            busy = false;
            Downloads.get(context).installFailed(name, message);
        });
    }

    private void launchConfirm(Intent confirm) {
        Activity host = foreground.get();
        if (host != null) {
            host.startActivity(confirm);
            return;
        }
        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(confirm);
    }

    private void clearWaiting() {
        waitingKey = 0;
        waitingName = null;
        waitingVersion = null;
        waitingFile = null;
    }

    private PackageInfo installedInfo(String pkg) throws PackageManager.NameNotFoundException {
        if (Build.VERSION.SDK_INT >= 33) {
            return context.getPackageManager().getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0));
        }
        return context.getPackageManager().getPackageInfo(pkg, 0);
    }

    private PackageInfo archiveInfo(String path) {
        PackageManager pm = context.getPackageManager();
        int flags = PackageManager.GET_ACTIVITIES;
        PackageInfo info = null;
        if (Build.VERSION.SDK_INT >= 33) {
            info = pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags));
        }
        if (info == null) {
            info = pm.getPackageArchiveInfo(path, flags);
        }
        if (info != null && info.applicationInfo != null) {
            info.applicationInfo.sourceDir = path;
            info.applicationInfo.publicSourceDir = path;
        }
        return info;
    }

    private static String packageOf(PackageInfo archive, ApkMeta meta) {
        if (archive != null && archive.packageName != null && archive.packageName.length() > 0) {
            return archive.packageName;
        }
        if (meta != null && meta.packageName.length() > 0) {
            return meta.packageName;
        }
        return "";
    }

    private boolean alreadyCurrent(String pkg, PackageInfo archive, ApkMeta meta, String version) {
        try {
            PackageInfo installed = installedInfo(pkg);
            long code = archive == null ? 0 : versionCode(archive);
            if (code <= 0 && meta != null) {
                code = meta.versionCode;
            }
            if (code > 0) {
                return versionCode(installed) >= code;
            }
            String name = installed.versionName == null ? "" : stripVersion(installed.versionName);
            return name.length() > 0 && name.equals(version);
        } catch (PackageManager.NameNotFoundException error) {
            return false;
        }
    }

    private static String stripVersion(String version) {
        return Versions.strip(version);
    }

    private static Intent leanbackIntent(PackageManager pm, String pkg) {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        intent.setPackage(pkg);
        ResolveInfo info = pm.resolveActivity(intent, 0);
        if (info == null || info.activityInfo == null) {
            return null;
        }
        intent.setClassName(info.activityInfo.packageName, info.activityInfo.name);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    private static long versionCode(PackageInfo info) {
        if (Build.VERSION.SDK_INT >= 28) {
            return info.getLongVersionCode();
        }
        return info.versionCode;
    }

    private void remember(String name, String version, String pkg) {
        prefs().edit().putString(pkgKey(name), pkg).putString(verKey(name), version).commit();
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences("installs", Context.MODE_PRIVATE);
    }

    private static String pkgKey(String name) {
        return "pkg:" + name;
    }

    private static String verKey(String name) {
        return "ver:" + name;
    }

    private static Intent confirmIntent(Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
        }
        return intent.getParcelableExtra(Intent.EXTRA_INTENT);
    }
}
