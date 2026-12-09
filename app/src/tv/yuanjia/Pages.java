package tv.yuanjia;

import android.app.Activity;
import android.content.Intent;

final class Pages {
    static final String SECTION = "section";
    static final String APP = "app";

    private Pages() {
    }

    static void open(Activity from, String id) {
        if (Catalog.HOME.equals(id)) {
            if (from instanceof HomeActivity) {
                return;
            }
            Intent home = new Intent(from, HomeActivity.class);
            home.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            start(from, home);
            return;
        }
        if (same(from, id)) {
            if (from instanceof DetailActivity) {
                from.finish();
                from.overridePendingTransition(0, 0);
            }
            return;
        }
        Intent next = page(from, id);
        if (from instanceof HomeActivity) {
            start(from, next);
            return;
        }
        if (from instanceof DetailActivity) {
            Intent home = new Intent(from, HomeActivity.class);
            home.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            home.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
            next.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
            from.startActivities(new Intent[]{home, next});
            from.overridePendingTransition(0, 0);
            return;
        }
        start(from, next);
        from.finish();
        from.overridePendingTransition(0, 0);
    }

    static void openDetail(Activity from, String section, Catalog.AppEntry app) {
        Intent intent = new Intent(from, DetailActivity.class);
        intent.putExtra(SECTION, section);
        intent.putExtra(APP, app.name);
        start(from, intent);
    }

    private static boolean same(Activity from, String id) {
        if (from instanceof HomeActivity) {
            return Catalog.HOME.equals(id);
        }
        return id.equals(from.getIntent().getStringExtra(SECTION));
    }

    private static Intent page(Activity from, String id) {
        Class<?> type = SectionActivity.class;
        if (Catalog.SETTINGS.equals(id)) {
            type = SettingsActivity.class;
        } else if (Catalog.DOWNLOADS.equals(id)) {
            type = DownloadActivity.class;
        }
        Intent intent = new Intent(from, type);
        intent.putExtra(SECTION, id);
        return intent;
    }

    private static void start(Activity from, Intent intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
        from.startActivity(intent);
        from.overridePendingTransition(0, 0);
    }
}
