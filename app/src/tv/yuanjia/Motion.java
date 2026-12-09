package tv.yuanjia;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;

import java.util.WeakHashMap;

/**
 * Short property animations for focus, press, and first-show entrance.
 * Scale and entrance use separate ObjectAnimators so canceling one does not
 * leave the other stuck at alpha 0 or a vertical offset.
 * ObjectAnimator respects the system animator duration scale.
 */
final class Motion {
    static final long FOCUS_MS = 180;
    static final long PRESS_MS = 90;
    static final long ENTER_MS = 220;
    static final float PRESS = 0.97f;
    private static final Interpolator EASE_OUT = new DecelerateInterpolator();
    private static final WeakHashMap<View, Holder> HOLDERS = new WeakHashMap<View, Holder>();

    private Motion() {
    }

    static void focusScale(View view, float scale) {
        if (view == null) {
            return;
        }
        animateScale(view, scale, FOCUS_MS);
    }

    static void pressDown(View view, float focusedScale) {
        if (view == null) {
            return;
        }
        animateScale(view, focusedScale * PRESS, PRESS_MS);
    }

    static void pressUp(View view, float focusedScale) {
        focusScale(view, focusedScale);
    }

    /**
     * Draw the focused item above its siblings without changing child order.
     * bringToFront() reorders LinearLayout children and swaps poster/ranking
     * and the download/about nav items.
     */
    static void elevate(View view, boolean focused) {
        if (view == null) {
            return;
        }
        float z = focused ? 6f * view.getResources().getDisplayMetrics().density : 0f;
        view.setTranslationZ(z);
    }

    /**
     * Light staggered fade-up for list first paint.
     * index controls delay; capped so rows stay snappy.
     */
    static void enter(final View view, int index) {
        if (view == null) {
            return;
        }
        final Holder holder = holder(view);
        cancel(holder.enter);
        holder.enter = null;

        float density = view.getResources().getDisplayMetrics().density;
        float fromY = 6f * density;
        view.setAlpha(0f);
        view.setTranslationY(fromY);

        ObjectAnimator alpha = ObjectAnimator.ofFloat(view, View.ALPHA, 0f, 1f);
        ObjectAnimator shift = ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, fromY, 0f);
        AnimatorSet set = new AnimatorSet();
        set.playTogether(alpha, shift);
        set.setStartDelay(Math.min(index * 28L, 140L));
        set.setDuration(ENTER_MS);
        set.setInterpolator(EASE_OUT);
        set.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationCancel(Animator animation) {
                reveal(view);
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                reveal(view);
                if (holder.enter == animation) {
                    holder.enter = null;
                }
            }
        });
        holder.enter = set;
        set.start();
    }

    private static void animateScale(View view, float scale, long duration) {
        Holder holder = holder(view);
        cancel(holder.scaleX);
        cancel(holder.scaleY);
        holder.scaleX = ObjectAnimator.ofFloat(view, View.SCALE_X, scale);
        holder.scaleY = ObjectAnimator.ofFloat(view, View.SCALE_Y, scale);
        holder.scaleX.setDuration(duration);
        holder.scaleY.setDuration(duration);
        holder.scaleX.setInterpolator(EASE_OUT);
        holder.scaleY.setInterpolator(EASE_OUT);
        holder.scaleX.start();
        holder.scaleY.start();
    }

    private static void reveal(View view) {
        view.setAlpha(1f);
        view.setTranslationY(0f);
    }

    private static void cancel(Animator animator) {
        if (animator != null) {
            animator.cancel();
        }
    }

    private static Holder holder(View view) {
        Holder holder = HOLDERS.get(view);
        if (holder == null) {
            holder = new Holder();
            HOLDERS.put(view, holder);
        }
        return holder;
    }

    private static final class Holder {
        ObjectAnimator scaleX;
        ObjectAnimator scaleY;
        Animator enter;
    }
}
