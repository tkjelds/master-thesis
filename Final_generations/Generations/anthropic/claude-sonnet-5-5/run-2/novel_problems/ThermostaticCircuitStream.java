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

        private Snapshot(byte[] storage, long cursor, long heat, long threshold, Mode mode) {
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

    private static final int MAX_CAPACITY = Integer.MAX_VALUE - 8;

    private final Object lock = new Object();

    // All guarded by lock.
    private byte[] storage = new byte[16];
    private int size = 0;
    private int cursor = 0;
    private long heat = 0L;
    private long threshold;
    private Mode mode = Mode.NOMINAL;

    public ThermostaticCircuitStream(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        this.threshold = threshold;
    }

    // Must be called with lock held.
    private void recomputeMode() {
        if (mode == Mode.CLOSED) {
            return;
        }
        mode = (heat >= threshold) ? Mode.OVERHEATED : Mode.NOMINAL;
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
                    break;
                }
                lock.wait();
            }
            if ((long) size + len > MAX_CAPACITY) {
                throw new IllegalStateException("storage capacity exceeded");
            }
            int needed = size + copy.length;
            if (needed > storage.length) {
                long newCap = Math.max((long) storage.length * 2, (long) needed);
                if (newCap > MAX_CAPACITY) {
                    newCap = MAX_CAPACITY;
                }
                byte[] ns = new byte[(int) newCap];
                System.arraycopy(storage, 0, ns, 0, size);
                storage = ns;
            }
            System.arraycopy(copy, 0, storage, size, copy.length);
            size += copy.length;
            heat += len; // safe: len <= threshold - heat
            recomputeMode();
            lock.notifyAll();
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
                        return consume(Math.min(unread, maxBytes));
                    }
                    return null;
                }
                if (unread > 0 && mode == Mode.NOMINAL) {
                    return consume(Math.min(unread, maxBytes));
                }
                lock.wait();
            }
        }
    }

    // Must be called with lock held.
    private byte[] consume(int n) {
        byte[] out = new byte[n];
        System.arraycopy(storage, cursor, out, 0, n);
        cursor += n;
        lock.notifyAll();
        return out;
    }

    public void cool(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be non-negative");
        }
        synchronized (lock) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream closed");
            }
            heat = (amount >= heat) ? 0L : heat - amount;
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
