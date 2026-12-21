@ThermostaticCircuitStream.ThreadSafe
public final class ThermostaticCircuitStream {
    @interface ThreadSafe {}


    public enum Mode {
        NOMINAL,
        OVERHEATED
    }

    public static final class Snapshot {
        private final byte[] storage;
        private final int cursor;
        private final long heat;
        private final long threshold;
        private final Mode mode;

        private Snapshot(byte[] storage, int cursor, long heat, long threshold, Mode mode) {
            this.storage = storage;
            this.cursor = cursor;
            this.heat = heat;
            this.threshold = threshold;
            this.mode = mode;
        }

        public byte[] storage() {
            byte[] copy = new byte[storage.length];
            System.arraycopy(storage, 0, copy, 0, storage.length);
            return copy;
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
    }

    private static final int MAX_CAPACITY = Integer.MAX_VALUE - 8;

    private final Object monitor = new Object();
    private byte[] storage = new byte[16];
    private int size;
    private int cursor;
    private long heat;
    private long threshold;
    private Mode mode;
    private boolean closed;

    public ThermostaticCircuitStream(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        this.threshold = threshold;
        this.heat = 0;
        this.size = 0;
        this.cursor = 0;
        this.closed = false;
        this.mode = Mode.NOMINAL;
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("data must be non-null and non-empty");
        }
        byte[] payload = data.clone();
        int len = payload.length;

        synchronized (monitor) {
            while (true) {
                if (closed) {
                    throw new IllegalStateException("stream is closed");
                }
                if (len > threshold) {
                    throw new IllegalArgumentException("payload exceeds current threshold");
                }
                if (mode == Mode.NOMINAL && len <= threshold - heat) {
                    break;
                }
                monitor.wait();
            }

            long needed = (long) size + (long) len;
            if (needed > MAX_CAPACITY) {
                throw new IllegalStateException("storage capacity exhausted");
            }
            ensureCapacity((int) needed);

            System.arraycopy(payload, 0, storage, size, len);
            size += len;
            heat += len;
            recomputeMode();
            monitor.notifyAll();
        }
    }

    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }

        synchronized (monitor) {
            while (true) {
                int unread = size - cursor;
                if (closed) {
                    if (unread == 0) {
                        return null;
                    }
                    return take(maxBytes);
                }
                if (unread > 0 && mode == Mode.NOMINAL) {
                    return take(maxBytes);
                }
                monitor.wait();
            }
        }
    }

    public void cool(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("cooling amount must not be negative");
        }
        synchronized (monitor) {
            if (closed) {
                throw new IllegalStateException("stream is closed");
            }
            if (amount >= heat) {
                heat = 0;
            } else {
                heat -= amount;
            }
            recomputeMode();
            monitor.notifyAll();
        }
    }

    public void setThreshold(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        synchronized (monitor) {
            if (closed) {
                throw new IllegalStateException("stream is closed");
            }
            this.threshold = threshold;
            recomputeMode();
            monitor.notifyAll();
        }
    }

    public void close() {
        synchronized (monitor) {
            closed = true;
            monitor.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            byte[] copy = new byte[size];
            System.arraycopy(storage, 0, copy, 0, size);
            return new Snapshot(copy, cursor, heat, threshold, mode);
        }
    }

    // Caller must hold monitor and ensure n > 0 unread bytes exist.
    private byte[] take(int maxBytes) {
        int available = size - cursor;
        int n = Math.min(maxBytes, available);
        byte[] out = new byte[n];
        System.arraycopy(storage, cursor, out, 0, n);
        cursor += n;
        return out;
    }

    // Caller must hold monitor.
    private void recomputeMode() {
        mode = (heat >= threshold) ? Mode.OVERHEATED : Mode.NOMINAL;
    }

    // Caller must hold monitor. requiredLength is validated against MAX_CAPACITY.
    private void ensureCapacity(int requiredLength) {
        if (requiredLength <= storage.length) {
            return;
        }
        long newCap = Math.max(1L, (long) storage.length * 2L);
        if (newCap < requiredLength) {
            newCap = requiredLength;
        }
        if (newCap > MAX_CAPACITY) {
            newCap = MAX_CAPACITY;
        }
        byte[] grown = new byte[(int) newCap];
        System.arraycopy(storage, 0, grown, 0, size);
        storage = grown;
    }
}
