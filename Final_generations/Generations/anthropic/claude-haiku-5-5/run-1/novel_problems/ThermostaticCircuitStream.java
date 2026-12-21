@ThermostaticCircuitStream.ThreadSafe
public class ThermostaticCircuitStream {
    @interface ThreadSafe {}


    public enum Mode {
        NOMINAL,
        OVERHEATED,
        CLOSED
    }

    public static final class Snapshot {
        private final byte[] storage;
        private final long readCursor;
        private final long heat;
        private final long threshold;
        private final Mode mode;

        Snapshot(byte[] storage, long readCursor, long heat, long threshold, Mode mode) {
            this.storage = storage;
            this.readCursor = readCursor;
            this.heat = heat;
            this.threshold = threshold;
            this.mode = mode;
        }

        public byte[] getStorage() {
            byte[] copy = new byte[storage.length];
            System.arraycopy(storage, 0, copy, 0, storage.length);
            return copy;
        }

        public long getReadCursor() {
            return readCursor;
        }

        public long getHeat() {
            return heat;
        }

        public long getThreshold() {
            return threshold;
        }

        public Mode getMode() {
            return mode;
        }
    }

    private static final int MAX_ARRAY = Integer.MAX_VALUE - 8;

    private final Object lock = new Object();

    // All fields below are guarded by lock.
    private byte[] buffer = new byte[16];
    private int size = 0;          // number of appended bytes
    private int readCursor = 0;    // shared read cursor
    private long heat = 0;
    private long threshold;
    private boolean closed = false;

    public ThermostaticCircuitStream(long heatThreshold) {
        if (heatThreshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        this.threshold = heatThreshold;
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("data must be non-null and non-empty");
        }
        final byte[] copy = data.clone();
        final int len = copy.length;

        synchronized (lock) {
            while (true) {
                if (closed) {
                    throw new IllegalStateException("stream is closed");
                }
                if (len > threshold) {
                    throw new IllegalArgumentException("payload exceeds current threshold");
                }
                if (heat < threshold && (long) len <= threshold - heat) {
                    long needed = (long) size + len;
                    if (needed > MAX_ARRAY) {
                        throw new IllegalStateException("storage capacity exhausted");
                    }
                    ensureCapacity((int) needed);
                    System.arraycopy(copy, 0, buffer, size, len);
                    size += len;
                    heat += len;
                    lock.notifyAll();
                    return;
                }
                lock.wait();
            }
        }
    }

    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
        synchronized (lock) {
            while (true) {
                int unread = size - readCursor;
                if (closed) {
                    if (unread == 0) {
                        return null;
                    }
                    return consume(maxBytes, unread);
                }
                if (unread > 0 && heat < threshold) {
                    return consume(maxBytes, unread);
                }
                lock.wait();
            }
        }
    }

    public void cool(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("cooling amount must be non-negative");
        }
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("stream is closed");
            }
            heat -= Math.min(heat, amount);
            lock.notifyAll();
        }
    }

    public void setThreshold(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("stream is closed");
            }
            this.threshold = threshold;
            lock.notifyAll();
        }
    }

    public void close() {
        synchronized (lock) {
            if (!closed) {
                closed = true;
            }
            lock.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            byte[] storageCopy = new byte[size];
            System.arraycopy(buffer, 0, storageCopy, 0, size);
            return new Snapshot(storageCopy, readCursor, heat, threshold, currentMode());
        }
    }

    // Caller must hold lock.
    private Mode currentMode() {
        if (closed) {
            return Mode.CLOSED;
        }
        return heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
    }

    // Caller must hold lock.
    private byte[] consume(int maxBytes, int unread) {
        int n = Math.min(maxBytes, unread);
        byte[] out = new byte[n];
        System.arraycopy(buffer, readCursor, out, 0, n);
        readCursor += n;
        return out;
    }

    // Caller must hold lock.
    private void ensureCapacity(int required) {
        if (required <= buffer.length) {
            return;
        }
        long doubled = (long) buffer.length * 2;
        int newCap = (int) Math.min(Math.max(doubled, required), MAX_ARRAY);
        byte[] grown = new byte[newCap];
        System.arraycopy(buffer, 0, grown, 0, size);
        buffer = grown;
    }
}
