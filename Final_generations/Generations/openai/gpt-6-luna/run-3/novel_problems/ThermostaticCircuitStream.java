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
        public final long heat;
        public final long threshold;
        public final Mode mode;

        private Snapshot(byte[] storage, int cursor, long heat, long threshold, Mode mode) {
            this.storage = storage;
            this.cursor = cursor;
            this.heat = heat;
            this.threshold = threshold;
            this.mode = mode;
        }

        public byte[] storageCopy() {
            byte[] copy = new byte[storage.length];
            for (int i = 0; i < storage.length; i++) {
                copy[i] = storage[i];
            }
            return copy;
        }
    }

    private final Object monitor = new Object();

    private byte[] storage = new byte[0];
    private int size;
    private int cursor;
    private long heat;
    private long threshold;
    private Mode mode = Mode.NOMINAL;
    private boolean closed;

    public ThermostaticCircuitStream(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        this.threshold = threshold;
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null) {
            throw new IllegalArgumentException("data must not be null");
        }
        if (data.length == 0) {
            throw new IllegalArgumentException("data must not be empty");
        }

        byte[] copy = new byte[data.length];
        for (int i = 0; i < data.length; i++) {
            copy[i] = data[i];
        }

        synchronized (monitor) {
            while (true) {
                if (closed) {
                    throw new IllegalStateException("stream is closed");
                }
                if ((long) copy.length > threshold) {
                    throw new IllegalArgumentException("payload exceeds threshold");
                }
                if (heat < threshold && (long) copy.length <= threshold - heat) {
                    ensureCapacityFor(copy.length);
                    for (int i = 0; i < copy.length; i++) {
                        storage[size + i] = copy[i];
                    }
                    size += copy.length;
                    heat += copy.length;
                    updateMode();
                    monitor.notifyAll();
                    return;
                }
                monitor.wait();
            }
        }
    }

    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }

        synchronized (monitor) {
            while (true) {
                if (closed) {
                    if (cursor == size) {
                        return null;
                    }
                    return consume(maxBytes);
                }
                if (cursor < size && mode == Mode.NOMINAL) {
                    return consume(maxBytes);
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
            heat = amount >= heat ? 0 : heat - amount;
            updateMode();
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
            updateMode();
            monitor.notifyAll();
        }
    }

    public void close() {
        synchronized (monitor) {
            closed = true;
            mode = Mode.CLOSED;
            monitor.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            byte[] copy = new byte[size];
            for (int i = 0; i < size; i++) {
                copy[i] = storage[i];
            }
            return new Snapshot(copy, cursor, heat, threshold, mode);
        }
    }

    private byte[] consume(int maxBytes) {
        int unread = size - cursor;
        int count = maxBytes < unread ? maxBytes : unread;
        byte[] result = new byte[count];
        for (int i = 0; i < count; i++) {
            result[i] = storage[cursor + i];
        }
        cursor += count;
        return result;
    }

    private void ensureCapacityFor(int additionalBytes) {
        long requiredLong = (long) size + additionalBytes;
        if (requiredLong > Integer.MAX_VALUE) {
            throw new IllegalStateException("stream storage capacity exceeded");
        }

        int required = (int) requiredLong;
        if (required <= storage.length) {
            return;
        }

        int newCapacity = storage.length == 0 ? 16 : storage.length;
        while (newCapacity < required) {
            if (newCapacity > Integer.MAX_VALUE / 2) {
                newCapacity = Integer.MAX_VALUE;
            } else {
                newCapacity *= 2;
            }
        }

        byte[] expanded = new byte[newCapacity];
        for (int i = 0; i < size; i++) {
            expanded[i] = storage[i];
        }
        storage = expanded;
    }

    private void updateMode() {
        mode = heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
    }
}
