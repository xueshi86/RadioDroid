package net.programmierecke.radiodroid2.players.selector;


import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.LiveData;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.dlna.DlnaDevice;
import net.programmierecke.radiodroid2.dlna.DlnaManager;
import net.programmierecke.radiodroid2.players.mpd.MPDClient;
import net.programmierecke.radiodroid2.players.mpd.MPDServerData;
import net.programmierecke.radiodroid2.players.mpd.MPDServersRepository;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.util.List;

import static net.programmierecke.radiodroid2.Utils.parseIntWithDefault;
import net.programmierecke.radiodroid2.utils.CompatUtils;

public class PlayerSelectorDialog extends BottomSheetDialogFragment {

    public static final String FRAGMENT_TAG = "mpd_servers_dialog_fragment";

    private static final String ARG_STATION_TO_PLAY = "arg_station_to_play";

    private MPDClient mpdClient;
    private DlnaManager dlnaManager;
    private DataRadioStation stationToPlay;

    private final DlnaManager.Listener dlnaListener = new DlnaManager.Listener() {        @Override
        public void onDevicesChanged(List<DlnaDevice> devices) {
            if (playerSelectorAdapter != null) {
                playerSelectorAdapter.setDlnaDevices(devices);
            }
        }

        @Override
        public void onDiscoveryFinished() {
            refreshRemoteDevices();
            // 设备列表可能仍为空，需要把占位提示从“搜索中”切换为“未找到”
            if (playerSelectorAdapter != null) {
                playerSelectorAdapter.refreshDlnaSection();
            }
        }

        @Override
        public void onPlaybackStateChanged() {
            if (playerSelectorAdapter != null) {
                playerSelectorAdapter.notifyDataSetChanged();
            }
        }
    };

    private BroadcastReceiver updateUIReceiver;

    private RecyclerView recyclerViewServers;
    private PlayerSelectorAdapter playerSelectorAdapter;

    private MPDServersRepository serversRepository;

    private Button btnEnableMPD;
    private Button btnAddMPDServer;

    /**
     * setRetainInstance 已移除：MPDClient 从 Application 单例获取，点播电台经
     * arguments（Parcelable）传递，配置更改后由系统用无参构造重建并取回数据。
     */
    public PlayerSelectorDialog() {
    }

    public static PlayerSelectorDialog newInstance(@Nullable DataRadioStation stationToPlay) {
        PlayerSelectorDialog dialog = new PlayerSelectorDialog();
        Bundle args = new Bundle();
        if (stationToPlay != null) {
            args.putParcelable(ARG_STATION_TO_PLAY, stationToPlay);
        }
        dialog.setArguments(args);
        return dialog;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setStyle(STYLE_NORMAL, Utils.getBottomSheetDialogThemeResId(requireContext()));
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.dialog_mpd_servers, container, false);

        RadioDroidApp radioDroidApp = (RadioDroidApp) requireActivity().getApplication();
        mpdClient = radioDroidApp.getMpdClient();
        dlnaManager = radioDroidApp.getDlnaManager();
        stationToPlay = getArguments() != null ? CompatUtils.getParcelable(getArguments(), ARG_STATION_TO_PLAY, DataRadioStation.class) : null;
        if (stationToPlay == null) {
            stationToPlay = PlayerServiceUtil.getCurrentStation();
        }
        serversRepository = mpdClient.getMpdServersRepository();

        recyclerViewServers = view.findViewById(R.id.recyclerViewMPDServers);
        LinearLayoutManager llm = new LinearLayoutManager(getContext(), RecyclerView.VERTICAL, false);
        recyclerViewServers.setLayoutManager(llm);

        android.widget.TextView stationNameView = view.findViewById(R.id.textViewPlayerSelectorStation);
        if (stationToPlay != null && stationToPlay.Name != null && !stationToPlay.Name.isEmpty()) {
            stationNameView.setText(stationToPlay.Name);
            stationNameView.setVisibility(View.VISIBLE);
        } else {
            stationNameView.setVisibility(View.GONE);
        }

        playerSelectorAdapter = new PlayerSelectorAdapter(requireContext(), stationToPlay);
        playerSelectorAdapter.setActionListener(new PlayerSelectorAdapter.ActionListener() {
            @Override
            public void editServer(@NonNull MPDServerData mpdServerData) {
                editOrAddServer(new MPDServerData(mpdServerData));
            }

            @Override
            public void removeServer(@NonNull MPDServerData mpdServerData) {
                serversRepository.removeServer(mpdServerData);
            }
        });
        recyclerViewServers.setAdapter(playerSelectorAdapter);
        refreshRemoteDevices();

        btnEnableMPD = view.findViewById(R.id.btnEnableMPD);
        btnAddMPDServer = view.findViewById(R.id.btnAddMPDServer);

        btnEnableMPD.setOnClickListener(view12 -> {
            boolean mpdEnabled = !mpdClient.isMpdEnabled();

            mpdClient.setMPDEnabled(mpdEnabled);

            if (mpdEnabled) {
                mpdClient.enableAutoUpdate();
            } else {
                mpdClient.disableAutoUpdate();
            }

            updateEnableMpdButton();
        });

        btnAddMPDServer.setOnClickListener(view1 -> editOrAddServer(null));


        LiveData<List<MPDServerData>> servers = serversRepository.getAllServers();
        servers.observe(this, mpdServers -> playerSelectorAdapter.setEntries(mpdServers));

        updateUIReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (PlayerService.PLAYER_SERVICE_STATE_CHANGE.equals(intent.getAction())) {
                    playerSelectorAdapter.notifyRadioDroidPlaybackStateChanged();
                }
            }
        };

        return view;
    }


    @Override
    public void onResume() {
        super.onResume();

        if (mpdClient.isMpdEnabled()) {
            mpdClient.enableAutoUpdate();
        }

        IntentFilter filter = new IntentFilter();
        filter.addAction(PlayerService.PLAYER_SERVICE_STATE_CHANGE);
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(updateUIReceiver, filter);

        dlnaManager.addListener(dlnaListener);
        dlnaManager.beginDiscovery();
        refreshRemoteDevices();
        if (playerSelectorAdapter != null) {
            // 开始发现后把占位提示切到“搜索中”
            playerSelectorAdapter.refreshDlnaSection();
        }

        ((RadioDroidApp) requireActivity().getApplication()).getCastHandler().startCastDiscovery();
        castRefreshHandler.postDelayed(castRefreshRunnable, 2000);

        updateEnableMpdButton();
    }

    @Override
    public void onPause() {
        super.onPause();

        mpdClient.disableAutoUpdate();
        LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(updateUIReceiver);

        dlnaManager.removeListener(dlnaListener);
        dlnaManager.endDiscovery();

        ((RadioDroidApp) requireActivity().getApplication()).getCastHandler().stopCastDiscovery();
        castRefreshHandler.removeCallbacks(castRefreshRunnable);
    }

    private void refreshRemoteDevices() {
        if (playerSelectorAdapter == null) {
            return;
        }
        RadioDroidApp app = (RadioDroidApp) requireActivity().getApplication();
        playerSelectorAdapter.setDlnaDevices(dlnaManager.getDevices());
        playerSelectorAdapter.setCastRoutes(app.getCastHandler().getAvailableCastRoutes());
    }

    private final Handler castRefreshHandler = new Handler(Looper.getMainLooper());
    private final Runnable castRefreshRunnable = new Runnable() {
        @Override
        public void run() {
            refreshRemoteDevices();
            castRefreshHandler.postDelayed(this, 2000);
        }
    };

    private void updateEnableMpdButton() {
        if (mpdClient.isMpdEnabled()) {
            btnEnableMPD.setText(R.string.action_disable_mpd);
        } else {
            btnEnableMPD.setText(R.string.action_enable_mpd);
        }

        if (playerSelectorAdapter != null) {
            playerSelectorAdapter.refreshSections();
        }
    }

    private void editOrAddServer(final @Nullable MPDServerData server) {
        LayoutInflater inflater = getLayoutInflater();
        View server_view = inflater.inflate(R.layout.layout_server_alert, null);
        final EditText editName = server_view.findViewById(R.id.mpd_server_name);
        final EditText editHostnameH = server_view.findViewById(R.id.mpd_server_hostname);
        final EditText editPassword = server_view.findViewById(R.id.mpd_server_password);
        final EditText editPort = server_view.findViewById(R.id.mpd_server_port);

        if (server != null) {
            editName.setText(server.name);
            editHostnameH.setText(server.hostname);
            editPort.setText(String.valueOf(server.port));
        }

        final AlertDialog dialog = new AlertDialog.Builder(requireContext(), net.programmierecke.radiodroid2.Utils.getAlertDialogThemeResId(requireContext()))
                .setView(server_view)
                .setPositiveButton(R.string.alert_select_mpd_server_save, null)
                .setNeutralButton(R.string.alert_select_mpd_server_remove, null)
                .setTitle(R.string.alert_add_or_edit_mpd_server).create();


        dialog.setOnShowListener(dialogInterface -> {
            Button btnPositive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            Button btnRemove = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);

            btnPositive.setOnClickListener(v -> {
                String serverName = editName.getText().toString().trim();
                String hostname = editHostnameH.getText().toString().trim();
                String password = editPassword.getText().toString().trim();
                int port = parseIntWithDefault(editPort.getText().toString().trim(), 0);

                if (serverName.isEmpty() || hostname.isEmpty() || port == 0) {
                    return;
                }

                if (server != null) {
                    server.name = serverName;
                    server.hostname = hostname;
                    server.port = port;
                    server.password = password;

                    serversRepository.updatePersistentData(server);
                } else {
                    MPDServerData server1 = new MPDServerData(serverName, hostname, port, password);
                    serversRepository.addServer(server1);
                }

                mpdClient.launchQuickCheck();

                dialog.cancel();
            });

            btnRemove.setOnClickListener(v -> {
                if (server != null) {
                    serversRepository.removeServer(server);
                    mpdClient.launchQuickCheck();
                }

                dialog.cancel();
            });
        });

        editName.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus)
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        });
        editName.requestFocus();
        dialog.show();
    }
}
