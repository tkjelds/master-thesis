import java.io.Serializable;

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
        private final long cursor;
        private final long heat;
        private final long threshold;
        private final Mode mode;

        Snapshot(byte[] storage, long cursor, long heat, long threshold, Mode mode) {
            this.storage = storage;
            this.cursor = cursor;
            this.heat = heat;
            this.threshold = threshold;
            this.mode = mode;
        }

        public byte[] getStorage() {
            return storage.clone();
        }

        public long getCursor() {
            return cursor;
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

    private final Object lock = new Object();

    // All guarded by lock
    private byte[] storage = new byte[64];
    private int size = 0;
    private int cursor = 0;
    private long heat = 0;
    private long threshold;
    private Mode mode = Mode.NOMINAL;

    public ThermostaticCircuitStream(long heatThreshold) {
        if (heatThreshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        this.threshold = heatThreshold;
    }

    // Must be called with lock held.
    private void recomputeMode() {
        if (mode == Mode.CLOSED) {
            return;
        }
        mode = (heat >= threshold) ? Mode.OVERHEATED : Mode.NOMINAL;
    }

    private void ensureCapacity(int extra) {
        long needed = (long) size + extra;
        if (needed > Integer.MAX_VALUE - 8) {
            throw new IllegalStateException("storage capacity exceeded");
        }
        if (needed > storage.length) {
            long newCap = Math.max(needed, (long) storage.length * 2);
            if (newCap > Integer.MAX_VALUE - 8) {
                newCap = Integer.MAX_VALUE - 8;
            }
            byte[] n = new byte[(int) newCap];
            System.arraycopy(storage, 0, n, 0, size);
            storage = n;
        }
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("data must be non-empty");
        }
        final byte[] copy = data.clone();
        final long len = copy.length;
        synchronized (lock) {
            while (true) {
                if (mode == Mode.CLOSED) {
                    throw new IllegalStateException("stream closed");
                }
                if (len > threshold) {
                    throw new IllegalArgumentException("payload exceeds threshold");
                }
                if (mode == Mode.NOMINAL && len <= threshold - heat) {
                    ensureCapacity(copy.length);
                    System.arraycopy(copy, 0, storage, size, copy.length);
                    size += copy.length;
                    heat += len; // <= threshold, no overflow
                    recomputeMode();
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
                int unread = size - cursor;
                if (mode == Mode.CLOSED) {
                    if (unread > 0) {
                        return consume(Math.min(maxBytes, unread));
                    }
                    return null;
                }
                if (unread > 0 && mode == Mode.NOMINAL) {
                    return consume(Math.min(maxBytes, unread));
                }
                lock.wait();
            }
        }
    }

    // lock held
    private byte[] consume(int n) {
        byte[] out = new byte[n];
        System.arraycopy(storage, cursor, out, 0, n);
        cursor += n;
        return out;
    }

    public void cool(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("negative cooling amount");
        }
        synchronized (lock) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream closed");
            }
            heat = (amount >= heat) ? 0 : heat - amount;
            recomputeMode();
            lock.notifyAll();
        }
    }

    public void setThreshold(long newThreshold) {
        if (newThreshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        synchronized (lock) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream closed");
            }
            threshold = newThreshold;
            recomputeMode();
            lock.notifyAll();
        }
    }

    public void close() {
        synchronized (lock) {
            mode = Mode.CLOSED;
            lock.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            byte[] copy = new byte[size];
            System.arraycopy(storage, 0, copy, 0, size);
            return new Snapshot(copy, cursor, heat, threshold, mode);
        }
    }
}
