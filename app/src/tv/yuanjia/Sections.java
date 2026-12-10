package tv.yuanjia;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Sections {
    static LinearLayout row(Context context, LinearLayout content) {
        LinearLayout line = (LinearLayout) LayoutInflater.from(context).inflate(R.layout.row, content, false);
        content.addView(line);
        return line;
    }

    static void gap(LinearLayout content, int heightPx) {
        content.addView(new View(content.getContext()), new LinearLayout.LayoutParams(1, heightPx));
    }

    static void heading(Context context, LinearLayout content, String title, View.OnClickListener more) {
        heading(context, content, title, context.getString(R.string.more), more);
    }

    static void heading(final Context context, LinearLayout content, String title, String actionText, View.OnClickListener more) {
        heading(context, content, title, -1, actionText, more);
    }

    static void headingWithCount(Context context, LinearLayout content, String title, int count) {
        heading(context, content, title, count, null, null);
    }

    private static void heading(final Context context, LinearLayout content, String title, int count, String actionText, View.OnClickListener more) {
        View row = LayoutInflater.from(context).inflate(R.layout.item_heading, content, false);
        TextView label = row.findViewById(R.id.heading_title);
        label.setText(title);
        if (count >= 0) {
            TextView tally = row.findViewById(R.id.heading_count);
            tally.setText(context.getString(R.string.heading_count, count));
            tally.setVisibility(View.VISIBLE);
        }
        final TextView action = row.findViewById(R.id.heading_more);
        if (more != null) {
            action.setText(actionText);
            action.setVisibility(View.VISIBLE);
            action.setOnClickListener(more);
            Focus.arm(action, 1.03f, new Focus.Skin() {
                @Override
                public void apply(boolean focused) {
                    if (focused) {
                        action.setBackground(Focus.round(context.getColor(R.color.paper), Focus.dp(context, 6)));
                    } else {
                        action.setBackground(null);
                    }
                }
            });
        }
        content.addView(row);
    }

    static void message(Context context, LinearLayout content, String text) {
        TextView view = (TextView) LayoutInflater.from(context).inflate(R.layout.item_message, content, false);
        view.setText(text);
        content.addView(view);
    }

    static void leadGap(View view, int px) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) view.getLayoutParams();
        lp.leftMargin = px;
    }
}
