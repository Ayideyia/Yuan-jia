package tv.yuanjia;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Sole Activity. Top chrome is created once; navigation swaps the content pane.
 */
public class MainActivity extends Activity {
    private LinearLayout content;
    private ScrollView scroller;
    private NavBar nav;
    private Catalog catalog;
    private String catalogError;

    /**
     * Set while a detail is shown and the catalog changed underneath it: the
     * saved source page is rebuilt from the new catalog when the detail closes.
     */
    private boolean sourceStale;
    private String sourceFocusKey;

    /** Current section id ({@link Catalog#HOME}, a category, downloads, settings, or all). */
    private String page = Catalog.HOME;
    /** Non-null while the detail pane is showing. */
    private Catalog.AppEntry detail;
    /** Section that opened the detail pane; used by back. */
    private String detailSource;

    private View entry;
    private String downloadShape = "";
    /** True while a page is rebuilt in place after a catalog refresh: no entrance animation. */
    private boolean quietBind;

    /**
     * The source page kept intact while a detail is shown: its views, the
     * scroll offset, and the view that had focus. Restored on back.
     */
    private final List<View> sourceViews = new ArrayList<View>();
    private int sourceScrollY;
    private View sourceFocus;
    private View sourceEntry;

    private final Downloads.Listener watch = () -> {
        if (nav != null) {
            nav.setDownloadCount(Downloads.get(MainActivity.this).tasks().size());
        }
        onDownloadsChanged();
    };

    private final Catalog.Opener opener = app -> showDetail(page, app);

    private final DownloadPage.Actions downloadActions = new DownloadPage.Actions() {
        @Override
        public void toggle(Downloads.Task task) {
            Downloads downloads = Downloads.get(MainActivity.this);
            if (task.state == Downloads.RUN) {
                downloads.pause(task.name);
                return;
            }
            Catalog.AppEntry app = catalog == null ? null : catalog.find(task.name);
            if (app != null) {
                downloads.start(app, false);
            } else {
                downloads.resume(task.name);
            }
        }

        @Override
        public void install(Downloads.Task task) {
            Installer.get(MainActivity.this).install(
                    MainActivity.this, task.name, task.version,
                    Downloads.get(MainActivity.this).apk(task.name));
        }

        @Override
        public void delete(Downloads.Task task) {
            Downloads.get(MainActivity.this).delete(task.name);
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(Screen.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        content = findViewById(R.id.content);
        scroller = findViewById(R.id.scroller);
        applyInsets();

        NavBar.Listener listener = id -> showSection(id, true);

        List<String> categories = Collections.emptyList();
        try {
            catalog = CatalogSync.loadLocal(this).catalog;
            categories = catalog.categories;
        } catch (Exception error) {
            // Nothing local to show yet; a background fetch may still recover.
            catalog = null;
            catalogError = error.getMessage();
        }

        nav = new NavBar(this, findViewById(R.id.nav_menu), findViewById(R.id.nav_settings),
                categories, listener);
        page = Catalog.HOME;
        if (catalog != null) {
            bindAndFocus(false);
        } else {
            showCatalogFailed();
        }
        nav.setDownloadCount(Downloads.get(this).tasks().size());

        CatalogSync.setListener(this::onCatalogFetched);
        CatalogSync.refreshIfDue(this);
    }

    private void showCatalogFailed() {
        content.removeAllViews();
        Sections.message(this, content, catalogError == null ? getString(R.string.catalog_failed) : catalogError);
    }

    /** Show a top-level section. {@code focusNav} keeps focus on the matching nav item. */
    void showSection(String id, boolean focusNav) {
        if (nav == null || catalog == null) {
            return;
        }
        if (detail == null && id.equals(page)) {
            if (focusNav) {
                nav.focus(selectedNavId());
            }
            return;
        }
        clearDetail(false);
        dropSource();
        page = id;
        bindAndFocus(focusNav);
    }

    void showDetail(String source, Catalog.AppEntry app) {
        if (nav == null || catalog == null || app == null) {
            return;
        }
        if (detail == null) {
            saveSource();
        }
        detailSource = source == null ? page : source;
        detail = app;
        page = detailSource;
        Downloads.get(this).foreground(app.name, true);
        content.removeAllViews();
        if (scroller != null) {
            scroller.scrollTo(0, 0);
        }
        entry = bindPage();
        nav.paint(selectedNavId());
        if (entry != null) {
            entry.requestFocus();
        }
    }

    /** Detach the current page from the content pane without discarding its views. */
    private void saveSource() {
        sourceScrollY = scroller == null ? 0 : scroller.getScrollY();
        sourceFocus = content.findFocus();
        sourceFocusKey = Focus.keyOf(sourceFocus);
        sourceStale = false;
        sourceEntry = entry;
        sourceViews.clear();
        for (int i = 0; i < content.getChildCount(); i++) {
            sourceViews.add(content.getChildAt(i));
        }
        content.removeAllViews();
    }

    /** Put the saved source page back, with its scroll offset and focus. */
    private void restoreSource() {
        if (sourceStale) {
            // The catalog changed while the detail was open: rebuild the source
            // page from the new catalog, keeping its scroll offset and focus.
            sourceStale = false;
            final String key = sourceFocusKey != null ? sourceFocusKey : Focus.keyOf(sourceFocus);
            final boolean navWasHere = sourceFocus == null && nav.hasFocus();
            final int scrollY = sourceScrollY;
            dropSource();
            content.removeAllViews();
            quietBind = true;
            try {
                entry = bindPage();
            } finally {
                quietBind = false;
            }
            nav.paint(selectedNavId());
            restoreFocusAndScroll(key, navWasHere, false, null, scrollY);
            return;
        }
        content.removeAllViews();
        for (int i = 0; i < sourceViews.size(); i++) {
            content.addView(sourceViews.get(i));
        }
        sourceViews.clear();
        entry = sourceEntry;
        sourceEntry = null;
        final View focus = sourceFocus;
        sourceFocus = null;
        sourceFocusKey = null;
        final int scrollY = sourceScrollY;
        nav.paint(selectedNavId());
        if (scroller != null) {
            // ScrollView clamps to 0 until the restored children are laid out.
            scroller.post(() -> scroller.scrollTo(0, scrollY));
        }
        if (focus != null) {
            focus.requestFocus();
            // Re-check after the restored views are laid out, in case attaching
            // them moved focus somewhere else.
            content.post(() -> {
                if (!focus.hasFocus()) {
                    focus.requestFocus();
                }
            });
        }
    }

    private void clearDetail(boolean toastIfRunning) {
        if (detail == null) {
            return;
        }
        Downloads downloads = Downloads.get(this);
        if (toastIfRunning) {
            Downloads.Task task = downloads.task(detail.name);
            if (task != null && task.state == Downloads.RUN) {
                Toast.makeText(this, R.string.download_background, Toast.LENGTH_SHORT).show();
            }
        }
        downloads.foreground(detail.name, false);
        detail = null;
        detailSource = null;
    }

    private void dropSource() {
        sourceViews.clear();
        sourceFocus = null;
        sourceFocusKey = null;
        sourceStale = false;
        sourceEntry = null;
        sourceScrollY = 0;
    }

    /**
     * Rebuild the content pane, then put focus on either the selected nav item
     * or the page's primary entry (first card / detail action). The home poster
     * never takes focus by default; home falls back to the nav's 首页 item.
     */
    private void bindAndFocus(boolean focusNav) {
        content.removeAllViews();
        if (scroller != null) {
            scroller.scrollTo(0, 0);
        }
        entry = bindPage();
        nav.paint(selectedNavId());
        if (focusNav) {
            nav.focus(selectedNavId());
            return;
        }
        if (entry != null && !(detail == null && Catalog.HOME.equals(page))) {
            entry.requestFocus();
            return;
        }
        // The home poster is not a default focus target; home falls back to
        // the nav's 首页 item.
        nav.focus(selectedNavId());
    }

    private View bindPage() {
        if (detail != null) {
            return DetailPage.show(this, content, detail, actionLabel(), statusLabel(), canCancel(),
                    view -> onDetailAction(),
                    view -> {
                        if (detail != null) {
                            Downloads.get(MainActivity.this).delete(detail.name);
                        }
                    });
        }
        if (catalog == null) {
            Sections.message(this, content, catalogError == null ? getString(R.string.catalog_failed) : catalogError);
            return null;
        }
        if (Catalog.HOME.equals(page)) {
            return HomePage.show(this, content, catalog, () -> showSection(Catalog.ALL, false), opener);
        }
        if (Catalog.SETTINGS.equals(page)) {
            SettingsPage.show(this, content, catalog.apps.size());
            return null;
        }
        if (Catalog.DOWNLOADS.equals(page)) {
            downloadShape = Downloads.get(this).shape();
            return DownloadPage.show(this, content, catalog, Downloads.get(this).tasks(), downloadActions, !quietBind);
        }
        List<Catalog.AppEntry> apps = Catalog.ALL.equals(page)
                ? catalog.allByStars()
                : catalog.inNav(page);
        return AppListPage.show(this, content, nav.title(page), apps, opener, !quietBind);
    }

    /** A section id that this catalog can show. */
    private boolean sectionExists(String id) {
        if (Catalog.HOME.equals(id) || Catalog.SETTINGS.equals(id)
                || Catalog.DOWNLOADS.equals(id) || Catalog.ALL.equals(id)) {
            return true;
        }
        return catalog != null && catalog.categories.contains(id);
    }

    /**
     * The remote catalog of this version arrived and was cached. Success only:
     * failures are silent and keep the cached or bundled catalog.
     */
    private void onCatalogFetched(CatalogSync.Result result) {
        if (isDestroyed() || isFinishing() || nav == null) {
            return;
        }
        if (result.changed) {
            applyCatalog(result.catalog);
            CatalogSync.markShown(result.raw);
            Toast.makeText(this, R.string.catalog_updated, Toast.LENGTH_SHORT).show();
            return;
        }
        // Same content: still a successful fetch (the clock and the update time
        // were stored), but no toast. Only the about page's time may differ.
        if (detail == null && Catalog.SETTINGS.equals(page)) {
            SettingsPage.showCatalogUpdated(content);
        } else if (detail != null && Catalog.SETTINGS.equals(page)) {
            for (int i = 0; i < sourceViews.size(); i++) {
                SettingsPage.showCatalogUpdated(sourceViews.get(i));
            }
        }
    }

    /** Swap in a changed catalog and refresh what is on screen without moving focus. */
    private void applyCatalog(Catalog next) {
        catalog = next;
        HomePage.catalogReplaced(catalog);
        nav.setCategories(catalog.categories);

        if (detail != null) {
            Catalog.AppEntry fresh = catalog.find(detail.name);
            if (fresh != null) {
                // Update the detail in place; its buttons read the detail field.
                detail = fresh;
                DetailPage.rebind(content, detail);
                refreshDetailChrome();
            }
            // Gone from the new catalog: keep showing the old detail until the user leaves.
            if (!sectionExists(page)) {
                page = Catalog.HOME;
                detailSource = Catalog.HOME;
            }
            sourceStale = true;
            nav.paint(selectedNavId());
            return;
        }

        if (!sectionExists(page)) {
            page = Catalog.HOME;
        }
        View focused = getCurrentFocus();
        boolean navFocused = nav.hasFocus();
        String navId = nav.focusedId();
        String key = navFocused ? null : Focus.keyOf(content.findFocus());
        int scrollY = scroller == null ? 0 : scroller.getScrollY();
        boolean hadFocus = focused != null;

        content.removeAllViews();
        quietBind = true;
        try {
            entry = bindPage();
        } finally {
            quietBind = false;
        }
        nav.paint(selectedNavId());
        restoreFocusAndScroll(key, navFocused, hadFocus, navId, scrollY);
    }

    /**
     * After an in-place rebuild: focus the item with the same key if it is still
     * there, otherwise the selected nav item; keep the scroll offset.
     */
    private void restoreFocusAndScroll(String key, boolean navFocused, boolean hadFocus, String navId, int scrollY) {
        View target = null;
        if (navFocused) {
            // Nav focus is kept by the nav itself; a removed category already fell back to 首页.
        } else if (key != null) {
            target = Focus.findKey(content, key);
        }
        if (target != null) {
            target.requestFocus();
        } else if (!navFocused && (hadFocus || key != null)) {
            nav.focus(selectedNavId());
        } else if (navFocused && navId != null && nav.focusedId() == null) {
            nav.focus(navId);
        }
        if (scroller != null) {
            final View restored = target;
            scroller.post(() -> {
                if (restored != null && !restored.hasFocus() && restored.isAttachedToWindow()) {
                    restored.requestFocus();
                }
                scroller.scrollTo(0, scrollY);
            });
        }
    }

    /** Nav selection mark: "全部应用" keeps 首页 underlined. */
    private String selectedNavId() {
        if (Catalog.ALL.equals(page)) {
            return Catalog.HOME;
        }
        return page;
    }

    private void onDownloadsChanged() {
        if (detail != null) {
            refreshDetailChrome();
            return;
        }
        if (!Catalog.DOWNLOADS.equals(page) || catalog == null || content == null) {
            return;
        }
        final Downloads downloads = Downloads.get(this);
        final String shape = downloads.shape();
        if (shape.equals(downloadShape) && DownloadPage.update(content, downloads.tasks())) {
            return;
        }
        content.post(() -> {
            if (content == null || !Catalog.DOWNLOADS.equals(page) || detail != null) {
                return;
            }
            if (!shape.equals(downloads.shape())) {
                onDownloadsChanged();
                return;
            }
            downloadShape = shape;
            boolean keepNav = entry == null || (nav != null && nav.hasFocus());
            content.removeAllViews();
            entry = DownloadPage.show(MainActivity.this, content, catalog, downloads.tasks(), downloadActions);
            if (keepNav) {
                nav.focus(Catalog.DOWNLOADS);
            } else if (entry != null) {
                entry.requestFocus();
            } else {
                nav.focus(Catalog.DOWNLOADS);
            }
        });
    }

    private void refreshDetailChrome() {
        if (detail == null || content == null) {
            return;
        }
        TextView button = content.findViewById(R.id.detail_action);
        TextView cancel = content.findViewById(R.id.detail_cancel);
        TextView status = content.findViewById(R.id.detail_status);
        if (button != null) {
            button.setText(actionLabel());
        }
        if (cancel != null) {
            DetailPage.cancel(cancel, canCancel());
        }
        if (status != null) {
            DetailPage.status(status, statusLabel());
        }
    }

    private void onDetailAction() {
        Catalog.AppEntry shown = detail;
        if (shown == null) {
            return;
        }
        Downloads downloads = Downloads.get(this);
        Downloads.Task task = downloads.task(shown.name);
        if (task != null && task.state == Downloads.RUN) {
            downloads.pause(shown.name);
            return;
        }
        if (task != null && task.state == Downloads.INSTALLING) {
            return;
        }
        Installer installer = Installer.get(this);
        if (installer.isCurrent(shown)) {
            // Own app at the catalog version: button is "已安装", do not relaunch ourselves.
            if (!installer.isSelf(shown)) {
                installer.launch(this, shown);
            }
            return;
        }
        if (task != null && task.state == Downloads.READY) {
            installer.install(this, shown.name, shown.version, downloads.apk(shown.name));
            return;
        }
        downloads.start(shown, true);
    }

    private String actionLabel() {
        Downloads.Task task = Downloads.get(this).task(detail.name);
        if (task != null && task.state == Downloads.RUN) {
            return getString(R.string.pause_download);
        }
        if (task != null && task.state == Downloads.INSTALLING) {
            return getString(R.string.installing);
        }
        Installer installer = Installer.get(this);
        if (installer.isCurrent(detail)) {
            // Own store app: stay on "已安装" instead of "打开" (would only restart us).
            if (installer.isSelf(detail)) {
                return getString(R.string.installed);
            }
            return getString(R.string.open_app);
        }
        if (task != null && (task.state == Downloads.PAUSE || task.state == Downloads.FAIL)) {
            return getString(R.string.resume_download);
        }
        if (installer.isInstalled(detail)) {
            return getString(R.string.update_app);
        }
        return getString(R.string.install);
    }

    private boolean canCancel() {
        Downloads.Task task = Downloads.get(this).task(detail.name);
        if (task == null) {
            return false;
        }
        return task.state == Downloads.RUN
                || task.state == Downloads.PAUSE
                || task.state == Downloads.FAIL;
    }

    private String statusLabel() {
        Downloads.Task task = Downloads.get(this).task(detail.name);
        if (task != null && task.message != null && task.message.length() > 0) {
            return task.message;
        }
        if (Installer.get(this).isCurrent(detail)) {
            return getString(R.string.installed);
        }
        return "";
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (nav == null) {
            return;
        }
        Downloads downloads = Downloads.get(this);
        downloads.addListener(watch);
        Installer installer = Installer.get(this);
        installer.attach(this);
        installer.resumePermission(this);
        nav.setDownloadCount(downloads.tasks().size());
        if (detail != null) {
            downloads.foreground(detail.name, true);
        }
        onDownloadsChanged();
        HomePage.resumeRotation();
        CatalogSync.refreshIfDue(this);
    }


    @Override
    protected void onPause() {
        HomePage.pauseRotation();
        if (nav != null) {
            Downloads.get(this).removeListener(watch);
            Installer.get(this).detach(this);
            if (detail != null) {
                Downloads.get(this).foreground(detail.name, false);
            }
        }
        super.onPause();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        goBack();
    }

    private void goBack() {
        if (detail != null) {
            String from = detailSource == null ? Catalog.HOME : detailSource;
            clearDetail(true);
            page = from;
            restoreSource();
            return;
        }
        if (!Catalog.HOME.equals(page)) {
            showSection(Catalog.HOME, false);
            return;
        }
        finish();
        overridePendingTransition(0, 0);
    }

    private void applyInsets() {
        final View root = findViewById(R.id.root);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int left;
            int top;
            int right;
            int bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                left = bars.left;
                top = bars.top;
                right = bars.right;
                bottom = bars.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
            }
            view.setPadding(left, top, right, bottom);
            return insets;
        });
        root.requestApplyInsets();
    }
}
