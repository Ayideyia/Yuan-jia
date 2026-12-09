package tv.yuanjia;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;

import java.util.Collections;
import java.util.List;

abstract class StoreActivity extends Activity {
    LinearLayout content;
    NavBar nav;
    Catalog catalog;
    private View entry;
    private boolean pendingFocus;
    private boolean leaving;
    private final Downloads.Listener watch = new Downloads.Listener() {
        @Override
        public void onChanged() {
            if (nav != null) {
                nav.setDownloadCount(Downloads.get(StoreActivity.this).tasks().size());
            }
            onDownloadsChanged();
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
        applyInsets();
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    new android.window.OnBackInvokedCallback() {
                        @Override
                        public void onBackInvoked() {
                            leave();
                        }
                    });
        }
        NavBar.Listener listener = new NavBar.Listener() {
            @Override
            public void onSelect(String id) {
                if (entry != null) {
                    entry.requestFocus();
                }
                Pages.open(StoreActivity.this, id);
            }
        };
        List<String> categories = Collections.emptyList();
        try {
            catalog = Catalog.load(this);
            categories = catalog.categories;
        } catch (Exception error) {
            nav = new NavBar(this, findViewById(R.id.nav_menu), findViewById(R.id.nav_settings), categories, listener);
            String message = error.getMessage();
            Sections.message(this, content, message == null ? getString(R.string.catalog_failed) : message);
            return;
        }
        nav = new NavBar(this, findViewById(R.id.nav_menu), findViewById(R.id.nav_settings), categories, listener);
        entry = showPage();
        nav.paint(navSection());
        if (focusContent()) {
            nav.hold(null);
            if (entry != null) {
                entry.setFocusedByDefault(true);
            }
        } else {
            nav.hold(navSection());
        }
        pendingFocus = true;
        nav.setDownloadCount(Downloads.get(this).tasks().size());
    }

    void onDownloadsChanged() {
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
        onDownloadsChanged();
    }

    @Override
    protected void onPause() {
        if (nav != null) {
            Downloads.get(this).removeListener(watch);
            Installer.get(this).detach(this);
        }
        super.onPause();
    }

    abstract String navSection();

    abstract View showPage();

    /** Rebuild the page. Home uses this on each return visit. */
    void showAgain() {
        if (content == null || catalog == null) {
            return;
        }
        content.removeAllViews();
        entry = showPage();
        pendingFocus = true;
        if (entry != null) {
            entry.setFocusedByDefault(true);
            entry.requestFocus();
        }
    }

    boolean focusContent() {
        return true;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || !pendingFocus || nav == null) {
            return;
        }
        pendingFocus = false;
        View target = focusContent() ? entry : nav.held();
        if (target != null && !target.hasFocus()) {
            target.requestFocus();
        }
        nav.release();
    }

    @Override
    public void onBackPressed() {
        leave();
    }

    void leave() {
        if (leaving) {
            return;
        }
        leaving = true;
        finish();
        overridePendingTransition(0, 0);
    }

    private void applyInsets() {
        final View root = findViewById(R.id.root);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View view, WindowInsets insets) {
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
            }
        });
        root.requestApplyInsets();
    }
}
