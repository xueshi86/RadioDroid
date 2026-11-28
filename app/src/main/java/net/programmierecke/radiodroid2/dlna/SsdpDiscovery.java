package net.programmierecke.radiodroid2.dlna;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 精简 SSDP 发现：只搜索 MediaRenderer，并抓取设备描述。
 */
public class SsdpDiscovery {
    private static final String TAG = "SsdpDiscovery";

    private static final String M_SEARCH =
            "M-SEARCH * HTTP/1.1\r\n"
                    + "HOST: 239.255.255.250:1900\r\n"
                    + "MAN: \"ssdp:discover\"\r\n"
                    + "MX: 2\r\n"
                    + "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n"
                    + "USER-AGENT: Android/RadioDroid UPnP/1.1\r\n"
                    + "\r\n";

    public interface Listener {
        void onDeviceFound(DlnaDevice device);

        void onFinished();
    }

    private final Context context;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    /** 并行的设备描述抓取：串行抓取时一台响应慢的设备会吃掉整个 4 秒发现窗口。 */
    private final ExecutorService fetchExecutor = Executors.newFixedThreadPool(4);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Set<String> seenUdns = Collections.synchronizedSet(new HashSet<>());
    private final Set<String> seenLocations = Collections.synchronizedSet(new HashSet<>());

    private volatile boolean running;
    private volatile DatagramSocket socket;
    /** 每次扫描的代号：重启扫描后旧线程不能覆盖新状态，也不能再回调结果。 */
    private volatile int runId;
    @Nullable
    private Listener currentListener;

    public SsdpDiscovery(Context context) {
        this.context = context.getApplicationContext();
    }

    public synchronized void start(Listener listener) {
        this.currentListener = listener;
        if (running) {
            return;
        }
        startRun(listener);
    }

    /** 重新扫描：用于面板打开期间的周期发现，让后上线的设备也能出现。 */
    public synchronized void restart() {
        Listener listener = currentListener;
        if (listener == null) {
            return;
        }
        stop();
        startRun(listener);
    }

    private void startRun(Listener listener) {
        running = true;
        final int myRun = ++runId;
        seenUdns.clear();
        seenLocations.clear();
        final AtomicInteger pendingFetches = new AtomicInteger();
        executor.execute(() -> discoverBlocking(myRun, listener, pendingFetches));
    }

    public synchronized void stop() {
        running = false;
        runId++;
        DatagramSocket current = socket;
        socket = null;
        if (current != null) {
            current.close();
        }
    }

    public boolean isRunning() {
        return running;
    }

    private void discoverBlocking(int myRun, Listener listener, AtomicInteger pendingFetches) {
        WifiManager wifiManager = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock multicastLock = null;
        DatagramSocket datagramSocket = null;
        try {
            if (wifiManager != null) {
                multicastLock = wifiManager.createMulticastLock("radiodroid-dlna");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }

            Network wifiNetwork = findWifiNetwork();
            OkHttpClient httpClient = buildHttpClient(wifiNetwork);

            datagramSocket = new DatagramSocket();
            socket = datagramSocket;
            if (wifiNetwork != null) {
                try {
                    wifiNetwork.bindSocket(datagramSocket);
                } catch (IOException e) {
                    Log.w(TAG, "Unable to bind SSDP socket to Wi-Fi", e);
                }
            }
            datagramSocket.setSoTimeout(300);

            byte[] request = M_SEARCH.getBytes(StandardCharsets.UTF_8);
            InetAddress group = InetAddress.getByName("239.255.255.250");
            byte[] buffer = new byte[8192];

            long deadline = System.currentTimeMillis() + 4000;
            long nextSend = 0;
            int sent = 0;

            while (running && runId == myRun && System.currentTimeMillis() < deadline) {
                long now = System.currentTimeMillis();
                if (sent < 3 && now >= nextSend) {
                    datagramSocket.send(new DatagramPacket(request, request.length, group, 1900));
                    sent++;
                    nextSend = now + 300;
                }

                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    datagramSocket.receive(packet);
                } catch (SocketTimeoutException e) {
                    continue;
                }

                String response = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                String location = headerValue(response, "location");
                if (location == null || !seenLocations.add(location)) {
                    continue;
                }

                // 设备描述并行抓取，避免一台响应慢的设备拖住整个发现窗口
                final OkHttpClient client = httpClient;
                pendingFetches.incrementAndGet();
                fetchExecutor.execute(() -> {
                    try {
                        if (!running || runId != myRun) {
                            return;
                        }
                        DlnaDevice device = fetchDevice(client, location);
                        if (device != null && running && runId == myRun && seenUdns.add(device.udn)) {
                            Log.i(TAG, "Found DLNA renderer: " + device.getDisplayName() + " @ " + device.location);
                            mainHandler.post(() -> {
                                if (running && runId == myRun) {
                                    listener.onDeviceFound(device);
                                }
                            });
                        }
                    } finally {
                        pendingFetches.decrementAndGet();
                    }
                });
            }

            // 给本轮尚未完成的设备描述抓取一点时间，避免 onFinished 先于设备回调
            long fetchDeadline = System.currentTimeMillis() + 1500;
            while (pendingFetches.get() > 0 && runId == myRun
                    && System.currentTimeMillis() < fetchDeadline) {
                Thread.sleep(50);
            }
        } catch (SocketException e) {
            if (running && runId == myRun) {
                Log.w(TAG, "SSDP socket error", e);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            if (running && runId == myRun) {
                Log.w(TAG, "SSDP discovery failed", e);
            }
        } finally {
            if (runId == myRun) {
                running = false;
                socket = null;
            }
            if (datagramSocket != null) {
                datagramSocket.close();
            }
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
            Log.d(TAG, "SSDP discovery finished");
            // 被 restart() 取代的旧扫描不再回调，避免面板收到过期的“发现结束”
            if (runId == myRun) {
                mainHandler.post(listener::onFinished);
            }
        }
    }

    @Nullable
    private DlnaDevice fetchDevice(OkHttpClient client, String location) {
        try {
            Request request = new Request.Builder().url(location).build();
            Response response = client.newCall(request).execute();
            try {
                if (!response.isSuccessful() || response.body() == null) {
                    return null;
                }
                String xml = response.body().string();
                return DlnaXml.parseDeviceDescription(location, xml);
            } finally {
                response.close();
            }
        } catch (Exception e) {
            Log.d(TAG, "Unable to read device description: " + location);
            return null;
        }
    }

    private OkHttpClient buildHttpClient(@Nullable Network wifiNetwork) {
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS);
        if (wifiNetwork != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            builder.socketFactory(wifiNetwork.getSocketFactory());
        }
        return builder.build();
    }

    @Nullable
    private Network findWifiNetwork() {
        ConnectivityManager connectivityManager =
                (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivityManager == null) {
            return null;
        }
        for (Network network : connectivityManager.getAllNetworks()) {
            NetworkCapabilities capabilities = connectivityManager.getNetworkCapabilities(network);
            if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return network;
            }
        }
        return null;
    }

    @Nullable
    private static String headerValue(String response, String headerName) {
        String[] lines = response.split("\r\n");
        for (String line : lines) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            if (line.substring(0, colon).trim().equalsIgnoreCase(headerName)) {
                return line.substring(colon + 1).trim();
            }
        }
        return null;
    }
}
