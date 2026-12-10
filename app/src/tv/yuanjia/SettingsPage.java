package tv.yuanjia;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

final class SettingsPage {
    static void show(Context context, LinearLayout content, int count) {
        View page = LayoutInflater.from(context).inflate(R.layout.page_settings, content, false);
        TextView total = page.findViewById(R.id.settings_count);
        total.setText(String.valueOf(count));
        TextView version = page.findViewById(R.id.settings_version);
        version.setText(context.getString(R.string.about_version, CatalogSync.versionName(context)));
        showCatalogUpdated(page);
        content.addView(page);
    }

    /** 最近更新时间 line; hidden until this version's remote catalog was fetched once. */
    static void showCatalogUpdated(View root) {
        TextView updated = root.findViewById(R.id.settings_catalog_updated);
        if (updated == null) {
            return;
        }
        long at = CatalogSync.updatedAt(root.getContext());
        if (at <= 0L) {
            updated.setVisibility(View.GONE);
            return;
        }
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        updated.setText(root.getContext().getString(R.string.about_catalog_updated, format.format(new Date(at))));
        updated.setVisibility(View.VISIBLE);
    }
}
