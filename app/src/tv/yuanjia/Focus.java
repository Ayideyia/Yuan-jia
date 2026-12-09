package tv.yuanjia;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.View;

final class Focus {
    interface Skin {
        void apply(boolean focused);
    }

    static void arm(final View view, final float scale, final Skin skin) {
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setClickable(true);
        view.setDefaultFocusHighlightEnabled(false);
        skin.apply(false);
        view.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                skin.apply(hasFocus);
                float next = hasFocus ? scale : 1f;
                v.setScaleX(next);
                v.setScaleY(next);
            }
        });
    }

    static void field(final Context context, final View view) {
        view.setDefaultFocusHighlightEnabled(false);
        paintField(context, view, false);
        view.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                paintField(context, v, hasFocus);
            }
        });
    }

    private static void paintField(Context context, View view, boolean focused) {
        int padH = dp(context, 14);
        int padV = dp(context, 10);
        GradientDrawable bg = round(context.getColor(R.color.paper), dp(context, 6));
        int stroke = focused ? R.color.accent : R.color.rule;
        bg.setStroke(dp(context, focused ? 2 : 1), context.getColor(stroke));
        view.setBackground(bg);
        view.setPadding(padH, padV, padH, padV);
    }

    /** Stroke sits in the foreground so a child cannot cover an edge. */
    static void ring(View view, int color, int radiusPx, int widthPx) {
        if (widthPx <= 0) {
            view.setForeground(null);
            return;
        }
        GradientDrawable ring = new GradientDrawable();
        ring.setColor(0);
        ring.setCornerRadius(radiusPx);
        ring.setStroke(widthPx, color);
        view.setForeground(ring);
    }

    static Skin outline(final Context context, final View view) {
        return new Skin() {
            @Override
            public void apply(boolean focused) {
                int radius = dp(context, 6);
                view.setBackground(round(context.getColor(R.color.paper), radius));
                if (!focused) {
                    view.setForeground(null);
                    return;
                }
                ring(view, context.getColor(R.color.accent), radius, dp(context, 2));
            }
        };
    }

    static Skin paper(final Context context, final View view) {
        return new Skin() {
            @Override
            public void apply(boolean focused) {
                GradientDrawable bg = round(context.getColor(R.color.paper), dp(context, 6));
                if (focused) {
                    bg.setStroke(dp(context, 2), context.getColor(R.color.accent));
                }
                view.setBackground(bg);
            }
        };
    }

    static GradientDrawable round(int color, int radiusPx) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(radiusPx);
        return bg;
    }

    static int dp(Context context, int value) {
        float density = context.getResources().getDisplayMetrics().density;
        return (int) (value * density + 0.5f);
    }

    static int px(Context context, int dimen) {
        return context.getResources().getDimensionPixelSize(dimen);
    }

    static boolean onInk(int color) {
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;
        return 0.299 * r + 0.587 * g + 0.114 * b > 170;
    }
}
