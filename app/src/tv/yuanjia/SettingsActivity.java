package tv.yuanjia;

import android.view.View;

public class SettingsActivity extends StoreActivity {
    @Override
    String navSection() {
        return Catalog.SETTINGS;
    }

    @Override
    boolean focusContent() {
        return false;
    }

    @Override
    View showPage() {
        SettingsPage.show(this, content, catalog.apps.size());
        return null;
    }
}
