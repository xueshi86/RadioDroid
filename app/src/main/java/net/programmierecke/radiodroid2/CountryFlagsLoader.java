package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class CountryFlagsLoader {
    private static final CountryFlagsLoader ourInstance = new CountryFlagsLoader();

    // 国旗资源 ID 在应用生命周期内固定，缓存后避免每次 bind 都走 getIdentifier
    private final Map<String, Integer> flagResourceIds = new ConcurrentHashMap<>();

    public static CountryFlagsLoader getInstance() {
        return ourInstance;
    }

    private CountryFlagsLoader() {
    }

    public Drawable getFlag(Context context, String countryCode) {
        if (countryCode != null) {
            Resources resources = context.getResources();
            final String key = countryCode.toLowerCase(Locale.ROOT);
            Integer cachedId = flagResourceIds.get(key);
            final int resourceId;
            if (cachedId != null) {
                resourceId = cachedId;
            } else {
                resourceId = resources.getIdentifier("flag_" + key, "drawable",
                        context.getPackageName());
                flagResourceIds.put(key, resourceId);
            }
            if (resourceId != 0) {
                return androidx.core.content.ContextCompat.getDrawable(context, resourceId);
            }
        }
        return null;
    }
}
