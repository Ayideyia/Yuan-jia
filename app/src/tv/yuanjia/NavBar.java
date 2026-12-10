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
    private final LinearLayout menu;
    private final Listener listener;
    private final List<Item> items = new ArrayList<Item>();
    private final int ink;
    private final int muted;
    private final int accent;
    private final int paper;
    private String section = Catalog.HOME;

    NavBar(Context context, LinearLayout menu, LinearLayout settings, List<String> categories, Listener listener) {
        this.context = context;
        this.menu = menu;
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

    /**
     * Replace the category items (between 首页 and the right-hand group) with
     * {@code categories}. Items that keep their id keep their views, so focus on
     * an unchanged category is not lost; a focused category that disappeared
     * hands focus to 首页.
     */
    void setCategories(List<String> categories) {
        List<Item> old = new ArrayList<Item>();
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            if (!Catalog.HOME.equals(item.id) && !Catalog.DOWNLOADS.equals(item.id)
                    && !Catalog.SETTINGS.equals(item.id)) {
                old.add(item);
            }
        }
        boolean same = old.size() == categories.size();
        for (int i = 0; same && i < old.size(); i++) {
            same = old.get(i).id.equals(categories.get(i));
        }
        if (same) {
            return;
        }
        String focused = focusedId();
        List<Item> next = new ArrayList<Item>();
        for (int i = 0; i < items.size(); i++) {
            if (Catalog.HOME.equals(items.get(i).id)) {
                next.add(items.get(i));
            }
        }
        for (int i = 0; i < old.size(); i++) {
            menu.removeView(old.get(i).view);
        }
        for (int i = 0; i < categories.size(); i++) {
            String id = categories.get(i);
            Item reuse = null;
            for (int j = 0; j < old.size(); j++) {
                if (old.get(j).id.equals(id)) {
                    reuse = old.get(j);
                    break;
                }
            }
            if (reuse != null) {
                menu.addView(reuse.view);
                next.add(reuse);
            } else {
                next.add(create(menu, id, id));
            }
        }
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            if (Catalog.DOWNLOADS.equals(item.id) || Catalog.SETTINGS.equals(item.id)) {
                next.add(item);
            }
        }
        items.clear();
        items.addAll(next);
        paint();
        if (focused != null) {
            // Removing and re-adding a focused view drops its focus.
            focus(contains(focused) ? focused : Catalog.HOME);
        }
    }

    String focusedId() {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).view.hasFocus()) {
                return items.get(i).id;
            }
        }
        return null;
    }

    private boolean contains(String id) {
        for (int i = 0; i < items.size(); i++) {
            if (id.equals(items.get(i).id)) {
                return true;
            }
        }
        return false;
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
        items.add(create(parent, id, title));
    }

    private Item create(LinearLayout parent, final String id, String title) {
        final View item = LayoutInflater.from(context).inflate(R.layout.item_nav, parent, false);
        TextView label = item.findViewById(R.id.nav_label);
        label.setText(title);
        final Item nav = new Item(id, title, item, label, item.findViewById(R.id.nav_bar));
        item.setOnFocusChangeListener((view, hasFocus) -> {
            paint();
            Motion.elevate(view, hasFocus);
            Motion.focusScale(view, hasFocus ? 1.05f : 1f);
        });
        item.setOnKeyListener((v, keyCode, event) -> {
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
        });
        item.setOnClickListener(view -> listener.onSelect(id));
        parent.addView(item);
        return nav;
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
