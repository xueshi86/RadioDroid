package net.programmierecke.radiodroid2.ui;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaPlayer;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.os.Build;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.PreferenceManager;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.switchmaterial.SwitchMaterial;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.util.List;

public class EqualizerActivity extends AppCompatActivity {

    public static final String EXTRA_STATION_UUID = "station_uuid";
    public static final String EXTRA_STATION_NAME = "station_name";

    private static final String PREF_EQ_ENABLED = "equalizer_enabled";
    private static final String PREF_EQ_PRESET = "equalizer_preset";
    private static final String PREF_BASS_BOOST_ENABLED = "bass_boost_enabled";
    private static final String PREF_BASS_BOOST_STRENGTH = "bass_boost_strength";
    private static final String PREF_BAND_LEVELS = "equalizer_band_levels";

    private static final String STATION_PREF_PREFIX = "station_eq_";

    // 收藏模式的独立配置键：与全局配置互不干扰，仅通过「批量写入收藏电台逐台配置」生效
    // （个性配置 > 全局配置），不参与播放端配置选择（Issue #58 用户澄清后的需求）
    private static final String PREF_FAV_EQ_ENABLED = "eq_favorites_enabled";
    private static final String PREF_FAV_EQ_PRESET = "eq_favorites_preset";
    private static final String PREF_FAV_BAND_LEVELS = "eq_favorites_band_levels";
    private static final String PREF_FAV_BASS_BOOST_ENABLED = "eq_favorites_bass_boost_enabled";
    private static final String PREF_FAV_BASS_BOOST_STRENGTH = "eq_favorites_bass_boost_strength";

    // 生效范围（仅全局打开均衡器页时可选；逐台打开时无此选择）
    private static final int TARGET_GLOBAL = 0;
    private static final int TARGET_FAVORITES = 1;

    private static final String PREF_CACHE_NUM_BANDS = "eq_cache_num_bands";
    private static final String PREF_CACHE_CENTER_FREQS = "eq_cache_center_freqs";
    private static final String PREF_CACHE_MIN_LEVEL = "eq_cache_min_level";
    private static final String PREF_CACHE_MAX_LEVEL = "eq_cache_max_level";
    private static final String PREF_CACHE_NUM_PRESETS = "eq_cache_num_presets";
    private static final String PREF_CACHE_PRESET_NAMES = "eq_cache_preset_names";
    private static final String PREF_CACHE_PRESET_BAND_LEVELS = "eq_cache_preset_band_levels";

    private static final int PRESET_VOICE = -2;
    private static final int PRESET_MUSIC = -3;
    private static final int PRESET_CLARITY = -4;
    private static final int PRESET_NIGHT = -5;
    private static final int PRESET_WARM = -6;

    /** 应用内置预设（ID 为负数，与系统预设 ID ≥ 0 区分）。频段值为标准 5 频段的毫贝（milliBels）增益。 */
    private static class CustomPreset {
        final int id;
        final int nameRes;
        final short[] bandLevelsMilliDb;

        CustomPreset(int id, int nameRes, short[] bandLevelsMilliDb) {
            this.id = id;
            this.nameRes = nameRes;
            this.bandLevelsMilliDb = bandLevelsMilliDb;
        }
    }

    // 人声 [-5,-2,+4,+6,+2]：砍低频、抬中频与临场感的语音清晰度经典曲线；
    // 3.6kHz 由 +7 收敛到 +6，避免均衡器无预放大时纯提升挤占动态余量产生削波
    // 音乐 [+5,+2,0,+3.5,+5]：温和 V 形曲线，中频平直更耐听
    // 清晰收音 [-3,+1,+2,+2,-2]：针对低码率流（64~128kbps）的低频浑浊与高频嘶声，砍两端、抬语音临场
    // 夜间收听 [-2,0,+1,0,-2]：深夜曲线，小音量下压两端防轰头刺耳、轻抬中频保清晰
    // 怀旧暖声 [+3,+3,0,-1,-2]：Loudness 响度曲线变体，中低频暖声、柔化齿音
    private static final CustomPreset[] CUSTOM_PRESETS = {
            new CustomPreset(PRESET_VOICE, R.string.equalizer_preset_voice, new short[]{-500, -200, 400, 600, 200}),
            new CustomPreset(PRESET_MUSIC, R.string.equalizer_preset_music, new short[]{500, 200, 0, 350, 500}),
            new CustomPreset(PRESET_CLARITY, R.string.equalizer_preset_clarity, new short[]{-300, 100, 200, 200, -200}),
            new CustomPreset(PRESET_NIGHT, R.string.equalizer_preset_night, new short[]{-200, 0, 100, 0, -200}),
            new CustomPreset(PRESET_WARM, R.string.equalizer_preset_warm, new short[]{300, 300, 0, -100, -200}),
    };

    private static final short DEFAULT_NUM_BANDS = 5;
    private static final int[] DEFAULT_CENTER_FREQS_MILLIHZ = {60000, 230000, 910000, 3600000, 14000000};
    private static final short DEFAULT_MIN_LEVEL = -1500;
    private static final short DEFAULT_MAX_LEVEL = 1500;

    public static final String ACTION_EQ_ACTIVITY_OPENED = "net.programmierecke.radiodroid2.EQ_ACTIVITY_OPENED";
    public static final String ACTION_EQ_ACTIVITY_CLOSED = "net.programmierecke.radiodroid2.EQ_ACTIVITY_CLOSED";

    private Equalizer equalizer;
    private BassBoost bassBoost;
    private int audioSessionId = 0;
    private boolean hasLiveEqualizer = false;

    private short eqNumBands;
    private int[] eqCenterFreqs;
    private short eqMinLevel;
    private short eqMaxLevel;
    private short eqNumSystemPresets;
    private String[] eqSystemPresetNames;
    private short[][] eqSystemPresetBandLevels;

    private SwitchMaterial switchEnabled;
    private SwitchMaterial switchBassBoost;
    private SeekBar seekBarBassBoost;
    private TextView textBassBoostValue;
    private Spinner spinnerPreset;
    private LinearLayout layoutBands;
    private TextView textNotPlaying;
    private TextView textFavoritesHint;
    private LinearLayout layoutEqTarget;
    private Spinner spinnerEqTarget;

    private SharedPreferences prefs;

    private String stationUuid;

    /** 当前生效范围（仅在全局打开、无 stationUuid 时有意义）。 */
    private int eqTarget = TARGET_GLOBAL;

    /** 抑制启用开关监听器（程序化 setChecked 期间避免误触发批量写入）。 */
    private boolean suppressEnabledSwitch = false;

    /**
     * Get the SharedPreferences key for a setting:
     * 逐台模式 → station_eq_&lt;uuid&gt;_*；收藏模式 → eq_favorites_*；全局模式 → 全局键。
     */
    private String key(String baseKey) {
        if (stationUuid != null && !stationUuid.isEmpty()) {
            return STATION_PREF_PREFIX + stationUuid + "_" + baseKey;
        }
        if (eqTarget == TARGET_FAVORITES) {
            return favoritesKey(baseKey);
        }
        return baseKey;
    }

    private static String favoritesKey(String baseKey) {
        switch (baseKey) {
            case PREF_EQ_ENABLED:
                return PREF_FAV_EQ_ENABLED;
            case PREF_EQ_PRESET:
                return PREF_FAV_EQ_PRESET;
            case PREF_BAND_LEVELS:
                return PREF_FAV_BAND_LEVELS;
            case PREF_BASS_BOOST_ENABLED:
                return PREF_FAV_BASS_BOOST_ENABLED;
            case PREF_BASS_BOOST_STRENGTH:
                return PREF_FAV_BASS_BOOST_STRENGTH;
            default:
                return baseKey;
        }
    }

    private boolean isStationContext() {
        return stationUuid != null && !stationUuid.isEmpty();
    }

    private boolean isFavoritesContext() {
        return !isStationContext() && eqTarget == TARGET_FAVORITES;
    }

    /** 收藏模式不触碰实时均衡器对象：改动保存到偏好并批量写入逐台配置，重新播放后生效。 */
    private boolean liveAllowed() {
        return !isFavoritesContext();
    }

    /**
     * Check if a station has custom equalizer settings.
     */
    public static boolean hasStationEqualizer(Context context, String stationUuid) {
        if (stationUuid == null || stationUuid.isEmpty()) return false;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.contains(STATION_PREF_PREFIX + stationUuid + "_" + PREF_EQ_ENABLED);
    }

    /**
     * Get the SharedPreferences key for station equalizer enabled setting.
     */
    public static String getStationEqEnabledKey(String stationUuid) {
        return STATION_PREF_PREFIX + stationUuid + "_" + PREF_EQ_ENABLED;
    }

    /**
     * Get the SharedPreferences key for station equalizer preset setting.
     */
    public static String getStationEqPresetKey(String stationUuid) {
        return STATION_PREF_PREFIX + stationUuid + "_" + PREF_EQ_PRESET;
    }

    /**
     * Get the SharedPreferences key for station band levels setting.
     */
    public static String getStationBandLevelsKey(String stationUuid) {
        return STATION_PREF_PREFIX + stationUuid + "_" + PREF_BAND_LEVELS;
    }

    /**
     * Get the SharedPreferences key for station bass boost enabled setting.
     */
    public static String getStationBassBoostEnabledKey(String stationUuid) {
        return STATION_PREF_PREFIX + stationUuid + "_" + PREF_BASS_BOOST_ENABLED;
    }

    /**
     * Get the SharedPreferences key for station bass boost strength setting.
     */
    public static String getStationBassBoostStrengthKey(String stationUuid) {
        return STATION_PREF_PREFIX + stationUuid + "_" + PREF_BASS_BOOST_STRENGTH;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setTheme(Utils.getThemeResId(this));
        // 预设配色：在 setTheme 之后、setContentView 之前叠加
        Utils.applyThemePreset(this);

        setContentView(R.layout.activity_equalizer);
        // 系统栏颜色显式同步一次：Activity 重建时窗口装饰可能被复用，仅靠主题声明会回落成基础主题色
        Utils.applyThemePresetToSystemBars(this);

        // Read station-specific extras
        stationUuid = getIntent().getStringExtra(EXTRA_STATION_UUID);
        String stationName = getIntent().getStringExtra(EXTRA_STATION_NAME);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        if (stationName != null && !stationName.isEmpty()) {
            toolbar.setTitle(getString(R.string.settings_equalizer) + " - " + stationName);
        } else {
            toolbar.setTitle(R.string.settings_equalizer);
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        prefs = PreferenceManager.getDefaultSharedPreferences(this);

        switchEnabled = findViewById(R.id.switchEqualizerEnabled);
        switchBassBoost = findViewById(R.id.switchBassBoost);
        seekBarBassBoost = findViewById(R.id.seekBarBassBoost);
        textBassBoostValue = findViewById(R.id.textBassBoostValue);
        spinnerPreset = findViewById(R.id.spinnerPreset);
        layoutBands = findViewById(R.id.layoutBands);
        textNotPlaying = findViewById(R.id.textNotPlaying);
        textFavoritesHint = findViewById(R.id.textFavoritesHint);
        layoutEqTarget = findViewById(R.id.layoutEqTarget);
        spinnerEqTarget = findViewById(R.id.spinnerEqTarget);

        audioSessionId = PlayerServiceUtil.getAudioSessionId();

        // 低版本 Android（API < 23，含 5.x）上，在正在播放的 audio session 上
        // new Equalizer + BassBoost 会触发 AudioFlinger 效果链重配置，产生 DSP 层面
        // 的瞬态爆音（setVolume(0) 也无法消除）。因此低版本一律用临时 session 探测
        // 能力（不影响播放），界面调整仅保存到 prefs，下次播放会话生效。
        // Android 6.0+ 的 AudioFlinger 对效果链变更有平滑处理，保持实时 attach。
        if (audioSessionId != 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                equalizer = new Equalizer(0, audioSessionId);
                queryCapabilities(equalizer);
                cacheCapabilities();
                hasLiveEqualizer = true;

                try {
                    bassBoost = new BassBoost(0, audioSessionId);
                } catch (Exception e) {
                    bassBoost = null;
                }
            } catch (Exception e) {
                equalizer = null;
                bassBoost = null;
            }
        }

        if (!hasLiveEqualizer) {
            if (!queryCapabilitiesFromTempSession()) {
                loadCachedCapabilities();
            }
            textNotPlaying.setVisibility(View.VISIBLE);
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                textNotPlaying.setText(R.string.equalizer_unsupported_android5);
            } else {
                textNotPlaying.setText(R.string.equalizer_settings_saved_hint);
            }
        }

        setupUI();

        sendBroadcast(new Intent(ACTION_EQ_ACTIVITY_OPENED));
    }

    private void queryCapabilities(Equalizer eq) {
        eqNumBands = eq.getNumberOfBands();
        eqCenterFreqs = new int[eqNumBands];
        for (short i = 0; i < eqNumBands; i++) {
            eqCenterFreqs[i] = eq.getCenterFreq(i);
        }
        short[] range = eq.getBandLevelRange();
        eqMinLevel = range[0];
        eqMaxLevel = range[1];

        eqNumSystemPresets = 0;
        try {
            eqNumSystemPresets = eq.getNumberOfPresets();
        } catch (Exception ignored) {
        }

        eqSystemPresetNames = new String[eqNumSystemPresets];
        eqSystemPresetBandLevels = new short[eqNumSystemPresets][];
        for (short i = 0; i < eqNumSystemPresets; i++) {
            try {
                eqSystemPresetNames[i] = eq.getPresetName(i);
                eq.usePreset(i);
                eqSystemPresetBandLevels[i] = new short[eqNumBands];
                for (short j = 0; j < eqNumBands; j++) {
                    eqSystemPresetBandLevels[i][j] = eq.getBandLevel(j);
                }
            } catch (Exception e) {
                eqSystemPresetNames[i] = "Preset " + (i + 1);
                eqSystemPresetBandLevels[i] = null;
            }
        }
    }

    private boolean queryCapabilitiesFromTempSession() {
        MediaPlayer tempPlayer = null;
        Equalizer tempEq = null;
        try {
            tempPlayer = new MediaPlayer();
            int tempSessionId = tempPlayer.getAudioSessionId();
            if (tempSessionId != 0) {
                tempEq = new Equalizer(0, tempSessionId);
                queryCapabilities(tempEq);
                cacheCapabilities();
                return true;
            }
        } catch (Exception e) {
            return false;
        } finally {
            if (tempEq != null) {
                try { tempEq.release(); } catch (Exception ignored) {}
            }
            if (tempPlayer != null) {
                try { tempPlayer.release(); } catch (Exception ignored) {}
            }
        }
        return false;
    }

    private void cacheCapabilities() {
        SharedPreferences.Editor editor = prefs.edit();
        editor.putInt(PREF_CACHE_NUM_BANDS, eqNumBands);
        editor.putString(PREF_CACHE_CENTER_FREQS, joinInts(eqCenterFreqs));
        editor.putInt(PREF_CACHE_MIN_LEVEL, eqMinLevel);
        editor.putInt(PREF_CACHE_MAX_LEVEL, eqMaxLevel);
        editor.putInt(PREF_CACHE_NUM_PRESETS, eqNumSystemPresets);
        editor.putString(PREF_CACHE_PRESET_NAMES, joinStrings(eqSystemPresetNames));

        if (eqSystemPresetBandLevels != null && eqSystemPresetBandLevels.length > 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < eqSystemPresetBandLevels.length; i++) {
                if (i > 0) sb.append("|");
                if (eqSystemPresetBandLevels[i] != null) {
                    for (int j = 0; j < eqSystemPresetBandLevels[i].length; j++) {
                        if (j > 0) sb.append(",");
                        sb.append(eqSystemPresetBandLevels[i][j]);
                    }
                }
            }
            editor.putString(PREF_CACHE_PRESET_BAND_LEVELS, sb.toString());
        }

        editor.apply();
    }

    private void loadCachedCapabilities() {
        eqNumBands = (short) prefs.getInt(PREF_CACHE_NUM_BANDS, DEFAULT_NUM_BANDS);

        String freqsStr = prefs.getString(PREF_CACHE_CENTER_FREQS, null);
        eqCenterFreqs = new int[eqNumBands];
        if (freqsStr != null) {
            String[] parts = freqsStr.split(",");
            for (int i = 0; i < eqNumBands && i < parts.length; i++) {
                try {
                    eqCenterFreqs[i] = Integer.parseInt(parts[i]);
                } catch (Exception e) {
                    eqCenterFreqs[i] = getDefaultCenterFreq(i);
                }
            }
        } else {
            for (int i = 0; i < eqNumBands; i++) {
                eqCenterFreqs[i] = getDefaultCenterFreq(i);
            }
        }

        eqMinLevel = (short) prefs.getInt(PREF_CACHE_MIN_LEVEL, DEFAULT_MIN_LEVEL);
        eqMaxLevel = (short) prefs.getInt(PREF_CACHE_MAX_LEVEL, DEFAULT_MAX_LEVEL);
        eqNumSystemPresets = (short) prefs.getInt(PREF_CACHE_NUM_PRESETS, 0);

        String namesStr = prefs.getString(PREF_CACHE_PRESET_NAMES, null);
        if (namesStr != null && !namesStr.isEmpty()) {
            eqSystemPresetNames = namesStr.split("\\|");
            if (eqSystemPresetNames.length > eqNumSystemPresets) {
                eqNumSystemPresets = (short) eqSystemPresetNames.length;
            }
        } else {
            eqSystemPresetNames = new String[0];
            eqNumSystemPresets = 0;
        }

        String bandLevelsStr = prefs.getString(PREF_CACHE_PRESET_BAND_LEVELS, null);
        eqSystemPresetBandLevels = new short[eqNumSystemPresets][];
        if (bandLevelsStr != null && !bandLevelsStr.isEmpty()) {
            String[] presetStrs = bandLevelsStr.split("\\|");
            for (int i = 0; i < eqNumSystemPresets && i < presetStrs.length; i++) {
                if (presetStrs[i].isEmpty()) continue;
                String[] levelStrs = presetStrs[i].split(",");
                eqSystemPresetBandLevels[i] = new short[eqNumBands];
                for (int j = 0; j < eqNumBands && j < levelStrs.length; j++) {
                    try {
                        eqSystemPresetBandLevels[i][j] = Short.parseShort(levelStrs[j]);
                    } catch (Exception e) {
                        eqSystemPresetBandLevels[i][j] = 0;
                    }
                }
            }
        }
    }

    private int getDefaultCenterFreq(int bandIndex) {
        if (bandIndex < DEFAULT_CENTER_FREQS_MILLIHZ.length) {
            return DEFAULT_CENTER_FREQS_MILLIHZ[bandIndex];
        }
        return DEFAULT_CENTER_FREQS_MILLIHZ[DEFAULT_CENTER_FREQS_MILLIHZ.length - 1];
    }

    private String joinInts(int[] values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(values[i]);
        }
        return sb.toString();
    }

    private String joinStrings(String[] values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) sb.append("|");
            sb.append(values[i] != null ? values[i] : "");
        }
        return sb.toString();
    }

    private void setupUI() {
        setupTargetSpinner();

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            switchEnabled.setEnabled(false);
            switchBassBoost.setEnabled(false);
            updateControlsState(false);
            return;
        }

        setupEnabledSwitch();
        setupPresetSpinner();
        setupBandSliders();
        setupBassBoost();
        loadCurrentTargetState();
    }

    /** 生效范围下拉：仅全局打开均衡器页时显示（逐台打开时隐藏）。 */
    private void setupTargetSpinner() {
        if (isStationContext()) {
            layoutEqTarget.setVisibility(View.GONE);
            return;
        }

        final String[] targets = {
                getString(R.string.eq_target_global),
                getString(R.string.eq_target_favorites)
        };
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, targets);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerEqTarget.setAdapter(adapter);
        spinnerEqTarget.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == eqTarget) {
                    return;
                }
                eqTarget = position;
                loadCurrentTargetState();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void setupEnabledSwitch() {
        switchEnabled.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (suppressEnabledSwitch) {
                return;
            }
            prefs.edit().putBoolean(key(PREF_EQ_ENABLED), isChecked).apply();
            if (hasLiveEqualizer && liveAllowed() && equalizer != null) {
                equalizer.setEnabled(isChecked);
                if (bassBoost != null) {
                    bassBoost.setEnabled(isChecked && switchBassBoost.isChecked());
                }
            }
            updateControlsState(isChecked);
            if (isFavoritesContext()) {
                if (isChecked) {
                    batchApplyFavoritesConfig();
                } else {
                    batchRemoveFavoritesConfig();
                }
            }
        });
    }

    /**
     * 按当前生效范围刷新界面取值与控件可用状态。
     * 收藏模式开关显示实际状态：收藏电台中存在逐台个性配置即视为开启。
     */
    private void loadCurrentTargetState() {
        if (isFavoritesContext()) {
            boolean actual = anyFavoriteStationHasEq();
            if (prefs.getBoolean(key(PREF_EQ_ENABLED), false) != actual) {
                prefs.edit().putBoolean(key(PREF_EQ_ENABLED), actual).apply();
            }
        }

        final boolean wasEnabled = prefs.getBoolean(key(PREF_EQ_ENABLED), false);
        suppressEnabledSwitch = true;
        switchEnabled.setChecked(wasEnabled);
        suppressEnabledSwitch = false;

        if (liveAllowed() && hasLiveEqualizer && equalizer != null) {
            equalizer.setEnabled(wasEnabled);
        }

        switchBassBoost.setChecked(prefs.getBoolean(key(PREF_BASS_BOOST_ENABLED), false));
        final int strength = prefs.getInt(key(PREF_BASS_BOOST_STRENGTH), 0);
        seekBarBassBoost.setProgress(strength);
        textBassBoostValue.setText(String.valueOf(strength / 10));

        if (liveAllowed() && hasLiveEqualizer && bassBoost != null) {
            bassBoost.setEnabled(wasEnabled && switchBassBoost.isChecked());
            if (strength > 0 && switchBassBoost.isChecked()) {
                try {
                    bassBoost.setStrength((short) strength);
                } catch (Exception ignored) {
                }
            }
        }

        if (liveAllowed() && hasLiveEqualizer && equalizer != null) {
            restoreBandLevels();
        }
        // 滑杆显示当前上下文保存的频段值（收藏模式不读实时均衡器）
        applyLevelsToSliders(getInitialBandLevels());

        // 边界情况说明仅收藏模式显示
        textFavoritesHint.setVisibility(isFavoritesContext() ? View.VISIBLE : View.GONE);

        // 预设下拉同步到当前配置（值未变化时 setSelection 不触发回调，无副作用）
        final int savedPreset = prefs.getInt(key(PREF_EQ_PRESET), -1);
        final int targetPos = presetToPosition(savedPreset);
        if (spinnerPreset.getSelectedItemPosition() != targetPos) {
            spinnerPreset.setSelection(targetPos);
        }
        updateControlsState(wasEnabled);
    }

    private static CustomPreset findCustomPreset(int presetId) {
        for (CustomPreset preset : CUSTOM_PRESETS) {
            if (preset.id == presetId) {
                return preset;
            }
        }
        return null;
    }

    private boolean isValidPresetId(int presetId) {
        return (presetId >= 0 && presetId < eqNumSystemPresets) || findCustomPreset(presetId) != null;
    }

    private int presetToPosition(int savedPreset) {
        if (savedPreset >= 0 && savedPreset < eqNumSystemPresets) {
            return savedPreset + 1;
        }
        for (int i = 0; i < CUSTOM_PRESETS.length; i++) {
            if (CUSTOM_PRESETS[i].id == savedPreset) {
                return eqNumSystemPresets + 1 + i;
            }
        }
        return 0;
    }

    private void setupPresetSpinner() {
        String[] presetNames = new String[eqNumSystemPresets + 1 + CUSTOM_PRESETS.length];
        presetNames[0] = getString(R.string.equalizer_custom);
        for (int i = 0; i < eqNumSystemPresets; i++) {
            presetNames[i + 1] = getLocalizedPresetName(eqSystemPresetNames[i], i);
        }
        for (int i = 0; i < CUSTOM_PRESETS.length; i++) {
            presetNames[eqNumSystemPresets + 1 + i] = getString(CUSTOM_PRESETS[i].nameRes);
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                R.layout.spinner_item_eq, presetNames);
        adapter.setDropDownViewResource(R.layout.spinner_dropdown_item_eq);
        spinnerPreset.setAdapter(adapter);

        int savedPreset = prefs.getInt(key(PREF_EQ_PRESET), -1);
        if (savedPreset != -1 && !isValidPresetId(savedPreset)) {
            // 无效的预设 ID（旧版本遗留等）重置为自定义
            prefs.edit().putInt(key(PREF_EQ_PRESET), -1).apply();
            savedPreset = -1;
        }
        spinnerPreset.setSelection(presetToPosition(savedPreset));
        if (savedPreset >= 0 && savedPreset < eqNumSystemPresets) {
            if (hasLiveEqualizer && liveAllowed()) {
                try {
                    equalizer.usePreset((short) savedPreset);
                } catch (Exception e) {
                    prefs.edit().putInt(key(PREF_EQ_PRESET), -1).apply();
                    spinnerPreset.setSelection(0);
                }
            }
        } else {
            if (hasLiveEqualizer && liveAllowed()) {
                restoreBandLevels();
            }
        }

        final short finalNumSystemPresets = eqNumSystemPresets;
        spinnerPreset.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == 0) {
                    prefs.edit().putInt(key(PREF_EQ_PRESET), -1).apply();
                    syncFavoritesIfEnabled();
                    return;
                }
                if (position > finalNumSystemPresets) {
                    int index = position - finalNumSystemPresets - 1;
                    if (index < 0 || index >= CUSTOM_PRESETS.length) {
                        return;
                    }
                    CustomPreset preset = CUSTOM_PRESETS[index];
                    prefs.edit().putInt(key(PREF_EQ_PRESET), preset.id).apply();
                    applyCustomPreset(preset);
                    updateBandSliders();
                    saveBandLevels();
                    syncFavoritesIfEnabled();
                    return;
                }
                short presetIndex = (short) (position - 1);
                prefs.edit().putInt(key(PREF_EQ_PRESET), presetIndex).apply();
                if (hasLiveEqualizer && liveAllowed()) {
                    try {
                        equalizer.usePreset(presetIndex);
                        updateBandSliders();
                        saveBandLevels();
                    } catch (Exception e) {
                        prefs.edit().putInt(key(PREF_EQ_PRESET), -1).apply();
                        spinnerPreset.setSelection(0);
                    }
                } else {
                    applyCachedSystemPreset(presetIndex);
                    updateBandSliders();
                    saveBandLevelsFromUI();
                }
                syncFavoritesIfEnabled();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    /** 收藏模式且开关已打开时，把当前收藏配置批量同步到收藏电台逐台配置。 */
    private void syncFavoritesIfEnabled() {
        if (isFavoritesContext() && switchEnabled.isChecked()) {
            batchApplyFavoritesConfig();
        }
    }

    private void applyCachedSystemPreset(int presetIndex) {
        if (presetIndex >= 0 && presetIndex < eqNumSystemPresets
                && eqSystemPresetBandLevels != null
                && eqSystemPresetBandLevels[presetIndex] != null) {
            short[] levels = eqSystemPresetBandLevels[presetIndex];
            for (int i = 0; i < eqNumBands && i < levels.length; i++) {
                View child = layoutBands.getChildAt(i);
                if (child != null) {
                    SeekBar seekBar = child.findViewById(R.id.seekBarBand);
                    TextView textLevel = child.findViewById(R.id.textBandLevel);
                    if (seekBar != null && textLevel != null) {
                        seekBar.setProgress(levels[i] - eqMinLevel);
                        textLevel.setText(formatLevel(levels[i]));
                    }
                }
            }
        }
    }

    private void setupBandSliders() {
        layoutBands.removeAllViews();

        short[] initialLevels = getInitialBandLevels();

        for (short i = 0; i < eqNumBands; i++) {
            View bandView = getLayoutInflater().inflate(R.layout.item_equalizer_band, layoutBands, false);

            TextView textFreq = bandView.findViewById(R.id.textBandFreq);
            TextView textLevel = bandView.findViewById(R.id.textBandLevel);
            SeekBar seekBar = bandView.findViewById(R.id.seekBarBand);

            int centerFreq = eqCenterFreqs[i];
            String freqText;
            if (centerFreq >= 1000000) {
                freqText = String.format("%.1f kHz", centerFreq / 1000000.0);
            } else {
                freqText = String.format("%.0f Hz", centerFreq / 1000.0);
            }
            textFreq.setText(freqText);

            seekBar.setMax(eqMaxLevel - eqMinLevel);
            short level = initialLevels[i];
            seekBar.setProgress(level - eqMinLevel);
            textLevel.setText(formatLevel(level));

            final short bandIndex = i;
            seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser) {
                        short newLevel = (short) (progress + eqMinLevel);
                        if (hasLiveEqualizer && liveAllowed() && equalizer != null) {
                            try {
                                equalizer.setBandLevel(bandIndex, newLevel);
                            } catch (Exception ignored) {
                            }
                        }
                        textLevel.setText(formatLevel(newLevel));
                        spinnerPreset.setSelection(0);
                        prefs.edit().putInt(key(PREF_EQ_PRESET), -1).apply();
                        saveBandLevelsFromUI();
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    // 收藏模式：拖动结束后批量同步一次，避免拖动过程逐帧写入收藏电台
                    syncFavoritesIfEnabled();
                }
            });

            layoutBands.addView(bandView);
        }
    }

    private short[] getInitialBandLevels() {
        int savedPreset = prefs.getInt(key(PREF_EQ_PRESET), -1);

        CustomPreset customPreset = findCustomPreset(savedPreset);
        if (customPreset != null) {
            return computeCustomBandLevels(customPreset);
        } else if (savedPreset >= 0 && savedPreset < eqNumSystemPresets
                && eqSystemPresetBandLevels != null
                && eqSystemPresetBandLevels[savedPreset] != null) {
            short[] levels = new short[eqNumBands];
            short[] cached = eqSystemPresetBandLevels[savedPreset];
            for (int i = 0; i < eqNumBands && i < cached.length; i++) {
                levels[i] = cached[i];
            }
            return levels;
        } else if (liveAllowed() && hasLiveEqualizer && equalizer != null) {
            short[] levels = new short[eqNumBands];
            for (short i = 0; i < eqNumBands; i++) {
                try {
                    levels[i] = equalizer.getBandLevel(i);
                } catch (Exception e) {
                    levels[i] = 0;
                }
            }
            return levels;
        } else {
            return loadSavedBandLevels();
        }
    }

    private short[] computeCustomBandLevels(CustomPreset preset) {
        short[] levels = new short[eqNumBands];
        for (int i = 0; i < eqNumBands; i++) {
            levels[i] = calculateBandLevel(preset, eqCenterFreqs[i], i);
        }
        return levels;
    }

    private short[] loadSavedBandLevels() {
        short[] levels = new short[eqNumBands];
        String levelsStr = prefs.getString(key(PREF_BAND_LEVELS), null);
        if (levelsStr != null) {
            String[] parts = levelsStr.split(",");
            for (int i = 0; i < eqNumBands && i < parts.length; i++) {
                try {
                    levels[i] = Short.parseShort(parts[i]);
                } catch (Exception e) {
                    levels[i] = 0;
                }
            }
        }
        return levels;
    }

    private void applyCustomPreset(CustomPreset preset) {
        short[] levels = computeCustomBandLevels(preset);
        if (hasLiveEqualizer && liveAllowed() && equalizer != null) {
            for (short i = 0; i < eqNumBands; i++) {
                try {
                    equalizer.setBandLevel(i, levels[i]);
                } catch (Exception ignored) {
                }
            }
        }
        applyLevelsToSliders(levels);
    }

    /** 标准频段（≤5）按索引直接取预设值；>5 频段设备按中心频率回退映射到最近的频段区间。 */
    private short calculateBandLevel(CustomPreset preset, int centerFreqMilliHz, int bandIndex) {
        if (bandIndex < preset.bandLevelsMilliDb.length) {
            return preset.bandLevelsMilliDb[bandIndex];
        }
        int idx;
        if (centerFreqMilliHz < 200000) {
            idx = 0;
        } else if (centerFreqMilliHz < 500000) {
            idx = 1;
        } else if (centerFreqMilliHz < 2000000) {
            idx = 2;
        } else if (centerFreqMilliHz < 5000000) {
            idx = 3;
        } else {
            idx = 4;
        }
        return preset.bandLevelsMilliDb[Math.min(idx, preset.bandLevelsMilliDb.length - 1)];
    }

    private void applyLevelsToSliders(short[] levels) {
        for (int i = 0; i < eqNumBands && i < levels.length; i++) {
            View child = layoutBands.getChildAt(i);
            if (child != null) {
                SeekBar seekBar = child.findViewById(R.id.seekBarBand);
                TextView textLevel = child.findViewById(R.id.textBandLevel);
                if (seekBar != null && textLevel != null) {
                    seekBar.setProgress(levels[i] - eqMinLevel);
                    textLevel.setText(formatLevel(levels[i]));
                }
            }
        }
    }

    private void restoreBandLevels() {
        if (equalizer == null) return;
        String levelsStr = prefs.getString(key(PREF_BAND_LEVELS), null);
        if (levelsStr == null) return;
        String[] parts = levelsStr.split(",");
        for (short i = 0; i < eqNumBands && i < parts.length; i++) {
            try {
                short level = Short.parseShort(parts[i]);
                equalizer.setBandLevel(i, level);
            } catch (Exception ignored) {
            }
        }
    }

    private void updateBandSliders() {
        for (int i = 0; i < eqNumBands; i++) {
            View child = layoutBands.getChildAt(i);
            if (child != null) {
                SeekBar seekBar = child.findViewById(R.id.seekBarBand);
                TextView textLevel = child.findViewById(R.id.textBandLevel);
                if (seekBar != null && textLevel != null) {
                    short level;
                    if (liveAllowed() && hasLiveEqualizer && equalizer != null) {
                        try {
                            level = equalizer.getBandLevel((short) i);
                        } catch (Exception e) {
                            level = 0;
                        }
                    } else {
                        // 收藏模式/无实时均衡器：保持滑杆当前值（已由预设应用写入）
                        level = (short) (seekBar.getProgress() + eqMinLevel);
                    }
                    seekBar.setProgress(level - eqMinLevel);
                    textLevel.setText(formatLevel(level));
                }
            }
        }
    }

    private void saveBandLevels() {
        if (liveAllowed() && hasLiveEqualizer && equalizer != null) {
            StringBuilder sb = new StringBuilder();
            for (short i = 0; i < eqNumBands; i++) {
                try {
                    if (i > 0) sb.append(",");
                    sb.append(equalizer.getBandLevel(i));
                } catch (Exception ignored) {
                }
            }
            prefs.edit().putString(key(PREF_BAND_LEVELS), sb.toString()).apply();
        } else {
            saveBandLevelsFromUI();
        }
    }

    private void saveBandLevelsFromUI() {
        StringBuilder sb = new StringBuilder();
        int childCount = layoutBands.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = layoutBands.getChildAt(i);
            SeekBar seekBar = child.findViewById(R.id.seekBarBand);
            if (seekBar != null) {
                if (i > 0) sb.append(",");
                short level = (short) (seekBar.getProgress() + eqMinLevel);
                sb.append(level);
            }
        }
        prefs.edit().putString(key(PREF_BAND_LEVELS), sb.toString()).apply();
    }

    private void setupBassBoost() {
        boolean wasBassBoostEnabled = prefs.getBoolean(key(PREF_BASS_BOOST_ENABLED), false);
        int savedStrength = prefs.getInt(key(PREF_BASS_BOOST_STRENGTH), 0);

        suppressEnabledSwitch = true;
        switchBassBoost.setChecked(wasBassBoostEnabled);
        suppressEnabledSwitch = false;

        if (liveAllowed() && hasLiveEqualizer && bassBoost != null) {
            bassBoost.setEnabled(wasBassBoostEnabled && switchEnabled.isChecked());
            if (savedStrength > 0 && wasBassBoostEnabled) {
                try {
                    bassBoost.setStrength((short) savedStrength);
                } catch (Exception ignored) {
                }
            }
        }

        seekBarBassBoost.setProgress(savedStrength);
        textBassBoostValue.setText(String.valueOf(savedStrength / 10));

        switchBassBoost.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(key(PREF_BASS_BOOST_ENABLED), isChecked).apply();
            if (liveAllowed() && hasLiveEqualizer && bassBoost != null) {
                bassBoost.setEnabled(isChecked && switchEnabled.isChecked());
            }
            seekBarBassBoost.setEnabled(isChecked && switchEnabled.isChecked());
            syncFavoritesIfEnabled();
        });

        seekBarBassBoost.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    if (liveAllowed() && hasLiveEqualizer && bassBoost != null) {
                        try {
                            bassBoost.setStrength((short) progress);
                        } catch (Exception ignored) {
                        }
                    }
                    textBassBoostValue.setText(String.valueOf(progress / 10));
                    prefs.edit().putInt(key(PREF_BASS_BOOST_STRENGTH), progress).apply();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                // 收藏模式：拖动结束后批量同步一次，避免拖动过程逐帧写入收藏电台
                syncFavoritesIfEnabled();
            }
        });
    }

    private void updateControlsState(boolean enabled) {
        spinnerPreset.setEnabled(enabled);
        int childCount = layoutBands.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = layoutBands.getChildAt(i);
            SeekBar seekBar = child.findViewById(R.id.seekBarBand);
            if (seekBar != null) {
                seekBar.setEnabled(enabled);
            }
        }
        switchBassBoost.setEnabled(enabled);
        seekBarBassBoost.setEnabled(enabled && switchBassBoost.isChecked());
    }

    private String getLocalizedPresetName(String systemName, int index) {
        if (systemName == null || systemName.trim().isEmpty()) {
            return getString(R.string.eq_preset_unknown, index);
        }
        switch (systemName.toLowerCase().replace(" ", "_").replace("-", "_")) {
            case "normal":
                return getString(R.string.eq_preset_normal);
            case "classical":
                return getString(R.string.eq_preset_classical);
            case "dance":
                return getString(R.string.eq_preset_dance);
            case "flat":
                return getString(R.string.eq_preset_flat);
            case "folk":
            case "acoustic":
                return getString(R.string.eq_preset_folk);
            case "heavy_metal":
            case "heavymetal":
            case "metal":
                return getString(R.string.eq_preset_heavy_metal);
            case "hip_hop":
            case "hiphop":
            case "rap":
                return getString(R.string.eq_preset_hip_hop);
            case "jazz":
                return getString(R.string.eq_preset_jazz);
            case "pop":
                return getString(R.string.eq_preset_pop);
            case "rock":
                return getString(R.string.eq_preset_rock);
            case "latin":
                return getString(R.string.eq_preset_latin);
            case "blues":
                return getString(R.string.eq_preset_blues);
            case "electronic":
            case "electronic_music":
            case "edm":
                return getString(R.string.eq_preset_electronic);
            case "r&b":
            case "rnb":
            case "r_and_b":
                return getString(R.string.eq_preset_rnb);
            case "country":
                return getString(R.string.eq_preset_country);
            default:
                return systemName;
        }
    }

    private String formatLevel(short level) {
        float db = level / 100.0f;
        return String.format("%.1f dB", db);
    }

    /** 是否存在任意收藏电台带有逐台个性均衡器配置（收藏模式开关的实际状态）。 */
    private boolean anyFavoriteStationHasEq() {
        List<DataRadioStation> favorites = ((RadioDroidApp) getApplication()).getFavouriteManager().getList();
        if (favorites == null) {
            return false;
        }
        for (DataRadioStation station : favorites) {
            if (station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
                continue;
            }
            if (prefs.contains(STATION_PREF_PREFIX + station.StationUuid + "_" + PREF_EQ_ENABLED)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 收藏模式：把当前收藏配置批量写入收藏列表全部电台的逐台配置。
     * 逐台配置优先于全局配置，故收藏电台即按此配置生效；
     * 与逐台单独设置互为「后操作者生效」——批量写入覆盖已有逐台配置。
     */
    private void batchApplyFavoritesConfig() {
        List<DataRadioStation> favorites = ((RadioDroidApp) getApplication()).getFavouriteManager().getList();
        if (favorites == null || favorites.isEmpty()) {
            Toast.makeText(this, R.string.eq_favorites_none, Toast.LENGTH_SHORT).show();
            // 无收藏电台可写入：回退开关，保持与实际状态一致
            suppressEnabledSwitch = true;
            switchEnabled.setChecked(false);
            suppressEnabledSwitch = false;
            prefs.edit().putBoolean(key(PREF_EQ_ENABLED), false).apply();
            updateControlsState(false);
            return;
        }

        final SharedPreferences.Editor editor = prefs.edit();
        int count = 0;
        for (DataRadioStation station : favorites) {
            if (station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
                continue;
            }
            final String prefix = STATION_PREF_PREFIX + station.StationUuid + "_";
            editor.putBoolean(prefix + PREF_EQ_ENABLED, prefs.getBoolean(key(PREF_EQ_ENABLED), false));
            editor.putInt(prefix + PREF_EQ_PRESET, prefs.getInt(key(PREF_EQ_PRESET), -1));
            editor.putString(prefix + PREF_BAND_LEVELS, prefs.getString(key(PREF_BAND_LEVELS), null));
            editor.putBoolean(prefix + PREF_BASS_BOOST_ENABLED, prefs.getBoolean(key(PREF_BASS_BOOST_ENABLED), false));
            editor.putInt(prefix + PREF_BASS_BOOST_STRENGTH, prefs.getInt(key(PREF_BASS_BOOST_STRENGTH), 0));
            count++;
        }
        // 同步落盘，确保返回播放界面即可按新配置重新播放生效
        editor.commit();
        Toast.makeText(this,
                getString(R.string.eq_favorites_applied, count),
                Toast.LENGTH_SHORT).show();
    }

    /**
     * 收藏模式：批量删除收藏列表全部电台的逐台配置，收藏电台回退使用全局配置。
     */
    private void batchRemoveFavoritesConfig() {
        List<DataRadioStation> favorites = ((RadioDroidApp) getApplication()).getFavouriteManager().getList();
        if (favorites == null || favorites.isEmpty()) {
            Toast.makeText(this, R.string.eq_favorites_none, Toast.LENGTH_SHORT).show();
            return;
        }

        final SharedPreferences.Editor editor = prefs.edit();
        int count = 0;
        for (DataRadioStation station : favorites) {
            if (station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
                continue;
            }
            final String prefix = STATION_PREF_PREFIX + station.StationUuid + "_";
            editor.remove(prefix + PREF_EQ_ENABLED);
            editor.remove(prefix + PREF_EQ_PRESET);
            editor.remove(prefix + PREF_BAND_LEVELS);
            editor.remove(prefix + PREF_BASS_BOOST_ENABLED);
            editor.remove(prefix + PREF_BASS_BOOST_STRENGTH);
            count++;
        }
        editor.commit();
        Toast.makeText(this,
                getString(R.string.eq_favorites_removed, count),
                Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveBandLevels();
        // 收藏模式兜底同步：滑杆调整后未触发拖动结束（如直接退出）时补写收藏电台
        if (isFavoritesContext() && switchEnabled.isChecked()) {
            batchApplyFavoritesConfig();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        saveBandLevels();
        if (equalizer != null) {
            equalizer.release();
            equalizer = null;
        }
        if (bassBoost != null) {
            bassBoost.release();
            bassBoost = null;
        }
        sendBroadcast(new Intent(ACTION_EQ_ACTIVITY_CLOSED));
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
