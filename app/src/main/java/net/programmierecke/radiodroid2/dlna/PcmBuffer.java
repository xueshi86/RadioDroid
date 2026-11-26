package net.programmierecke.radiodroid2.dlna;

/**
 * 中继用的 PCM 环形缓冲。
 * <p>
 * 与 {@link java.io.PipedInputStream} 不同，写入端不会阻塞：音箱暂停/不读数据时，
 * 若把播放线程卡住，Media3 会判定播放器卡死（StuckPlayerException）并让整个会话崩掉。
 * 因此缓冲满时丢弃最旧的数据——对直播电台来说，丢旧数据比卡死播放线程更合理。
 */
final class PcmBuffer {

    private final byte[] data;
    private int head;
    private int count;
    private int frameSize = 4;
    private boolean closed;

    PcmBuffer(int capacity) {
        this.data = new byte[Math.max(capacity, 4096)];
    }

    synchronized void setFrameSize(int frameSize) {
        this.frameSize = Math.max(1, frameSize);
    }

    synchronized void write(byte[] source, int offset, int length) {
        if (closed || length <= 0) {
            return;
        }
        if (length > data.length) {
            offset += length - data.length;
            length = data.length;
        }

        int overflow = count + length - data.length;
        if (overflow > 0) {
            // 按整采样帧丢弃最旧的数据，避免左右声道错位
            int drop = overflow + (frameSize - overflow % frameSize) % frameSize;
            drop = Math.min(drop, count);
            head = (head + drop) % data.length;
            count -= drop;
        }

        int tail = (head + count) % data.length;
        int first = Math.min(length, data.length - tail);
        System.arraycopy(source, offset, data, tail, first);
        if (first < length) {
            System.arraycopy(source, offset + first, data, 0, length - first);
        }
        count += length;
        notifyAll();
    }

    synchronized int available() {
        return count;
    }

    /**
     * 读取数据；没有数据时最多等待 200ms，关闭且无数据时返回 -1。
     */
    synchronized int read(byte[] target, int offset, int length) throws InterruptedException {
        while (count == 0 && !closed) {
            wait(200);
        }
        if (count == 0) {
            return -1;
        }
        int n = Math.min(length, count);
        int first = Math.min(n, data.length - head);
        System.arraycopy(data, head, target, offset, first);
        if (first < n) {
            System.arraycopy(data, 0, target, offset + first, n - first);
        }
        head = (head + n) % data.length;
        count -= n;
        return n;
    }

    synchronized void close() {
        closed = true;
        notifyAll();
    }
}
