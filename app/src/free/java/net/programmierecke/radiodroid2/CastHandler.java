package net.programmierecke.radiodroid2;

import android.content.Context;
import android.view.Menu;
import android.view.MenuItem;

import net.programmierecke.radiodroid2.cast.CastAwareActivity;
import net.programmierecke.radiodroid2.cast.CastRoute;

import java.util.Collections;
import java.util.List;

public class CastHandler {

    public boolean isReal() {
        return false;
    }

    public boolean isCastAvailable() {
        return false;
    }

    public void setActivity(CastAwareActivity activity) {

    }

    public void onCreate(ActivityMain activity) {

    }

    public void onPause() {

    }

    public void onResume() {

    }

    public MenuItem getRouteItem(Context context, Menu menu) {
        return null;
    }

    public boolean isCastSessionAvailable() {
        return false;
    }

    public void playRemote(String title, String url, String iconurl) {

    }

    public List<CastRoute> getAvailableCastRoutes() {
        return Collections.emptyList();
    }

    public void startCastDiscovery() {

    }

    public void stopCastDiscovery() {

    }

    public boolean playOnRoute(String routeId, String title, String url, String iconUrl) {
        return false;
    }

    public void stopCasting() {

    }
}
