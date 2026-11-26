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
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Set<String> seenUdns = Collections.synchronizedSet(new HashSet<>());

    private volatile boolean running;
    private volatile DatagramSocket socket;

    public SsdpDiscovery(Context context) {
        this.context = context.getApplicationContext();
    }

    public synchronized void start(Listener listener) {
        if (running) {
            return;
        }
        running = true;
        seenUdns.clear();
        executor.execute(() -> discoverBlocking(listener));
    }

    public synchronized void stop() {
        running = false;
        DatagramSocket current = socket;
        if (current != null) {
            current.close();
        }
    }

    public boolean isRunning() {
        return running;
    }

    private void discoverBlocking(Listener listener) {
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

            while (running && System.currentTimeMillis() < deadline) {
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
                if (location == null) {
                    continue;
                }

                DlnaDevice device = fetchDevice(httpClient, location);
                if (device != null && seenUdns.add(device.udn)) {
                    Log.i(TAG, "Found DLNA renderer: " + device.getDisplayName() + " @ " + device.location);
                    mainHandler.post(() -> listener.onDeviceFound(device));
                }
            }
        } catch (SocketException e) {
            if (running) {
                Log.w(TAG, "SSDP socket error", e);
            }
        } catch (Exception e) {
            if (running) {
                Log.w(TAG, "SSDP discovery failed", e);
            }
        } finally {
            running = false;
            socket = null;
            if (datagramSocket != null) {
                datagramSocket.close();
            }
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
            Log.d(TAG, "SSDP discovery finished");
            mainHandler.post(listener::onFinished);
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
