package net.programmierecke.radiodroid2.dlna;

import android.content.Context;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.RenderersFactory;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.players.exoplayer.IcyDataSource;
import net.programmierecke.radiodroid2.players.exoplayer.RadioDataSourceFactory;
import net.programmierecke.radiodroid2.station.live.ShoutcastInfo;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 本机 DLNA 流中继。
 * <p>
 * 小爱音箱等 DLNA 渲染器只支持 HTTP MP3 / WAV，不支持 HTTPS、AAC+、HLS。
 * 这里在手机上用 ExoPlayer 拉取原始流并解码为 PCM，再以无限长 WAV（audio/wav）通过
 * 本机 HTTP 服务提供给音箱，从而绕开渲染器的协议/编码限制，也避免音箱因 HTTPS 卡死。
 */
@UnstableApi
public class StreamRelayServer {
    private static final String TAG = "StreamRelayServer";

    /** WAV 头里的数据长度与 HTTP Content-Length 使用同一个“无限”值。 */
    private static final long STREAM_LENGTH = 0x7FFFFFFFL;

    /** 等待上游给出音频格式的最长时间。超时后按失败处理，避免音箱一直停在“播放中”。 */
    private static final long FORMAT_TIMEOUT_SECONDS = 15;

    /**
     * 中继失败回调。上游电台无法解码、格式长时间不就绪时会触发，
     * 上层据此回滚 DLNA 播放状态并提示用户。
     */
    public interface Listener {
        void onRelayFailed(@NonNull String message);

        /** 中继解码上游流时解析到的实时曲目信息（播放服务据此刷新投放中的界面）。 */
        default void onStreamLiveInfo(@NonNull StreamLiveInfo liveInfo) {
        }
    }

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;

    @Nullable
    private volatile Listener listener;
    private volatile boolean failureReported;

    private volatile Session session;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    public StreamRelayServer(@NonNull Context context) {
        this.context = context.getApplicationContext();
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
    }

    /**
     * 启动中继并返回音箱可访问的本机 HTTP 地址。
     */
    public synchronized String start(@NonNull String upstreamUrl) throws IOException {
        stopInternal();

        try {
            String localIp = findLocalIpv4();
            if (localIp == null) {
                throw new IOException("No LAN IPv4 address available");
            }

            failureReported = false;
            serverSocket = new ServerSocket(0);
            running = true;
            acquireLocks();

            final String url = "http://" + localIp + ":" + serverSocket.getLocalPort() + "/stream";
            acceptThread = new Thread(() -> acceptLoop(upstreamUrl), "dlna-relay-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();

            Log.i(TAG, "Relay started: " + upstreamUrl + " -> " + url);
            return url;
        } catch (IOException e) {
            stopInternal();
            throw e;
        }
    }

    public synchronized void stop() {
        stopInternal();
    }

    private synchronized void stopInternal() {
        running = false;

        Session current = session;
        session = null;
        if (current != null) {
            current.close();
        }

        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }

        Thread thread = acceptThread;
        acceptThread = null;
        if (thread != null) {
            thread.interrupt();
        }

        releaseLocks();
    }

    public void pause() {
        Session current = session;
        if (current != null) {
            current.postPlayerAction(player -> player.pause());
        }
    }

    public void resume() {
        Session current = session;
        if (current != null) {
            current.postPlayerAction(player -> player.play());
        }
    }

    private void acceptLoop(@NonNull String upstreamUrl) {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                if (!running) {
                    socket.close();
                    break;
                }

                Session newSession = new Session(socket, upstreamUrl);
                Session oldSession = session;
                session = newSession;
                if (oldSession != null) {
                    oldSession.close();
                }

                // 每个连接独立线程处理：音箱重连时不必等旧连接退出，旧连接的处理线程
                // 也会被 oldSession.close() 解除阻塞
                Thread clientThread = new Thread(() -> handleClient(newSession), "dlna-relay-client");
                clientThread.setDaemon(true);
                clientThread.start();
            } catch (IOException e) {
                if (running) {
                    Log.w(TAG, "Accept failed", e);
                }
            }
        }
    }

    private void handleClient(@NonNull Session current) {
        try {
            current.socket.setSoTimeout(10_000);
            // 音频是连续流，禁用 Nagle 并放大发送缓冲，减少网络抖动带来的欠载爆音
            current.socket.setTcpNoDelay(true);
            try {
                current.socket.setSendBufferSize(256 * 1024);
            } catch (Exception e) {
                Log.w(TAG, "Unable to enlarge socket send buffer", e);
            }
            String headers = readHeaders(current.socket.getInputStream());
            if (headers == null) {
                return;
            }
            String firstLine = headers.split("\r\n", 2)[0].toUpperCase();
            if (firstLine.startsWith("HEAD ")) {
                OutputStream out = current.socket.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\n"
                        + "Content-Type: audio/wav\r\n"
                        + "Accept-Ranges: none\r\n"
                        + "Connection: close\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }

            current.socket.setSoTimeout(0);
            current.startPlayback();

            boolean gotFormat = current.formatLatch.await(FORMAT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!gotFormat || current.failure != null || !current.hasValidFormat()) {
                String reason = current.failure != null ? current.failure
                        : (gotFormat ? "unsupported audio format" : "timed out waiting for audio format");
                failSession(current, reason);
                return;
            }

            // 先攒约 2 秒音频再开始响应：音箱侧因此有缓冲余量，WiFi 抖动时不容易欠载爆音
            waitForInitialCushion(current);

            OutputStream out = new BufferedOutputStream(current.socket.getOutputStream(), 32 * 1024);
            String response = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: audio/wav\r\n"
                    + "Content-Length: " + STREAM_LENGTH + "\r\n"
                    + "Accept-Ranges: none\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(response.getBytes(StandardCharsets.US_ASCII));
            out.write(createWavHeader(current.sampleRate, current.channelCount));
            out.flush();

            byte[] buffer = new byte[16 * 1024];
            int read;
            int byteRate = current.sampleRate * current.channelCount * 2;
            long startTime = SystemClock.elapsedRealtime();
            long written = 0;
            long lastReportTime = startTime;
            long lastReportBytes = 0;
            while (running && current.active && (read = current.pcmBuffer.read(buffer, 0, buffer.length)) != -1) {
                out.write(buffer, 0, read);
                out.flush();
                written += read;

                long now = SystemClock.elapsedRealtime();
                if (now - lastReportTime >= 10_000) {
                    long seconds = (now - lastReportTime) / 1000;
                    Log.d(TAG, "relay out: " + ((written - lastReportBytes) / seconds)
                            + " B/s (expected " + byteRate + ")");
                    lastReportTime = now;
                    lastReportBytes = written;
                }

                // 按声明格式限速到实时，领先 1.5 秒以上就等一等：
                // 解码器抢跑时不会把超前的数据一股脑塞给音箱，避免音箱缓冲积压后自行跳帧
                long expectedTime = startTime + written * 1000L / Math.max(byteRate, 1);
                long ahead = expectedTime - now;
                if (ahead > 1500) {
                    Thread.sleep(Math.min(ahead - 1500, 200));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            if (running && current.active) {
                Log.w(TAG, "Client session ended", e);
            }
        } finally {
            current.close();
        }
    }

    /**
     * 等待管道里攒够约 2 秒的 PCM（最多等 5 秒），让音箱一开始就吃到一段缓冲，
     * 抵消后续 WiFi 抖动造成的欠载。攒不满也照常开始，不影响可用性。
     */
    private void waitForInitialCushion(@NonNull Session current) {
        int bytesPerSecond = current.sampleRate * current.channelCount * 2;
        int target = Math.min(bytesPerSecond * 2, 512 * 1024);
        long deadline = SystemClock.elapsedRealtime() + 5000;
        try {
            while (running && current.active && current.pcmBuffer.available() < target
                    && SystemClock.elapsedRealtime() < deadline
                    && current.failure == null) {
                Thread.sleep(50);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 中继无法给音箱提供音频（上游解码失败、格式超时等）。
     * 先用 503 关闭本次连接，再停掉监听并通知上层；否则音箱会无限重连，
     * 每次重连都会新建一个播放器，界面却一直显示“播放中”。
     */
    private void failSession(@NonNull Session current, @NonNull String message) {
        try {
            OutputStream out = current.socket.getOutputStream();
            out.write(("HTTP/1.1 503 Service Unavailable\r\n"
                    + "Content-Type: text/plain\r\n"
                    + "Connection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
        } catch (IOException ignored) {
        }
        current.close();

        if (failureReported || !running) {
            return;
        }
        failureReported = true;
        Log.w(TAG, "Relay failed: " + message);
        stop();

        Listener currentListener = listener;
        if (currentListener != null) {
            mainHandler.post(() -> currentListener.onRelayFailed(message));
        }
    }

    @Nullable
    private static String readHeaders(@NonNull InputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(1024);
        int p3 = -1;
        int p2 = -1;
        int p1 = -1;
        int b;
        while ((b = input.read()) != -1) {
            buffer.write(b);
            if (buffer.size() > 8192) {
                break;
            }
            if (p3 == '\r' && p2 == '\n' && p1 == '\r' && b == '\n') {
                return buffer.toString("ISO-8859-1");
            }
            p3 = p2;
            p2 = p1;
            p1 = b;
        }
        return null;
    }

    @Nullable
    private static String findLocalIpv4() {
        try {
            List<NetworkInterface> interfaces = Collections.list(NetworkInterface.getNetworkInterfaces());
            for (String prefix : new String[]{"wlan", "eth", "ap"}) {
                for (NetworkInterface networkInterface : interfaces) {
                    if (networkInterface.isUp() && !networkInterface.isLoopback()
                            && networkInterface.getName().startsWith(prefix)) {
                        String address = firstSiteLocalIpv4(networkInterface);
                        if (address != null) {
                            return address;
                        }
                    }
                }
            }
            for (NetworkInterface networkInterface : interfaces) {
                if (networkInterface.isUp() && !networkInterface.isLoopback()) {
                    String address = firstSiteLocalIpv4(networkInterface);
                    if (address != null) {
                        return address;
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Unable to resolve local IP", e);
        }
        return null;
    }

    @Nullable
    private static String firstSiteLocalIpv4(@NonNull NetworkInterface networkInterface) {
        for (InetAddress address : Collections.list(networkInterface.getInetAddresses())) {
            if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
                return address.getHostAddress();
            }
        }
        return null;
    }

    private static byte[] createWavHeader(int sampleRate, int channelCount) {
        int bitsPerSample = 16;
        int byteRate = sampleRate * channelCount * bitsPerSample / 8;
        int blockAlign = channelCount * bitsPerSample / 8;

        ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        header.putInt((int) (STREAM_LENGTH + 36));
        header.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        header.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        header.putInt(16);
        header.putShort((short) 1);
        header.putShort((short) channelCount);
        header.putInt(sampleRate);
        header.putInt(byteRate);
        header.putShort((short) blockAlign);
        header.putShort((short) bitsPerSample);
        header.put("data".getBytes(StandardCharsets.US_ASCII));
        header.putInt((int) STREAM_LENGTH);
        return header.array();
    }

    private void acquireLocks() {
        try {
            PowerManager powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (powerManager != null) {
                wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RadioDroid:DlnaRelay");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            }
        } catch (Exception e) {
            Log.w(TAG, "Unable to acquire wake lock", e);
        }

        try {
            WifiManager wifiManager = (WifiManager) context.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wifiManager != null) {
                // 低延迟模式在实时音频转发下抖动更小；低版本回退到高性能模式
                int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
                wifiLock = wifiManager.createWifiLock(mode, "RadioDroid:DlnaRelay");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }
        } catch (Exception e) {
            Log.w(TAG, "Unable to acquire wifi lock", e);
        }
    }

    private void releaseLocks() {
        if (wakeLock != null) {
            try {
                if (wakeLock.isHeld()) {
                    wakeLock.release();
                }
            } catch (Exception ignored) {
            }
            wakeLock = null;
        }
        if (wifiLock != null) {
            try {
                if (wifiLock.isHeld()) {
                    wifiLock.release();
                }
            } catch (Exception ignored) {
            }
            wifiLock = null;
        }
    }

    private final class Session implements PcmTeeAudioSink.PcmFormatListener {
        private final Socket socket;
        private final String upstreamUrl;
        private final PcmBuffer pcmBuffer = new PcmBuffer(512 * 1024);
        private final CountDownLatch formatLatch = new CountDownLatch(1);

        private volatile boolean active = true;
        private volatile int sampleRate;
        private volatile int channelCount;
        /** 播放器/解码失败原因；非空表示本次会话已不可能拿到音频。 */
        @Nullable
        private volatile String failure;

        @Nullable
        private ExoPlayer player;

        Session(@NonNull Socket socket, @NonNull String upstreamUrl) throws IOException {
            this.socket = socket;
            this.upstreamUrl = upstreamUrl;
        }

        void startPlayback() {
            mainHandler.post(() -> {
                if (!active) {
                    return;
                }
                try {
                    DefaultAudioSink defaultSink = new DefaultAudioSink.Builder(context).build();
                    defaultSink.setVolume(0f);

                    PcmTeeAudioSink teeSink = new PcmTeeAudioSink(defaultSink,
                            new OutputStream() {
                                @Override
                                public void write(int b) {
                                    pcmBuffer.write(new byte[]{(byte) b}, 0, 1);
                                }

                                @Override
                                public void write(@NonNull byte[] b, int off, int len) {
                                    pcmBuffer.write(b, off, len);
                                }
                            }, this);
                    RenderersFactory renderersFactory = (eventHandler, videoListener,
                                                        audioListener, textOutput,
                                                        metadataOutput) ->
                            new Renderer[]{new MediaCodecAudioRenderer(
                                    context, MediaCodecSelector.DEFAULT, eventHandler, audioListener, teeSink)};

                    TransferListener transferListener = new TransferListener() {
                        @Override
                        public void onTransferInitializing(@NonNull DataSource source,
                                                           @NonNull DataSpec dataSpec, boolean isNetwork) {
                        }

                        @Override
                        public void onTransferStart(@NonNull DataSource source,
                                                    @NonNull DataSpec dataSpec, boolean isNetwork) {
                        }

                        @Override
                        public void onBytesTransferred(@NonNull DataSource source,
                                                       @NonNull DataSpec dataSpec, boolean isNetwork,
                                                       int bytesTransferred) {
                        }

                        @Override
                        public void onTransferEnd(@NonNull DataSource source,
                                                  @NonNull DataSpec dataSpec, boolean isNetwork) {
                        }
                    };

                    RadioDataSourceFactory dataSourceFactory = new RadioDataSourceFactory(
                            ((RadioDroidApp) context.getApplicationContext()).getHttpClient(),
                            transferListener,
                            new RelayIcyListener(Session.this),
                            0,
                            0);

                    ExoPlayer newPlayer = new ExoPlayer.Builder(context)
                            .setRenderersFactory(renderersFactory)
                            .setMediaSourceFactory(new DefaultMediaSourceFactory(dataSourceFactory))
                            .build();

                    newPlayer.setAudioAttributes(AudioAttributes.DEFAULT, false);
                    newPlayer.setVolume(0f);
                    newPlayer.addListener(new Player.Listener() {
                        @Override
                        public void onPlayerError(@NonNull PlaybackException error) {
                            Log.w(TAG, "Relay playback error", error);
                            failure = error.getErrorCodeName();
                            formatLatch.countDown();
                        }

                        @Override
                        public void onPlaybackStateChanged(int playbackState) {
                            if (playbackState == Player.STATE_ENDED) {
                                close();
                            }
                        }
                    });

                    player = newPlayer;
                    newPlayer.setMediaItem(MediaItem.fromUri(upstreamUrl));
                    newPlayer.prepare();
                    newPlayer.play();
                } catch (Exception e) {
                    Log.e(TAG, "Unable to start relay player", e);
                    failure = "unable to start relay player";
                    formatLatch.countDown();
                }
            });
        }

        void postPlayerAction(@NonNull PlayerAction action) {
            mainHandler.post(() -> {
                ExoPlayer currentPlayer = player;
                if (currentPlayer != null) {
                    action.run(currentPlayer);
                }
            });
        }

        @Override
        public void onPcmFormat(int sampleRate, int channelCount) {
            if (formatLatch.getCount() == 0) {
                return;
            }
            this.sampleRate = sampleRate;
            this.channelCount = channelCount;
            pcmBuffer.setFrameSize(channelCount * 2);
            formatLatch.countDown();
        }

        /** WAV 头只支持 1~2 声道、常见采样率，异常格式直接判定失败而不是推坏数据。 */
        boolean hasValidFormat() {
            return sampleRate >= 8000 && sampleRate <= 192000 && channelCount >= 1 && channelCount <= 2;
        }

        void close() {
            active = false;
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            pcmBuffer.close();
            mainHandler.post(() -> {
                ExoPlayer currentPlayer = player;
                player = null;
                if (currentPlayer != null) {
                    try {
                        currentPlayer.stop();
                    } catch (Exception ignored) {
                    }
                    currentPlayer.release();
                }
            });
        }
    }

    private interface PlayerAction {
        void run(@NonNull ExoPlayer player);
    }

    /**
     * IcyDataSource 回调：除曲目元数据外，其余在纯转发场景不需要额外 UI 状态。
     */
    private final class RelayIcyListener implements IcyDataSource.IcyDataSourceListener {
        private final Session relaySession;

        RelayIcyListener(@NonNull Session relaySession) {
            this.relaySession = relaySession;
        }

        @Override
        public void onDataSourceConnected() {
        }

        @Override
        public void onDataSourceConnectionLost() {
            Log.w(TAG, "Relay data source connection lost");
        }

        @Override
        public void onDataSourceConnectionLostIrrecoverably() {
            Log.w(TAG, "Relay data source connection lost irrecoverably");
        }

        @Override
        public void onDataSourceShoutcastInfo(@Nullable ShoutcastInfo shoutcastInfo) {
        }

        @Override
        public void onDataSourceStreamLiveInfo(@NonNull StreamLiveInfo streamLiveInfo) {
            // 旧会话关闭后不再向界面推送过时曲目信息
            if (!relaySession.active) {
                return;
            }
            Listener currentListener = listener;
            if (currentListener != null) {
                currentListener.onStreamLiveInfo(streamLiveInfo);
            }
        }

        @Override
        public void onDataSourceBytesRead(byte[] buffer, int offset, int length) {
        }

        @Override
        public void onDataSourceContentType(String contentType) {
        }

        @Override
        public void onDataSourceRequestOpened(Uri uri, boolean isPlaylistRequest) {
        }
    }
}
