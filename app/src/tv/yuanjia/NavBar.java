package tv.yuanjia;

import android.content.Context;
import android.graphics.Typeface;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

final class NavBar {
    interface Listener {
        void onSelect(String id);
    }

    private final Context context;
    private final Listener listener;
    private final List<Item> items = new ArrayList<Item>();
    private final int ink;
    private final int muted;
    private final int accent;
    private final int paper;
    private String section = Catalog.HOME;

    NavBar(Context context, LinearLayout menu, LinearLayout settings, List<String> categories, Listener listener) {
        this.context = context;
        this.listener = listener;
        ink = context.getColor(R.color.ink);
        muted = context.getColor(R.color.muted);
        accent = context.getColor(R.color.accent);
        paper = context.getColor(R.color.paper);
        add(menu, Catalog.HOME, context.getString(R.string.nav_home));
        for (int i = 0; i < categories.size(); i++) {
            String id = categories.get(i);
            add(menu, id, id);
        }
        add(settings, Catalog.DOWNLOADS, context.getString(R.string.nav_downloads));
        add(settings, Catalog.SETTINGS, context.getString(R.string.nav_settings));
        setDownloadCount(0);
        paint();
    }

    void setDownloadCount(int count) {
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            if (Catalog.DOWNLOADS.equals(item.id)) {
                if (count > 0) {
                    item.label.setText(context.getString(R.string.nav_downloads_count, count));
                } else {
                    item.label.setText(R.string.nav_downloads);
                }
            }
        }
    }

    void focus(String id) {
        for (int i = 0; i < items.size(); i++) {
            if (id.equals(items.get(i).id)) {
                items.get(i).view.requestFocus();
                return;
            }
        }
    }

    boolean hasFocus() {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).view.hasFocus()) {
                return true;
            }
        }
        return false;
    }

    String title(String id) {
        for (int i = 0; i < items.size(); i++) {
            if (id.equals(items.get(i).id)) {
                return items.get(i).title;
            }
        }
        if (Catalog.ALL.equals(id)) {
            return context.getString(R.string.section_all);
        }
        return id;
    }

    void paint(String section) {
        this.section = section;
        paint();
    }

    private void add(LinearLayout parent, final String id, String title) {
        final View item = LayoutInflater.from(context).inflate(R.layout.item_nav, parent, false);
        TextView label = item.findViewById(R.id.nav_label);
        label.setText(title);
        final Item nav = new Item(id, title, item, label, item.findViewById(R.id.nav_bar));
        items.add(nav);
        item.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View view, boolean hasFocus) {
                paint();
                Motion.elevate(view, hasFocus);
                Motion.focusScale(view, hasFocus ? 1.05f : 1f);
            }
        });
        item.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (keyCode != KeyEvent.KEYCODE_DPAD_CENTER
                        && keyCode != KeyEvent.KEYCODE_ENTER) {
                    return false;
                }
                float target = v.hasFocus() ? 1.05f : 1f;
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    Motion.pressDown(v, target);
                } else if (event.getAction() == KeyEvent.ACTION_UP) {
                    Motion.pressUp(v, target);
                }
                return false;
            }
        });
        item.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                listener.onSelect(id);
            }
        });
        parent.addView(item);
    }

    private void paint() {
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            boolean selected = section.equals(item.id)
                    || (Catalog.ALL.equals(section) && Catalog.HOME.equals(item.id));
            boolean focused = item.view.hasFocus();
            item.label.setTextColor(selected ? ink : (focused ? accent : muted));
            item.label.setTypeface(selected || focused ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            item.bar.setBackgroundColor(selected || focused ? accent : 0x00000000);
            if (focused) {
                item.view.setBackground(Focus.round(paper, Focus.dp(context, 6)));
            } else {
                item.view.setBackground(null);
            }
        }
    }

    private static final class Item {
        final String id;
        final String title;
        final View view;
        final TextView label;
        final View bar;

        Item(String id, String title, View view, TextView label, View bar) {
            this.id = id;
            this.title = title;
            this.view = view;
            this.label = label;
            this.bar = bar;
        }
    }
}
