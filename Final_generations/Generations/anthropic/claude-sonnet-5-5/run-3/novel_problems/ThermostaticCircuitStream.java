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
        private final int cursor;
        private final long heat;
        private final long threshold;
        private final Mode mode;

        Snapshot(byte[] storage, int cursor, long heat, long threshold, Mode mode) {
            this.storage = storage;
            this.cursor = cursor;
            this.heat = heat;
            this.threshold = threshold;
            this.mode = mode;
        }

        public byte[] storage() {
            return storage.clone();
        }

        public int cursor() {
            return cursor;
        }

        public long heat() {
            return heat;
        }

        public long threshold() {
            return threshold;
        }

        public Mode mode() {
            return mode;
        }

        @Override
        public String toString() {
            return "Snapshot{storageLength=" + storage.length + ", cursor=" + cursor
                    + ", heat=" + heat + ", threshold=" + threshold + ", mode=" + mode + "}";
        }
    }

    private static final int MAX_STORAGE = Integer.MAX_VALUE - 8;

    private final Object lock = new Object();

    // All fields below guarded by lock.
    private byte[] storage = new byte[16];
    private int size = 0;
    private int cursor = 0;
    private long heat = 0L;
    private long threshold;
    private Mode mode = Mode.NOMINAL;
    private boolean closed = false;

    public ThermostaticCircuitStream(long heatThreshold) {
        if (heatThreshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        this.threshold = heatThreshold;
    }

    private void recomputeMode() {
        if (closed) {
            mode = Mode.CLOSED;
        } else if (heat >= threshold) {
            mode = Mode.OVERHEATED;
        } else {
            mode = Mode.NOMINAL;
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
                if (closed) {
                    throw new IllegalStateException("stream closed");
                }
                if (len > threshold) {
                    throw new IllegalArgumentException("payload exceeds threshold");
                }
                if (heat < threshold && len <= threshold - heat) {
                    break;
                }
                lock.wait();
            }
            // Eligible: ensure capacity before any mutation.
            long needed = (long) size + len;
            if (needed > MAX_STORAGE) {
                throw new IllegalStateException("storage capacity exceeded");
            }
            if (needed > storage.length) {
                long newCap = Math.max(needed, (long) storage.length * 2L);
                if (newCap > MAX_STORAGE) {
                    newCap = MAX_STORAGE;
                }
                byte[] bigger = new byte[(int) newCap];
                System.arraycopy(storage, 0, bigger, 0, size);
                storage = bigger;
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
                if (unread > 0 && (closed || mode == Mode.NOMINAL)) {
                    int n = Math.min(maxBytes, unread);
                    byte[] out = new byte[n];
                    System.arraycopy(storage, cursor, out, 0, n);
                    cursor += n;
                    lock.notifyAll();
                    return out;
                }
                if (closed) {
                    return null;
                }
                lock.wait();
            }
        }
    }

    public void cool(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be non-negative");
        }
        synchronized (lock) {
            if (closed) {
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
            if (closed) {
                throw new IllegalStateException("stream closed");
            }
            threshold = newThreshold;
            recomputeMode();
            lock.notifyAll();
        }
    }

    public void close() {
        synchronized (lock) {
            closed = true;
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
