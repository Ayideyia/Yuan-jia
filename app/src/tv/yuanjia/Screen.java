package tv.yuanjia;

import android.content.Context;
import android.content.res.Configuration;
import android.util.DisplayMetrics;

/**
 * Lock layout to the 960 dp television canvas. A 1920 px panel is 320 dpi
 * on some boxes and 240 dpi on others, so the same dp would change size.
 * Density is the long side in pixels divided by 960: 2.0 at 1920 px, about
 * 1.33 at 1280 px.
 */
final class Screen {
    static final int CANVAS_DP = 960;

    private Screen() {
    }

    static Context wrap(Context base) {
        DisplayMetrics metrics = base.getResources().getDisplayMetrics();
        int widthPx = metrics.widthPixels;
        int heightPx = metrics.heightPixels;
        int longPx = Math.max(widthPx, heightPx);
        int shortPx = Math.min(widthPx, heightPx);
        if (longPx <= 0 || shortPx <= 0) {
            return base;
        }
        float density = longPx / (float) CANVAS_DP;
        int dpi = Math.round(density * 160f);
        int shortDp = Math.round(shortPx / density);
        boolean landscape = widthPx >= heightPx;
        int widthDp = landscape ? CANVAS_DP : shortDp;
        int heightDp = landscape ? shortDp : CANVAS_DP;
        Configuration current = base.getResources().getConfiguration();
        if (dpi == current.densityDpi
                && widthDp == current.screenWidthDp
                && heightDp == current.screenHeightDp) {
            return base;
        }
        Configuration config = new Configuration(current);
        config.densityDpi = dpi;
        config.screenWidthDp = widthDp;
        config.screenHeightDp = heightDp;
        config.smallestScreenWidthDp = shortDp;
        return base.createConfigurationContext(config);
    }
}
