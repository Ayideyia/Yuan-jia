package tv.yuanjia;

import android.app.Activity;
import android.content.Context;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

final class DownloadPage {
    interface Actions {
        void toggle(Downloads.Task task);

        void install(Downloads.Task task);

        void delete(Downloads.Task task);
    }

    static View show(Context context, LinearLayout content, Catalog catalog, List<Downloads.Task> tasks, Actions actions) {
        Sections.heading(context, content, context.getString(R.string.download_title),
                context.getString(R.string.proxy_config), new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        if (context instanceof Activity) {
                            ProxyDialog.show((Activity) context);
                        }
                    }
                });
        if (tasks.isEmpty()) {
            TextView message = (TextView) LayoutInflater.from(context).inflate(R.layout.item_message, content, false);
            message.setText(R.string.download_empty);
            message.setGravity(Gravity.CENTER);
            content.addView(message);
            return null;
        }
        View first = null;
        for (int i = 0; i < tasks.size(); i++) {
            View button = row(context, content, catalog, tasks.get(i), actions, i);
            if (first == null) {
                first = button;
            }
        }
        return first;
    }

    static boolean update(LinearLayout content, List<Downloads.Task> tasks) {
        int rows = 0;
        for (int i = 0; i < content.getChildCount(); i++) {
            Object tag = content.getChildAt(i).getTag();
            if (tag instanceof String && ((String) tag).startsWith("row:")) {
                rows++;
            }
        }
        if (rows != tasks.size()) {
            return false;
        }
        for (int i = 0; i < tasks.size(); i++) {
            Downloads.Task task = tasks.get(i);
            View row = content.findViewWithTag("row:" + task.name);
            if (row == null) {
                return false;
            }
            TextView status = row.findViewById(R.id.download_status);
            status.setText(task.message);
        }
        return true;
    }

    private static View row(final Context context, LinearLayout content, Catalog catalog, final Downloads.Task task, final Actions actions, int index) {
        View row = LayoutInflater.from(context).inflate(R.layout.item_download, content, false);
        row.setTag("row:" + task.name);
        Catalog.AppEntry app = catalog == null ? null : catalog.find(task.name);
        int color = app == null ? 0xFF5C6B86 : app.color;
        int ink = context.getColor(R.color.ink);
        int white = context.getColor(R.color.white);
        TextView letter = row.findViewById(R.id.download_letter);
        letter.setText(app == null ? letterOf(task.name) : app.letter());
        letter.setTextColor(Focus.onInk(color) ? ink : white);
        letter.setBackgroundColor(color);
        TextView name = row.findViewById(R.id.download_name);
        name.setText(task.name);
        TextView status = row.findViewById(R.id.download_status);
        status.setText(task.message);

        TextView toggle = row.findViewById(R.id.download_toggle);
        TextView cancel = row.findViewById(R.id.download_cancel);
        TextView install = row.findViewById(R.id.download_install);
        TextView delete = row.findViewById(R.id.download_delete);
        boolean running = task.state == Downloads.RUN;
        boolean ready = task.state == Downloads.READY;
        boolean busy = task.state == Downloads.INSTALLING;
        toggle.setVisibility(busy || ready ? View.GONE : View.VISIBLE);
        cancel.setVisibility(busy || ready ? View.GONE : View.VISIBLE);
        install.setVisibility(ready ? View.VISIBLE : View.GONE);
        delete.setVisibility(ready ? View.VISIBLE : View.GONE);
        toggle.setText(running ? R.string.pause_download : R.string.resume_download);
        Focus.arm(toggle, 1.04f, Focus.paper(context, toggle));
        Focus.arm(cancel, 1.04f, Focus.paper(context, cancel));
        Focus.arm(install, 1.04f, Focus.paper(context, install));
        Focus.arm(delete, 1.04f, Focus.paper(context, delete));
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                actions.toggle(task);
            }
        });
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                actions.delete(task);
            }
        });
        install.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                actions.install(task);
            }
        });
        delete.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                actions.delete(task);
            }
        });
        Motion.enter(row, index);
        content.addView(row);
        if (toggle.getVisibility() == View.VISIBLE) {
            return toggle;
        }
        if (install.getVisibility() == View.VISIBLE) {
            return install;
        }
        return delete.getVisibility() == View.VISIBLE ? delete : null;
    }

    private static String letterOf(String name) {
        if (name.length() == 0) {
            return "?";
        }
        int cp = name.codePointAt(0);
        if (cp >= 'a' && cp <= 'z') {
            cp = cp - 32;
        }
        return new String(Character.toChars(cp));
    }
}
