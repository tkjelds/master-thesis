@ThermostaticCircuitStream.ThreadSafe
public class ThermostaticCircuitStream {
    @interface ThreadSafe {}

    public enum Mode {
        NOMINAL,
        OVERHEATED,
        CLOSED
    }

    public static final class Snapshot {
        public final byte[] storage;
        public final int cursor;
        public final int readCursor;
        public final long heat;
        public final long threshold;
        public final Mode mode;

        private Snapshot(byte[] storage, int cursor, long heat,
                         long threshold, Mode mode) {
            this.storage = storage;
            this.cursor = cursor;
            this.readCursor = cursor;
            this.heat = heat;
            this.threshold = threshold;
            this.mode = mode;
        }

        public byte[] getStorage() {
            byte[] copy = new byte[storage.length];
            for (int i = 0; i < storage.length; i++) {
                copy[i] = storage[i];
            }
            return copy;
        }

        public int getCursor() {
            return cursor;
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

    private final Object stateLock = new Object();

    private byte[] storage = new byte[0];
    private int used;
    private int cursor;
    private long heat;
    private long threshold;
    private Mode mode = Mode.NOMINAL;

    public ThermostaticCircuitStream(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        this.threshold = threshold;
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("data must not be null or empty");
        }

        byte[] copy = new byte[data.length];
        for (int i = 0; i < data.length; i++) {
            copy[i] = data[i];
        }

        synchronized (stateLock) {
            while (true) {
                if (mode == Mode.CLOSED) {
                    throw new IllegalStateException("stream is closed");
                }
                if ((long) copy.length > threshold) {
                    throw new IllegalArgumentException(
                            "payload exceeds the current threshold");
                }

                if (mode == Mode.NOMINAL
                        && (long) copy.length <= threshold - heat) {
                    append(copy);
                    heat += copy.length;
                    updateMode();
                    stateLock.notifyAll();
                    return;
                }

                stateLock.wait();
            }
        }
    }

    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }

        synchronized (stateLock) {
            while (true) {
                if (cursor < used
                        && (mode == Mode.NOMINAL || mode == Mode.CLOSED)) {
                    int count = used - cursor;
                    if (count > maxBytes) {
                        count = maxBytes;
                    }

                    byte[] result = new byte[count];
                    for (int i = 0; i < count; i++) {
                        result[i] = storage[cursor + i];
                    }
                    cursor += count;
                    return result;
                }

                if (mode == Mode.CLOSED) {
                    return null;
                }

                stateLock.wait();
            }
        }
    }

    public void cool(long amount) {
        synchronized (stateLock) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream is closed");
            }
            if (amount < 0) {
                throw new IllegalArgumentException("cooling amount must not be negative");
            }

            if (amount >= heat) {
                heat = 0;
            } else {
                heat -= amount;
            }
            updateMode();
            stateLock.notifyAll();
        }
    }

    public void setThreshold(long threshold) {
        synchronized (stateLock) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream is closed");
            }
            if (threshold <= 0) {
                throw new IllegalArgumentException("threshold must be positive");
            }

            this.threshold = threshold;
            updateMode();
            stateLock.notifyAll();
        }
    }

    public void close() {
        synchronized (stateLock) {
            if (mode != Mode.CLOSED) {
                mode = Mode.CLOSED;
                stateLock.notifyAll();
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (stateLock) {
            byte[] copy = new byte[used];
            for (int i = 0; i < used; i++) {
                copy[i] = storage[i];
            }
            return new Snapshot(copy, cursor, heat, threshold, mode);
        }
    }

    private void append(byte[] data) {
        long requiredLong = (long) used + data.length;
        if (requiredLong > Integer.MAX_VALUE) {
            throw new OutOfMemoryError("stream storage exceeds array capacity");
        }
        int required = (int) requiredLong;

        if (required <= storage.length) {
            for (int i = 0; i < data.length; i++) {
                storage[used + i] = data[i];
            }
        } else {
            int capacity = storage.length == 0 ? 16 : storage.length;
            while (capacity < required) {
                if (capacity > Integer.MAX_VALUE / 2) {
                    capacity = Integer.MAX_VALUE;
                } else {
                    capacity *= 2;
                }
            }

            byte[] expanded = new byte[capacity];
            for (int i = 0; i < used; i++) {
                expanded[i] = storage[i];
            }
            for (int i = 0; i < data.length; i++) {
                expanded[used + i] = data[i];
            }
            storage = expanded;
        }

        used = required;
    }

    private void updateMode() {
        if (mode != Mode.CLOSED) {
            mode = heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
        }
    }
}
