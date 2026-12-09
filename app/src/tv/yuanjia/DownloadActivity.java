package tv.yuanjia;

import android.view.View;

public class DownloadActivity extends StoreActivity {
    private String shown = "";

    private final DownloadPage.Actions actions = new DownloadPage.Actions() {
        @Override
        public void toggle(Downloads.Task task) {
            Downloads downloads = Downloads.get(DownloadActivity.this);
            if (task.state == Downloads.RUN) {
                downloads.pause(task.name);
                return;
            }
            Catalog.AppEntry app = catalog.find(task.name);
            if (app != null) {
                downloads.start(app, false);
            } else {
                downloads.resume(task.name);
            }
        }

        @Override
        public void install(Downloads.Task task) {
            Installer.get(DownloadActivity.this).install(
                    DownloadActivity.this, task.name, task.version, Downloads.get(DownloadActivity.this).apk(task.name));
        }

        @Override
        public void delete(Downloads.Task task) {
            Downloads.get(DownloadActivity.this).delete(task.name);
        }
    };

    @Override
    String navSection() {
        return Catalog.DOWNLOADS;
    }

    @Override
    boolean focusContent() {
        return !Downloads.get(this).tasks().isEmpty();
    }

    @Override
    View showPage() {
        shown = Downloads.get(this).shape();
        return DownloadPage.show(this, content, catalog, Downloads.get(this).tasks(), actions);
    }

    @Override
    void onDownloadsChanged() {
        if (catalog == null || content == null) {
            return;
        }
        final Downloads downloads = Downloads.get(this);
        final String shape = downloads.shape();
        if (shape.equals(shown) && DownloadPage.update(content, downloads.tasks())) {
            return;
        }
        content.post(new Runnable() {
            @Override
            public void run() {
                if (content == null) {
                    return;
                }
                if (!shape.equals(downloads.shape())) {
                    onDownloadsChanged();
                    return;
                }
                shown = shape;
                content.removeAllViews();
                View first = DownloadPage.show(DownloadActivity.this, content, catalog, downloads.tasks(), actions);
                if (first != null) {
                    first.requestFocus();
                } else if (nav != null) {
                    nav.focus(Catalog.DOWNLOADS);
                }
            }
        });
    }
}
