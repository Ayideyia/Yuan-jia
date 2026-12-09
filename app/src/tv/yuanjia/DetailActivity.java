package tv.yuanjia;

import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

public class DetailActivity extends StoreActivity {
    private Catalog.AppEntry app;

    @Override
    String navSection() {
        String section = getIntent().getStringExtra(Pages.SECTION);
        return section == null ? Catalog.HOME : section;
    }

    @Override
    View showPage() {
        app = catalog.find(getIntent().getStringExtra(Pages.APP));
        if (app == null) {
            Sections.message(this, content, getString(R.string.catalog_failed));
            return null;
        }
        final Catalog.AppEntry shown = app;
        return DetailPage.show(this, content, shown, actionLabel(), statusLabel(), canCancel(), new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                onAction(shown);
            }
        }, new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                Downloads.get(DetailActivity.this).delete(shown.name);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (app != null) {
            Downloads.get(this).foreground(app.name, true);
        }
    }

    @Override
    protected void onPause() {
        if (app != null) {
            Downloads downloads = Downloads.get(this);
            Downloads.Task task = downloads.task(app.name);
            if (isFinishing() && task != null && task.state == Downloads.RUN) {
                Toast.makeText(this, R.string.download_background, Toast.LENGTH_SHORT).show();
            }
            downloads.foreground(app.name, false);
        }
        super.onPause();
    }

    @Override
    void onDownloadsChanged() {
        if (app == null || content == null) {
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

    private void onAction(Catalog.AppEntry shown) {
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
            installer.launch(this, shown);
            return;
        }
        if (task != null && task.state == Downloads.READY) {
            installer.install(this, shown.name, shown.version, downloads.apk(shown.name));
            return;
        }
        downloads.start(shown, true);
    }

    private String actionLabel() {
        Downloads.Task task = Downloads.get(this).task(app.name);
        if (task != null && task.state == Downloads.RUN) {
            return getString(R.string.pause_download);
        }
        if (task != null && task.state == Downloads.INSTALLING) {
            return getString(R.string.installing);
        }
        if (Installer.get(this).isCurrent(app)) {
            return getString(R.string.open_app);
        }
        if (task != null && (task.state == Downloads.PAUSE || task.state == Downloads.FAIL)) {
            return getString(R.string.resume_download);
        }
        if (Installer.get(this).isInstalled(app)) {
            return getString(R.string.update_app);
        }
        return getString(R.string.install);
    }

    private boolean canCancel() {
        Downloads.Task task = Downloads.get(this).task(app.name);
        if (task == null) {
            return false;
        }
        return task.state == Downloads.RUN
                || task.state == Downloads.PAUSE
                || task.state == Downloads.FAIL;
    }

    private String statusLabel() {
        Downloads.Task task = Downloads.get(this).task(app.name);
        if (task != null && task.message != null && task.message.length() > 0) {
            return task.message;
        }
        if (Installer.get(this).isCurrent(app)) {
            return getString(R.string.installed);
        }
        return "";
    }
}
