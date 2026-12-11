package tv.yuanjia;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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
    static final String SELF_ID = "tv.yuanjia";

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

    void install(Activity activity, String name, File file) {
        if (file == null || !file.exists()) {
            Downloads.get(context).installFailed(name, activity.getString(R.string.no_apk));
            return;
        }
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            waitingKey = System.identityHashCode(activity);
            waitingName = name;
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
        begin(name, file);
    }

    void resumePermission(Activity activity) {
        if (waitingName == null || System.identityHashCode(activity) != waitingKey) {
            return;
        }
        String name = waitingName;
        File file = waitingFile;
        clearWaiting();
        if (activity.getPackageManager().canRequestPackageInstalls()) {
            install(activity, name, file);
        } else {
            Downloads.get(context).note(name, activity.getString(R.string.install_permission_denied));
        }
    }

    /** This store itself: catalog {@code id} is {@code tv.yuanjia}. */
    boolean isSelf(Catalog.AppEntry app) {
        if (app == null) {
            return false;
        }
        String id = app.id == null ? "" : app.id;
        if (id.length() > 0) {
            return SELF_ID.equals(id) || id.equals(context.getPackageName());
        }
        return false;
    }

    /**
     * Installed and not older than the catalog APK {@code versionName}.
     * When {@code version_name} is missing, an installed app is treated as current
     * so the button shows open / 已安装 instead of a false update.
     */
    boolean isCurrent(Catalog.AppEntry app) {
        return isInstalled(app) && !hasUpdate(app);
    }

    /**
     * Present on the device. Uses catalog {@code id} (package name) via
     * PackageManager, including apps not installed through this store.
     * Old catalogs without {@code id} cannot be detected as installed.
     */
    boolean isInstalled(Catalog.AppEntry app) {
        String pkg = packageId(app);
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
     * Catalog APK {@code versionName} is numerically newer than the installed
     * package. Missing catalog {@code version_name} never counts as an update.
     */
    boolean hasUpdate(Catalog.AppEntry app) {
        String catalogVersion = app == null || app.versionName == null ? "" : app.versionName;
        if (catalogVersion.length() == 0) {
            return false;
        }
        String pkg = packageId(app);
        if (pkg.length() == 0) {
            return false;
        }
        String installed = installedVersionName(pkg);
        if (installed == null) {
            return false;
        }
        return Versions.catalogNewer(catalogVersion, installed);
    }

    /**
     * Open an installed app by catalog package id. Do not call for the own app
     * when it is already current — that would only restart ourselves.
     */
    void launch(Activity activity, Catalog.AppEntry app) {
        if (isSelf(app)) {
            return;
        }
        String pkg = packageId(app);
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

    private String packageId(Catalog.AppEntry app) {
        if (app == null || app.id == null) {
            return "";
        }
        return app.id;
    }

    private String installedVersionName(String pkg) {
        try {
            PackageInfo info = installedInfo(pkg);
            return info.versionName;
        } catch (PackageManager.NameNotFoundException error) {
            return null;
        }
    }

    private void begin(final String name, final File file) {
        busy = true;
        pendingName = name;
        Downloads.get(context).markInstalling(name);
        new Thread(() -> {
            try {
                commit(name, file);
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

    private void commit(String name, File file) throws Exception {
        file.setReadable(true, false);
        PackageInfo archive = archiveInfo(file.getAbsolutePath());
        ApkMeta meta = ApkMeta.read(file);
        pendingPackage = packageOf(archive, meta);
        if (pendingPackage.length() > 0 && alreadyCurrent(pendingPackage, archive, meta)) {
            succeed(name);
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

    private void succeed(final String name) {
        main.post(() -> {
            busy = false;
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

    private boolean alreadyCurrent(String pkg, PackageInfo archive, ApkMeta meta) {
        try {
            PackageInfo installed = installedInfo(pkg);
            long code = archive == null ? 0 : versionCode(archive);
            if (code <= 0 && meta != null) {
                code = meta.versionCode;
            }
            if (code > 0) {
                return versionCode(installed) >= code;
            }
            String want = meta == null ? "" : Versions.strip(meta.versionName);
            String have = installed.versionName == null ? "" : Versions.strip(installed.versionName);
            return want.length() > 0 && want.equals(have);
        } catch (PackageManager.NameNotFoundException error) {
            return false;
        }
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

    private static Intent confirmIntent(Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
        }
        return intent.getParcelableExtra(Intent.EXTRA_INTENT);
    }
}
