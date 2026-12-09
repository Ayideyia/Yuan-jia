package tv.yuanjia;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class SettingsPage {
    static void show(Context context, LinearLayout content, int count) {
        View page = LayoutInflater.from(context).inflate(R.layout.page_settings, content, false);
        TextView total = page.findViewById(R.id.settings_count);
        total.setText(String.valueOf(count));
        TextView version = page.findViewById(R.id.settings_version);
        version.setText(context.getString(R.string.about_version, versionName(context)));
        content.addView(page);
    }

    private static String versionName(Context context) {
        try {
            PackageInfo info = packageInfo(context);
            return info.versionName == null ? "" : info.versionName;
        } catch (PackageManager.NameNotFoundException error) {
            return "";
        }
    }

    private static PackageInfo packageInfo(Context context) throws PackageManager.NameNotFoundException {
        if (Build.VERSION.SDK_INT >= 33) {
            return context.getPackageManager().getPackageInfo(
                    context.getPackageName(), PackageManager.PackageInfoFlags.of(0));
        }
        return context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
    }
}
