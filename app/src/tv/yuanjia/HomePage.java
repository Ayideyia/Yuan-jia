package tv.yuanjia;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

final class HomePage {
    static View show(final Context context, LinearLayout content, Catalog catalog, final Runnable openAll, final Catalog.Opener opener) {
        boolean animate = cold;
        cold = false;
        List<Catalog.AppEntry> hot = catalog.hot();
        View poster = stage(context, content, catalog, hot, opener, animate);
        Sections.gap(content, Focus.px(context, R.dimen.gap_stage));
        Sections.heading(context, content, context.getString(R.string.section_recent), null);
        blocks(context, content, catalog.recent(), opener, animate);
        Sections.gap(content, Focus.px(context, R.dimen.gap_section));
        Sections.heading(context, content, context.getString(R.string.section_recommend), view -> openAll.run());
        slips(context, content, catalog.recommended(posterApp), opener, animate);
        return poster;
    }

    private static View stage(Context context, LinearLayout content, Catalog catalog, List<Catalog.AppEntry> hot, Catalog.Opener opener, boolean animate) {
        int chartCount = Math.min(4, hot.size());
        List<Catalog.AppEntry> chart = new ArrayList<Catalog.AppEntry>();
        for (int i = 0; i < chartCount; i++) {
            chart.add(hot.get(i));
        }
        Catalog.AppEntry pick = pickPoster(catalog, chart);
        if (pick == null && chart.isEmpty()) {
            return null;
        }
        LinearLayout stage = Sections.row(context, content);
        View poster = null;
        posterView = null;
        if (pick != null) {
            poster = poster(context, stage, pick, opener);
            posterView = poster;
            posterOpener = opener;
            poster.setId(View.generateViewId());
            if (animate) {
                Motion.enter(poster, 0);
            }
            stage.addView(poster);
        }
        LinearLayout stack = (LinearLayout) LayoutInflater.from(context).inflate(R.layout.stage_stack, stage, false);
        for (int i = 0; i < chart.size(); i++) {
            View run = runner(context, stack, i + 1, chart.get(i), i == chart.size() - 1, poster, opener);
            if (animate) {
                Motion.enter(run, i + 1);
            }
            stack.addView(run);
        }
        stage.addView(stack);
        if (hot.size() > chartCount) {
            Sections.gap(content, Focus.px(context, R.dimen.gap));
            chips(context, content, hot, chartCount, opener, animate);
        }
        return poster;
    }

    /**
     * The catalog was replaced by a refreshed one. Keep the current poster app
     * (with its new data) if it is still listed, otherwise draw a new one.
     */
    static void catalogReplaced(Catalog catalog) {
        posterCatalog = catalog;
        if (posterApp == null) {
            return;
        }
        Catalog.AppEntry fresh = catalog.find(posterApp.name);
        if (fresh != null) {
            posterApp = fresh;
            return;
        }
        posterApp = null;
        posterPickedAt = 0L;
        if (posterView != null && posterView.isAttachedToWindow()) {
            redrawPoster();
            scheduleRotation();
        }
    }

    /** How long one poster stays before it is redrawn. */
    private static final long ROTATE_MS = 30_000L;

    /** The poster app on screen (or saved with a detached home), and when it was drawn. */
    private static Catalog.AppEntry posterApp;
    private static long posterPickedAt;
    /** Right-hand ranked rows of the home stage; kept out of the poster draw. */
    private static List<Catalog.AppEntry> posterChart = new ArrayList<Catalog.AppEntry>();
    /** The live poster view, also while home is detached behind a detail. */
    private static View posterView;
    private static Catalog posterCatalog;
    private static Catalog.Opener posterOpener;

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static boolean resumed;
    private static final Runnable rotate = () -> {
        if (!resumed) {
            return;
        }
        if (posterDue()) {
            redrawPoster();
        }
        scheduleRotation();
    };

    /** First paint of home gets a light stagger; rebuilds after detail do not. */
    private static boolean cold = true;

    /**
     * The poster for this home build. It only changes on the 30 s clock:
     * entering home, coming back from a detail, or switching sections reuse
     * the current poster until {@link #ROTATE_MS} has passed since it was drawn.
     */
    private static Catalog.AppEntry pickPoster(Catalog catalog, List<Catalog.AppEntry> chart) {
        posterCatalog = catalog;
        posterChart = chart;
        if (posterApp != null && !posterDue()) {
            return posterApp;
        }
        Catalog.AppEntry pick = drawPoster(catalog, chart);
        posterApp = pick;
        posterPickedAt = SystemClock.elapsedRealtime();
        scheduleRotation();
        return pick;
    }

    private static boolean posterDue() {
        return SystemClock.elapsedRealtime() - posterPickedAt >= ROTATE_MS;
    }

    /** A random app, never the current poster and never one of the four ranked rows. */
    private static Catalog.AppEntry drawPoster(Catalog catalog, List<Catalog.AppEntry> chart) {
        List<Catalog.AppEntry> pool = new ArrayList<Catalog.AppEntry>();
        for (int i = 0; i < catalog.apps.size(); i++) {
            Catalog.AppEntry app = catalog.apps.get(i);
            if (!chart.contains(app)) {
                pool.add(app);
            }
        }
        if (pool.isEmpty()) {
            pool.addAll(catalog.apps);
        }
        if (pool.size() > 1 && posterApp != null) {
            pool.remove(posterApp);
        }
        if (pool.isEmpty()) {
            return null;
        }
        return pool.get(new Random().nextInt(pool.size()));
    }

    /** Swap the poster app in place on the existing poster view; no rebuild, no animation. */
    private static void redrawPoster() {
        if (posterCatalog == null) {
            return;
        }
        Catalog.AppEntry pick = drawPoster(posterCatalog, posterChart);
        if (pick == null) {
            return;
        }
        posterApp = pick;
        posterPickedAt = SystemClock.elapsedRealtime();
        if (posterView != null) {
            bindPoster(posterView, pick, posterOpener);
        }
    }

    private static void scheduleRotation() {
        handler.removeCallbacks(rotate);
        if (!resumed || posterApp == null) {
            return;
        }
        long left = ROTATE_MS - (SystemClock.elapsedRealtime() - posterPickedAt);
        handler.postDelayed(rotate, Math.max(0L, left));
    }

    /** Activity came to the foreground: catch up if the poster is overdue, then keep the clock. */
    static void resumeRotation() {
        resumed = true;
        if (posterApp != null && posterDue()) {
            redrawPoster();
        }
        scheduleRotation();
    }

    /** Activity went to the background: stop the clock; the pick time is kept. */
    static void pauseRotation() {
        resumed = false;
        handler.removeCallbacks(rotate);
    }

    private static View poster(final Context context, LinearLayout stage, final Catalog.AppEntry app, Catalog.Opener opener) {
        final View frame = LayoutInflater.from(context).inflate(R.layout.item_poster, stage, false);
        Focus.arm(frame, 1.02f, focused -> {
            int radius = Focus.dp(context, 8);
            frame.setBackground(Focus.round(context.getColor(R.color.cover), radius));
            frame.setForeground(null);
        });
        bindPoster(frame, app, opener);
        Focus.key(frame, "home:poster");
        return frame;
    }

    /** Fill the poster frame with {@code app}; also used to rotate it in place. */
    private static void bindPoster(View frame, final Catalog.AppEntry app, Catalog.Opener opener) {
        TextView ghost = frame.findViewById(R.id.poster_ghost);
        ghost.setText(app.letter());
        ghost.setTextColor((app.color & 0x00FFFFFF) | 0x55000000);
        TextView kicker = frame.findViewById(R.id.poster_kicker);
        kicker.setText(frame.getContext().getString(R.string.poster_random));
        TextView name = frame.findViewById(R.id.poster_name);
        name.setText(app.name);
        TextView desc = frame.findViewById(R.id.poster_desc);
        desc.setText(app.description);
        TextView stars = frame.findViewById(R.id.poster_stars);
        stars.setText(app.starsLabel());
        TextView version = frame.findViewById(R.id.poster_version);
        if (app.version.length() == 0) {
            version.setVisibility(View.GONE);
        } else {
            version.setVisibility(View.VISIBLE);
            version.setText("·  " + app.version);
        }
        watch(frame, app, opener);
    }

    private static View runner(final Context context, LinearLayout stack, int rank, final Catalog.AppEntry app, boolean last, View poster, Catalog.Opener opener) {
        View cell = LayoutInflater.from(context).inflate(R.layout.item_runner, stack, false);
        TextView number = cell.findViewById(R.id.runner_rank);
        number.setText(rankLabel(rank));
        TextView name = cell.findViewById(R.id.runner_name);
        name.setText(app.name);
        TextView stars = cell.findViewById(R.id.runner_stars);
        stars.setText(app.starsLabel());
        if (last) {
            cell.findViewById(R.id.runner_rule).setVisibility(View.GONE);
        }
        final View line = cell.findViewById(R.id.runner_line);
        Focus.arm(line, 1.03f, focused -> {
            if (!focused) {
                line.setBackground(null);
                return;
            }
            line.setBackground(Focus.round(context.getColor(R.color.paper), Focus.dp(context, 6)));
        });
        if (rank == 1 && poster != null) {
            line.setId(View.generateViewId());
            poster.setNextFocusRightId(line.getId());
            line.setNextFocusLeftId(poster.getId());
        }
        Focus.key(line, "home:runner:" + app.name);
        watch(line, app, opener);
        return cell;
    }

    private static void chips(Context context, LinearLayout content, List<Catalog.AppEntry> hot, int from, Catalog.Opener opener, boolean animate) {
        LinearLayout strip = Sections.row(context, content);
        int gap = Focus.px(context, R.dimen.gap);
        for (int i = from; i < hot.size(); i++) {
            View chip = LayoutInflater.from(context).inflate(R.layout.item_chip, strip, false);
            TextView number = chip.findViewById(R.id.chip_rank);
            number.setText(rankLabel(i + 1));
            TextView name = chip.findViewById(R.id.chip_name);
            name.setText(hot.get(i).name);
            TextView stars = chip.findViewById(R.id.chip_stars);
            stars.setText(hot.get(i).starsLabel());
            if (i > from) {
                Sections.leadGap(chip, gap);
            }
            Focus.arm(chip, 1.03f, Focus.paper(context, chip));
            if (animate) {
                Motion.enter(chip, i - from);
            }
            final Catalog.AppEntry app = hot.get(i);
            Focus.key(chip, "home:chip:" + app.name);
            watch(chip, app, opener);
            strip.addView(chip);
        }
    }

    private static void blocks(final Context context, LinearLayout content, List<Catalog.AppEntry> apps, Catalog.Opener opener, boolean animate) {
        LinearLayout strip = Sections.row(context, content);
        int gap = Focus.px(context, R.dimen.gap);
        int ink = context.getColor(R.color.ink);
        int white = context.getColor(R.color.white);
        for (int i = 0; i < apps.size(); i++) {
            final Catalog.AppEntry app = apps.get(i);
            final View block = LayoutInflater.from(context).inflate(R.layout.item_block, strip, false);
            int fg = Focus.onInk(app.color) ? ink : white;
            TextView letter = block.findViewById(R.id.block_letter);
            letter.setText(app.letter());
            letter.setTextColor(fg);
            TextView name = block.findViewById(R.id.block_name);
            name.setText(app.name);
            name.setTextColor(fg);
            if (i > 0) {
                Sections.leadGap(block, gap);
            }
            Focus.arm(block, 1.04f, focused -> block.setBackground(Focus.round(app.color, Focus.dp(context, 6))));
            if (animate) {
                Motion.enter(block, i);
            }
            Focus.key(block, "home:recent:" + app.name);
            watch(block, app, opener);
            strip.addView(block);
        }
    }

    private static void slips(Context context, LinearLayout content, List<Catalog.AppEntry> apps, Catalog.Opener opener, boolean animate) {
        LinearLayout strip = Sections.row(context, content);
        int gap = Focus.px(context, R.dimen.gap);
        for (int i = 0; i < apps.size(); i++) {
            final Catalog.AppEntry app = apps.get(i);
            View slip = LayoutInflater.from(context).inflate(R.layout.item_slip, strip, false);
            slip.findViewById(R.id.slip_band).setBackgroundColor(app.color);
            TextView name = slip.findViewById(R.id.slip_name);
            name.setText(app.name);
            TextView meta = slip.findViewById(R.id.slip_meta);
            String version = app.version.length() == 0 ? "" : "  ·  " + app.version;
            meta.setText(app.starsLabel() + version);
            if (i > 0) {
                Sections.leadGap(slip, gap);
            }
            Focus.arm(slip, 1.03f, Focus.outline(context, slip));
            if (animate) {
                Motion.enter(slip, i);
            }
            Focus.key(slip, "home:slip:" + app.name);
            watch(slip, app, opener);
            strip.addView(slip);
        }
    }

    private static void watch(View view, final Catalog.AppEntry app, final Catalog.Opener opener) {
        if (opener == null) {
            return;
        }
        view.setOnClickListener(v -> opener.open(app));
    }

    private static String rankLabel(int rank) {
        return rank < 10 ? "0" + rank : String.valueOf(rank);
    }
}
