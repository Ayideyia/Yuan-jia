package tv.yuanjia;

import android.view.View;

public class HomeActivity extends StoreActivity {
    private boolean entered;
    private final Catalog.Opener opener = new Catalog.Opener() {
        @Override
        public void open(Catalog.AppEntry app) {
            Pages.openDetail(HomeActivity.this, Catalog.HOME, app);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        if (entered) {
            showAgain();
        }
        entered = true;
    }

    @Override
    String navSection() {
        return Catalog.HOME;
    }

    @Override
    View showPage() {
        return HomePage.show(this, content, catalog, new Runnable() {
            @Override
            public void run() {
                Pages.open(HomeActivity.this, Catalog.ALL);
            }
        }, opener);
    }
}
