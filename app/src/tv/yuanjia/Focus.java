package tv.yuanjia;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.KeyEvent;
import android.view.View;

final class Focus {
    interface Skin {
        void apply(boolean focused);
    }

    /**
     * Stable identity of a focusable view, used to put focus back on the same
     * item after the page is rebuilt with a refreshed catalog.
     */
    static void key(View view, String key) {
        view.setTag(R.id.focus_key, key);
    }

    /** First view in {@code root}'s subtree (including itself) marked with {@code key}. */
    static View findKey(View root, String key) {
        if (root == null || key == null) {
            return null;
        }
        Object tag = root.getTag(R.id.focus_key);
        if (key.equals(tag) && root.getVisibility() == View.VISIBLE) {
            return root;
        }
        if (root instanceof android.view.ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findKey(group.getChildAt(i), key);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Key of {@code view} or of its nearest marked ancestor, or null. */
    static String keyOf(View view) {
        View current = view;
        while (current != null) {
            Object tag = current.getTag(R.id.focus_key);
            if (tag instanceof String key) {
                return key;
            }
            android.view.ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    static void arm(final View view, final float scale, final Skin skin) {
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setClickable(true);
        view.setDefaultFocusHighlightEnabled(false);
        skin.apply(false);
        view.setOnFocusChangeListener((v, hasFocus) -> {
            skin.apply(hasFocus);
            Motion.elevate(v, hasFocus);
            Motion.focusScale(v, hasFocus ? scale : 1f);
        });
        view.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode != KeyEvent.KEYCODE_DPAD_CENTER
                    && keyCode != KeyEvent.KEYCODE_ENTER) {
                return false;
            }
            float target = v.hasFocus() ? scale : 1f;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                Motion.pressDown(v, target);
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                Motion.pressUp(v, target);
            }
            return false;
        });
    }

    static void field(final Context context, final View view) {
        view.setDefaultFocusHighlightEnabled(false);
        paintField(context, view, false);
        view.setOnFocusChangeListener((v, hasFocus) -> {
            paintField(context, v, hasFocus);
            Motion.elevate(v, hasFocus);
            Motion.focusScale(v, hasFocus ? 1.02f : 1f);
        });
    }

    private static void paintField(Context context, View view, boolean focused) {
        int padH = dp(context, 14);
        int padV = dp(context, 10);
        GradientDrawable bg = round(context.getColor(R.color.page), dp(context, 6));
        bg.setStroke(dp(context, 1), context.getColor(R.color.rule));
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
        return focused -> {
            view.setBackground(round(context.getColor(R.color.paper), dp(context, 6)));
            view.setForeground(null);
        };
    }

    static Skin paper(final Context context, final View view) {
        return focused -> view.setBackground(round(context.getColor(R.color.paper), dp(context, 6)));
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
