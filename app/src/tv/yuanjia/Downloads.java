package tv.yuanjia;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/** Process-wide catalog downloads. Leaving a page does not stop a running task. */
final class Downloads {
    static final int RUN = 1;
    static final int PAUSE = 2;
    static final int FAIL = 3;
    static final int READY = 4;
    static final int INSTALLING = 5;

    interface Listener {
        void onChanged();
    }

    static final class Task {
        String name = "";
        String version = "";
        String url = "";
        volatile int state = PAUSE;
        volatile int gen;
        volatile long got;
        volatile long total = -1;
        boolean installWhenDone;
        String message = "";
        volatile HttpURLConnection active;
    }

    private static Downloads instance;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Task> tasks = new ArrayList<Task>();
    private final List<Listener> listeners = new ArrayList<Listener>();

    private Downloads(Context context) {
        this.context = context.getApplicationContext();
        load();
    }

    static Downloads get(Context context) {
        if (instance == null) {
            instance = new Downloads(context);
        }
        return instance;
    }

    void addListener(Listener listener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    List<Task> tasks() {
        return new ArrayList<Task>(tasks);
    }

    String shape() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < tasks.size(); i++) {
            Task task = tasks.get(i);
            text.append(task.name).append(':').append(task.state).append(';');
        }
        return text.toString();
    }

    Task task(String name) {
        return find(name);
    }

    File apk(String name) {
        Task task = find(name);
        if (task == null) {
            return null;
        }
        File file = apkFile(task);
        return file.exists() ? file : null;
    }

    void start(Catalog.AppEntry app, boolean installWhenDone) {
        String url = app.apkUrl(Build.SUPPORTED_ABIS);
        Task task = find(app.name);
        if (task == null) {
            task = new Task();
            task.name = app.name;
            tasks.add(0, task);
        }
        if (url == null || url.length() == 0) {
            task.state = FAIL;
            task.message = context.getString(R.string.no_apk);
            changed();
            return;
        }
        boolean replaced = !url.equals(task.url) || !app.version.equals(task.version);
        if (replaced) {
            task.gen++;
            disconnect(task);
            deleteFiles(task);
            task.url = url;
            task.version = app.version;
            task.state = PAUSE;
        }
        task.installWhenDone = installWhenDone;
        if (task.state == RUN || task.state == INSTALLING) {
            return;
        }
        if (!replaced && task.state == READY && apkFile(task).exists()) {
            changed();
            return;
        }
        begin(task);
    }

    void resume(String name) {
        Task task = find(name);
        if (task == null || task.url.length() == 0) {
            return;
        }
        if (task.state == RUN || task.state == INSTALLING || task.state == READY) {
            return;
        }
        task.installWhenDone = false;
        begin(task);
    }

    void pause(String name) {
        Task task = find(name);
        if (task == null || task.state != RUN) {
            return;
        }
        task.gen++;
        task.state = PAUSE;
        task.installWhenDone = false;
        File part = partFile(task);
        if (part.exists()) {
            long len = part.length();
            if (len > task.got) {
                task.got = len;
            }
        }
        task.message = pausedText(task);
        disconnect(task);
        changed();
    }

    /** Keeps a running download from installing itself when the detail page is covered. */
    void foreground(String name, boolean visible) {
        Task task = find(name);
        if (task != null && task.state == RUN) {
            task.installWhenDone = visible;
        }
    }

    void delete(String name) {
        Task task = find(name);
        if (task == null || task.state == INSTALLING) {
            return;
        }
        task.gen++;
        disconnect(task);
        tasks.remove(task);
        deleteFiles(task);
        changed();
    }

    void note(String name, String message) {
        Task task = find(name);
        if (task == null || message == null) {
            return;
        }
        task.message = message;
        dispatch();
    }

    void markInstalling(String name) {
        Task task = find(name);
        if (task == null) {
            return;
        }
        task.state = INSTALLING;
        task.installWhenDone = false;
        task.message = context.getString(R.string.installing);
        changed();
    }

    void installed(String name) {
        Task task = find(name);
        if (task != null) {
            tasks.remove(task);
            deleteFiles(task);
        }
        changed();
    }

    void installFailed(String name, String message) {
        Task task = find(name);
        if (task == null) {
            return;
        }
        task.state = READY;
        task.message = message == null || message.length() == 0
                ? context.getString(R.string.install_failed) : message;
        changed();
    }

    private void begin(final Task task) {
        task.state = RUN;
        task.gen++;
        task.message = context.getString(R.string.connecting);
        final int gen = task.gen;
        changed();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    fetch(task, gen, false);
                } catch (Exception error) {
                    if (gen != task.gen) {
                        return;
                    }
                    postFail(task, gen, error);
                }
            }
        }, "download").start();
    }

    private void fetch(Task task, int gen, boolean retried) throws Exception {
        File part = partFile(task);
        File parent = part.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        long have = part.exists() ? part.length() : 0;
        HttpURLConnection conn = open(task.url);
        task.active = conn;
        if (have > 0) {
            conn.setRequestProperty("Range", "bytes=" + have + "-");
        }
        int code = conn.getResponseCode();
        if (code == 416 && have > 0 && !retried) {
            conn.disconnect();
            if (task.active == conn) {
                task.active = null;
            }
            part.delete();
            fetch(task, gen, true);
            return;
        }
        if (gen != task.gen) {
            conn.disconnect();
            return;
        }
        if (code != 200 && code != 206) {
            conn.disconnect();
            throw new java.io.IOException("HTTP " + code);
        }
        boolean append = code == 206;
        if (!append) {
            have = 0;
        }
        long length = conn.getContentLengthLong();
        final long total = length > 0 ? (append ? have + length : length) : -1;
        if (total > 0) {
            task.total = total;
        }
        long got = have;
        task.got = got;
        try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(part, append)) {
            byte[] buf = new byte[65536];
            long last = 0;
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (gen != task.gen) {
                    return;
                }
                if (n == 0) {
                    continue;
                }
                out.write(buf, 0, n);
                got += n;
                task.got = got;
                long now = SystemClock.uptimeMillis();
                if (now - last > 200) {
                    last = now;
                    postProgress(task, gen, got, total);
                }
            }
        } finally {
            conn.disconnect();
            if (task.active == conn) {
                task.active = null;
            }
        }
        if (gen != task.gen) {
            return;
        }
        if (total > 0 && got < total) {
            throw new java.io.IOException("truncated");
        }
        File apk = apkFile(task);
        if (apk.exists() && !apk.delete()) {
            throw new java.io.IOException("replace");
        }
        if (!part.renameTo(apk)) {
            throw new java.io.IOException("rename");
        }
        postReady(task, gen, apk);
    }

    private HttpURLConnection open(String url) throws Exception {
        Proxy proxy = DownloadProxy.proxy(context);
        URL target = new URL(url);
        HttpURLConnection conn = proxy == null
                ? (HttpURLConnection) target.openConnection()
                : (HttpURLConnection) target.openConnection(proxy);
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", "Yuanjia");
        return conn;
    }

    private void postProgress(final Task task, final int gen, final long got, final long total) {
        final String message = progressText(got, total);
        main.post(new Runnable() {
            @Override
            public void run() {
                if (gen != task.gen || task.state != RUN) {
                    return;
                }
                task.message = message;
                dispatch();
            }
        });
    }

    private void postReady(final Task task, final int gen, final File apk) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (gen != task.gen || !tasks.contains(task)) {
                    return;
                }
                boolean install = task.installWhenDone;
                task.state = READY;
                task.installWhenDone = false;
                task.message = context.getString(R.string.download_ready);
                changed();
                if (!install) {
                    return;
                }
                android.app.Activity host = Installer.get(context).foreground();
                if (host != null) {
                    Installer.get(context).install(host, task.name, task.version, apk);
                }
            }
        });
    }

    private void postFail(final Task task, final int gen, Exception error) {
        String detail = error.getMessage();
        String message = context.getString(R.string.download_failed);
        if (detail != null && detail.length() > 0 && detail.length() < 80) {
            message = message + "：" + detail;
        }
        final String text = message;
        main.post(new Runnable() {
            @Override
            public void run() {
                if (gen != task.gen || !tasks.contains(task)) {
                    return;
                }
                task.state = FAIL;
                task.installWhenDone = false;
                task.message = text;
                changed();
            }
        });
    }

    private String progressText(long got, long total) {
        if (total > 0) {
            int percent = (int) Math.min(100, got * 100 / total);
            return context.getString(R.string.downloading, percent);
        }
        return context.getString(R.string.downloading_bytes, sizeText(got));
    }

    private String pausedText(Task task) {
        if (task.total > 0) {
            int percent = (int) Math.min(100, task.got * 100 / task.total);
            return context.getString(R.string.download_paused_progress, percent);
        }
        if (task.got > 0) {
            return context.getString(R.string.download_paused_bytes, sizeText(task.got));
        }
        return context.getString(R.string.download_paused);
    }

    private static String sizeText(long got) {
        if (got >= 1048576) {
            return String.format(java.util.Locale.US, "%.1f MB", got / 1048576.0);
        }
        return String.format(java.util.Locale.US, "%d KB", got / 1024);
    }

    private void changed() {
        dispatch();
        save();
    }

    private void dispatch() {
        Listener[] copy = listeners.toArray(new Listener[listeners.size()]);
        for (int i = 0; i < copy.length; i++) {
            copy[i].onChanged();
        }
    }

    private Task find(String name) {
        if (name == null) {
            return null;
        }
        for (int i = 0; i < tasks.size(); i++) {
            if (name.equals(tasks.get(i).name)) {
                return tasks.get(i);
            }
        }
        return null;
    }

    private void disconnect(Task task) {
        HttpURLConnection conn = task.active;
        task.active = null;
        if (conn != null) {
            conn.disconnect();
        }
    }

    private void deleteFiles(Task task) {
        partFile(task).delete();
        apkFile(task).delete();
    }

    private File apkFile(Task task) {
        return new File(dir(), safe(task.name) + ".apk");
    }

    private File partFile(Task task) {
        return new File(dir(), safe(task.name) + ".part");
    }

    private File dir() {
        File file = new File(context.getFilesDir(), "downloads");
        if (!file.exists()) {
            file.mkdirs();
        }
        return file;
    }

    private void load() {
        String raw = prefs().getString("tasks", "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.getJSONObject(i);
                Task task = new Task();
                task.name = item.optString("name", "");
                task.version = item.optString("version", "");
                task.url = item.optString("url", "");
                task.state = item.optInt("state", PAUSE);
                if (task.name.length() == 0) {
                    continue;
                }
                if (task.state == RUN || task.state == INSTALLING) {
                    task.state = PAUSE;
                }
                if (task.state == READY && !apkFile(task).exists()) {
                    task.state = partFile(task).exists() ? PAUSE : 0;
                }
                if (task.state == 0) {
                    continue;
                }
                File part = partFile(task);
                if (part.exists()) {
                    task.got = part.length();
                }
                task.message = messageFor(task);
                tasks.add(task);
            }
        } catch (Exception ignored) {
            tasks.clear();
        }
    }

    private String messageFor(Task task) {
        if (task.state == READY) {
            return context.getString(R.string.download_ready);
        }
        if (task.state == FAIL) {
            return context.getString(R.string.download_failed);
        }
        if (task.state == PAUSE) {
            return pausedText(task);
        }
        return context.getString(R.string.download_paused);
    }

    private void save() {
        JSONArray arr = new JSONArray();
        try {
            for (int i = 0; i < tasks.size(); i++) {
                Task task = tasks.get(i);
                JSONObject item = new JSONObject();
                item.put("name", task.name);
                item.put("version", task.version);
                item.put("url", task.url);
                int state = task.state == RUN || task.state == INSTALLING ? PAUSE : task.state;
                item.put("state", state);
                arr.put(item);
            }
        } catch (Exception ignored) {
            return;
        }
        prefs().edit().putString("tasks", arr.toString()).commit();
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences("downloads", Context.MODE_PRIVATE);
    }

    private static String safe(String name) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
                text.append(c);
            } else {
                text.append('_');
            }
        }
        if (text.length() == 0) {
            text.append("app");
        }
        return text.toString();
    }
}
