package tv.yuanjia;

import android.content.Context;
import android.content.SharedPreferences;

import java.net.InetSocketAddress;
import java.net.Proxy;

/** HTTP proxy used for catalog downloads. An empty host keeps the platform proxy. */
final class DownloadProxy {
    private static final String PREFS = "network";

    private DownloadProxy() {
    }

    static String host(Context context) {
        return prefs(context).getString("host", "");
    }

    static String port(Context context) {
        return prefs(context).getString("port", "");
    }

    static void save(Context context, String host, String port) {
        prefs(context).edit()
                .putString("host", host == null ? "" : host.trim())
                .putString("port", port == null ? "" : port.trim())
                .apply();
    }

    static Proxy proxy(Context context) {
        String host = host(context);
        int port = portNumber(port(context));
        if (host.length() == 0 || port <= 0) {
            return null;
        }
        return new Proxy(Proxy.Type.HTTP, new InetSocketAddress(host, port));
    }

    private static int portNumber(String text) {
        if (text == null || text.length() == 0) {
            return 0;
        }
        try {
            int port = Integer.parseInt(text);
            if (port >= 1 && port <= 65535) {
                return port;
            }
        } catch (NumberFormatException ignored) {
        }
        return 0;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
