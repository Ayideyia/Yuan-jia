package tv.yuanjia;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

final class AppListPage {
    private static final int COLS = 2;

    static View show(Context context, LinearLayout content, String title, List<Catalog.AppEntry> apps, Catalog.Opener opener) {
        return show(context, content, title, apps, opener, true);
    }

    /** {@code animate} is false when the page is rebuilt in place after a catalog refresh. */
    static View show(Context context, LinearLayout content, String title, List<Catalog.AppEntry> apps, Catalog.Opener opener, boolean animate) {
        Sections.headingWithCount(context, content, title, apps.size());
        if (apps.isEmpty()) {
            Sections.message(context, content, context.getString(R.string.empty_category));
            return null;
        }
        return grid(context, content, apps, opener, animate);
    }

    private static View grid(final Context context, LinearLayout content, List<Catalog.AppEntry> apps, final Catalog.Opener opener, boolean animate) {
        View first = null;
        LinearLayout line = null;
        int gap = Focus.px(context, R.dimen.gap);
        int ink = context.getColor(R.color.ink);
        int white = context.getColor(R.color.white);
        for (int i = 0; i < apps.size(); i++) {
            if (i % COLS == 0) {
                line = Sections.row(context, content);
            }
            final Catalog.AppEntry app = apps.get(i);
            View card = LayoutInflater.from(context).inflate(R.layout.item_card, line, false);
            int fg = Focus.onInk(app.color) ? ink : white;
            TextView letter = card.findViewById(R.id.card_letter);
            letter.setText(app.letter());
            letter.setTextColor(fg);
            letter.setBackgroundColor(app.color);
            TextView name = card.findViewById(R.id.card_name);
            name.setText(app.name);
            TextView stars = card.findViewById(R.id.card_stars);
            stars.setText(app.starsLabel());
            TextView version = card.findViewById(R.id.card_version);
            if (app.version.length() == 0) {
                version.setVisibility(View.GONE);
            } else {
                version.setText("·  " + app.version);
            }
            if (i % COLS != 0) {
                Sections.leadGap(card, gap);
            }
            Focus.arm(card, 1.03f, Focus.outline(context, card));
            if (animate) {
                Motion.enter(card, i);
            }
            Focus.key(card, "list:" + app.name);
            if (opener != null) {
                card.setOnClickListener(v -> opener.open(app));
            }
            line.addView(card);
            if (first == null) {
                first = card;
            }
        }
        int rem = apps.size() % COLS;
        if (line != null && rem != 0) {
            for (int i = 0; i < COLS - rem; i++) {
                line.addView(new View(context), new LinearLayout.LayoutParams(0, 0, 1f));
            }
        }
        return first;
    }
}
