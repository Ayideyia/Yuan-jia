package tv.yuanjia;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class DetailPage {
    static View show(final Context context, LinearLayout content, Catalog.AppEntry app, String action, String status, boolean showCancel, View.OnClickListener onAction, View.OnClickListener onCancel) {
        View page = LayoutInflater.from(context).inflate(R.layout.page_detail, content, false);
        View panel = page.findViewById(R.id.detail_panel);
        GradientDrawable cover = Focus.round(context.getColor(R.color.cover), Focus.dp(context, 8));
        panel.setBackground(cover);
        TextView letter = page.findViewById(R.id.detail_letter);
        letter.setText(app.letter());
        letter.setTextColor((app.color & 0x00FFFFFF) | 0xAA000000);
        page.findViewById(R.id.detail_band).setBackgroundColor(app.color);

        TextView name = page.findViewById(R.id.detail_name);
        name.setText(app.name);
        TextView facts = page.findViewById(R.id.detail_facts);
        facts.setText(factsOf(context, app));
        TextView desc = page.findViewById(R.id.detail_desc);
        if (app.description.length() == 0) {
            desc.setVisibility(View.GONE);
        } else {
            desc.setText(app.description);
        }
        TextView notes = page.findViewById(R.id.detail_notes);
        if (app.notes.length() == 0) {
            notes.setVisibility(View.GONE);
        } else {
            notes.setText(app.notes);
        }

        final TextView button = page.findViewById(R.id.detail_action);
        button.setText(action);
        button.setOnClickListener(onAction);
        final int accent = context.getColor(R.color.accent);
        final int ink = context.getColor(R.color.ink);
        Focus.arm(button, 1.04f, focused -> button.setBackground(Focus.round(accent, Focus.dp(context, 6))));
        TextView cancel = page.findViewById(R.id.detail_cancel);
        cancel.setOnClickListener(onCancel);
        Focus.arm(cancel, 1.04f, Focus.paper(context, cancel));
        cancel(cancel, showCancel);
        TextView state = page.findViewById(R.id.detail_status);
        status(state, status);
        Focus.key(button, "detail:action");
        Focus.key(cancel, "detail:cancel");
        Motion.enter(page, 0);
        content.addView(page);
        return button;
    }

    /** Refresh the text of the detail already on screen, in place: no rebuild, no animation. */
    static void rebind(View root, Catalog.AppEntry app) {
        TextView letter = root.findViewById(R.id.detail_letter);
        letter.setText(app.letter());
        letter.setTextColor((app.color & 0x00FFFFFF) | 0xAA000000);
        root.findViewById(R.id.detail_band).setBackgroundColor(app.color);
        TextView name = root.findViewById(R.id.detail_name);
        name.setText(app.name);
        TextView facts = root.findViewById(R.id.detail_facts);
        facts.setText(factsOf(root.getContext(), app));
        TextView desc = root.findViewById(R.id.detail_desc);
        if (app.description.length() == 0) {
            desc.setVisibility(View.GONE);
        } else {
            desc.setText(app.description);
            desc.setVisibility(View.VISIBLE);
        }
        TextView notes = root.findViewById(R.id.detail_notes);
        if (app.notes.length() == 0) {
            notes.setVisibility(View.GONE);
        } else {
            notes.setText(app.notes);
            notes.setVisibility(View.VISIBLE);
        }
    }

    static void cancel(TextView button, boolean visible) {
        button.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    static void status(TextView state, String status) {
        if (status == null || status.length() == 0) {
            state.setText("");
            state.setVisibility(View.GONE);
            return;
        }
        state.setText(status);
        state.setVisibility(View.VISIBLE);
    }

    private static String factsOf(Context context, Catalog.AppEntry app) {
        StringBuilder line = new StringBuilder();
        line.append("★ ").append(app.starsLabel());
        append(line, app.version);
        append(line, app.published);
        append(line, app.license);
        if (app.tvKind == Catalog.TV_YES) {
            append(line, context.getString(R.string.tv_yes));
        } else if (app.tvKind == Catalog.TV_PARTIAL) {
            append(line, context.getString(R.string.tv_partial));
        }
        if (app.prerelease) {
            append(line, context.getString(R.string.prerelease));
        }
        return line.toString();
    }

    private static void append(StringBuilder line, String value) {
        if (value == null || value.length() == 0) {
            return;
        }
        line.append("    ").append(value);
    }
}
