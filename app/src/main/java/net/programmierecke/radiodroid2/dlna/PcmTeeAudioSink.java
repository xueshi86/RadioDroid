package net.programmierecke.radiodroid2.dlna;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.ForwardingAudioSink;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 把解码后的 PCM 复制一份交给 {@link StreamRelayServer} 以 WAV 转发。
 * <p>
 * 关键点：只在 {@link AudioSink#handleBuffer} 真正消费了数据之后，才转发
 * {@code buffer.position} 前进的那一段。AudioSink 在缓冲不足时会返回 false 让上层重试，
 * 若像早先那样“调用前整块写入”，同一段音频就会被写多次，音箱听到的正是拖音/结巴。
 */
@UnstableApi
public class PcmTeeAudioSink extends ForwardingAudioSink {

    public interface PcmFormatListener {
        void onPcmFormat(int sampleRate, int channelCount);
    }

    private final OutputStream output;
    private final PcmFormatListener formatListener;

    private int channelCount = 2;
    private int pcmEncoding = C.ENCODING_PCM_16BIT;

    private byte[] converted = new byte[16 * 1024];
    private byte[] raw = new byte[16 * 1024];
    /** 不足一个采样帧的余量，避免切块导致声道错位 */
    private final byte[] carry = new byte[8];
    private int carryLength;

    public PcmTeeAudioSink(@NonNull AudioSink sink, @NonNull OutputStream output,
                           @NonNull PcmFormatListener formatListener) {
        super(sink);
        this.output = output;
        this.formatListener = formatListener;
    }

    @Override
    public void configure(@NonNull AudioSinkConfig inputAudioFormat) throws ConfigurationException {
        super.configure(inputAudioFormat);
        if (inputAudioFormat.format != null) {
            channelCount = inputAudioFormat.format.channelCount;
            pcmEncoding = inputAudioFormat.format.pcmEncoding;
            carryLength = 0;
            formatListener.onPcmFormat(inputAudioFormat.format.sampleRate, channelCount);
        }
    }

    @Override
    public void reset() {
        super.reset();
        carryLength = 0;
    }

    @Override
    public boolean handleBuffer(@NonNull ByteBuffer buffer, long presentationTimeUs,
                               int encodedAccessUnitCount)
            throws InitializationException, WriteException {
        int start = buffer.position();
        boolean handled = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount);
        int end = buffer.position();

        if (end > start) {
            ByteBuffer consumed = buffer.duplicate();
            consumed.position(start).limit(end);
            tee(consumed);
        }
        return handled;
    }

    private void tee(@NonNull ByteBuffer consumed) {
        int length = consumed.remaining();
        if (length <= 0) {
            return;
        }
        int bytesPerSample = pcmEncoding == C.ENCODING_PCM_FLOAT ? 4
                : (pcmEncoding == C.ENCODING_PCM_8BIT ? 1 : 2);
        int frameSize = Math.max(1, channelCount * bytesPerSample);

        int total = carryLength + length;
        if (raw.length < total) {
            raw = new byte[total * 2];
        }
        System.arraycopy(carry, 0, raw, 0, carryLength);
        consumed.get(raw, carryLength, length);

        int aligned = total - total % frameSize;
        carryLength = total - aligned;
        if (carryLength > 0) {
            System.arraycopy(raw, aligned, carry, 0, carryLength);
        }
        if (aligned == 0) {
            return;
        }

        try {
            writePcm(raw, aligned, bytesPerSample);
        } catch (IOException e) {
            // 音箱已断开，忽略；本地静音播放继续
        }
    }

    private void writePcm(@NonNull byte[] data, int length, int bytesPerSample) throws IOException {
        switch (pcmEncoding) {
            case C.ENCODING_PCM_16BIT:
                output.write(data, 0, length);
                break;

            case C.ENCODING_PCM_FLOAT: {
                int samples = length / 4;
                if (converted.length < samples * 2) {
                    converted = new byte[samples * 2];
                }
                ByteBuffer src = ByteBuffer.wrap(data, 0, length).order(ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i < samples; i++) {
                    float value = src.getFloat();
                    if (value > 1f) {
                        value = 1f;
                    } else if (value < -1f) {
                        value = -1f;
                    }
                    short sample = (short) (value * 32767f);
                    converted[i * 2] = (byte) (sample & 0xFF);
                    converted[i * 2 + 1] = (byte) ((sample >> 8) & 0xFF);
                }
                output.write(converted, 0, samples * 2);
                break;
            }

            case C.ENCODING_PCM_8BIT: {
                if (converted.length < length * 2) {
                    converted = new byte[length * 2];
                }
                for (int i = 0; i < length; i++) {
                    int value = (data[i] & 0xFF) - 128;
                    converted[i * 2] = (byte) (value & 0xFF);
                    converted[i * 2 + 1] = (byte) ((value >> 8) & 0xFF);
                }
                output.write(converted, 0, length * 2);
                break;
            }

            default:
                return;
        }
        output.flush();
    }
}
