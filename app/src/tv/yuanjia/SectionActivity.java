package tv.yuanjia;

import android.view.View;

import java.util.List;

public class SectionActivity extends StoreActivity {
    private final Catalog.Opener opener = new Catalog.Opener() {
        @Override
        public void open(Catalog.AppEntry app) {
            Pages.openDetail(SectionActivity.this, navSection(), app);
        }
    };

    @Override
    String navSection() {
        String id = getIntent().getStringExtra(Pages.SECTION);
        return id == null ? Catalog.ALL : id;
    }

    @Override
    boolean focusContent() {
        return Catalog.ALL.equals(navSection());
    }

    @Override
    View showPage() {
        String id = navSection();
        List<Catalog.AppEntry> apps = Catalog.ALL.equals(id) ? catalog.allByStars() : catalog.inNav(id);
        return AppListPage.show(this, content, nav.title(id), apps, opener);
    }
}
