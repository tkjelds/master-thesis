@ThermostaticCircuitStream.ThreadSafe
public final class ThermostaticCircuitStream {
    @interface ThreadSafe {}


    public enum Mode {
        NOMINAL,
        OVERHEATED,
        CLOSED
    }

    public static final class Snapshot {
        private final byte[] storage;
        private final int readCursor;
        private final long heat;
        private final long threshold;
        private final Mode mode;

        private Snapshot(byte[] storage, int readCursor, long heat, long threshold, Mode mode) {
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

        public int getReadCursor() {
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

    private static final int MAX_ARRAY_SIZE = Integer.MAX_VALUE - 8;

    private final Object monitor = new Object();
    private byte[] buffer = new byte[0];
    private int length;
    private int readCursor;
    private long heat;
    private long threshold;
    private boolean closed;

    public ThermostaticCircuitStream(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        this.threshold = threshold;
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("data must be non-null and non-empty");
        }
        final byte[] payload = data.clone();
        final int n = payload.length;

        synchronized (monitor) {
            while (true) {
                if (closed) {
                    throw new IllegalStateException("stream is closed");
                }
                if ((long) n > threshold) {
                    throw new IllegalArgumentException("payload exceeds current threshold");
                }
                // Eligible when not overheated and the whole payload fits under the threshold.
                if (heat < threshold && (long) n <= threshold - heat) {
                    break;
                }
                monitor.wait();
            }

            if (n > MAX_ARRAY_SIZE - length) {
                throw new IllegalStateException("storage capacity exhausted");
            }
            ensureCapacity(n);
            System.arraycopy(payload, 0, buffer, length, n);
            length += n;
            // heat + n <= threshold here, so no overflow.
            heat += n;
            monitor.notifyAll();
        }
    }

    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }

        synchronized (monitor) {
            while (true) {
                int unread = length - readCursor;
                if (unread > 0 && (closed || heat < threshold)) {
                    break;
                }
                if (closed) {
                    return null;
                }
                monitor.wait();
            }

            int unread = length - readCursor;
            int take = Math.min(maxBytes, unread);
            byte[] out = new byte[take];
            System.arraycopy(buffer, readCursor, out, 0, take);
            readCursor += take;
            return out;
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
            heat = heat > amount ? heat - amount : 0L;
            monitor.notifyAll();
        }
    }

    public void setThreshold(long newThreshold) {
        if (newThreshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        synchronized (monitor) {
            if (closed) {
                throw new IllegalStateException("stream is closed");
            }
            threshold = newThreshold;
            monitor.notifyAll();
        }
    }

    public void close() {
        synchronized (monitor) {
            if (!closed) {
                closed = true;
                monitor.notifyAll();
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            byte[] copy = new byte[length];
            System.arraycopy(buffer, 0, copy, 0, length);
            return new Snapshot(copy, readCursor, heat, threshold, currentMode());
        }
    }

    // Must be called while holding monitor.
    private Mode currentMode() {
        if (closed) {
            return Mode.CLOSED;
        }
        return heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
    }

    // Must be called while holding monitor and after capacity validation.
    private void ensureCapacity(int extra) {
        long required = (long) length + extra;
        if (required <= buffer.length) {
            return;
        }
        long newCap = Math.max(required, Math.min((long) buffer.length * 2L, (long) MAX_ARRAY_SIZE));
        byte[] grown = new byte[(int) newCap];
        System.arraycopy(buffer, 0, grown, 0, length);
        buffer = grown;
    }
}
