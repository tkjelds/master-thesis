@ThermostaticCircuitStream.ThreadSafe
public class ThermostaticCircuitStream {
    @interface ThreadSafe {}

    private final long[] storage;
    private int cursor = 0;
    private volatile long heat = 0;
    private volatile long threshold = 1;
    private final Object lock = new Object();
    private boolean closed = false;

    public ThermostaticCircuitStream(long heatThreshold) {
        if (heatThreshold <= 0) throw new IllegalArgumentException("Threshold must be positive");
        this.threshold = heatThreshold;
        this.storage = new long[heatThreshold];
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null || data.length == 0) throw new IllegalArgumentException("Data must not be null or empty");
        if (maxBytes <= 0) throw new IllegalArgumentException("Max bytes must be positive");

        synchronized (lock) {
            while (heat >= threshold || heat + data.length > threshold) {
                if (closed) throw new IllegalStateException("Stream is closed");
                lock.wait();
            }
        }

        synchronized (lock) {
            for (byte b : data) {
                storage[cursor++] = b;
            }
            heat += data.length;
            updateMode();
        }
    }

    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) throw new IllegalArgumentException("Max bytes must be positive");

        synchronized (lock) {
            while (cursor == 0 || heat < threshold) {
                if (closed) {
                    cursor = 0;
                    return null;
                }
                lock.wait();
            }
        }

        synchronized (lock) {
            int lengthToRead = Math.min(maxBytes, cursor);
            byte[] result = new byte[lengthToRead];
            for (int i = 0; i < lengthToRead; i++) {
                result[i] = (byte) storage[i];
            }
            System.arraycopy(storage, lengthToRead, storage, 0, cursor - lengthToRead);
            cursor -= lengthToRead;
            return result;
        }
    }

    public void cool(long amount) {
        if (amount < 0) throw new IllegalArgumentException("Amount must not be negative");

        synchronized (lock) {
            if (closed) return;
            heat = Math.max(heat - amount, 0);
            updateMode();
        }
    }

    public void setThreshold(long threshold) {
        if (threshold <= 0) throw new IllegalArgumentException("Threshold must be positive");

        synchronized (lock) {
            if (closed) return;
            this.threshold = threshold;

            // Recompute heat and mode
            heat = 0;
            for (int i = 0; i < cursor; i++) {
                heat += storage[i];
            }
            updateMode();

            lock.notifyAll();
        }
    }

    public void close() {
        synchronized (lock) {
            closed = true;
            lock.notifyAll();
        }
    }

    public String snapshot() {
        synchronized (lock) {
            return "Storage: " + Array.toString(storage) +
                   ", Cursor: " + cursor +
                   ", Heat: " + heat +
                   ", Threshold: " + threshold +
                   ", Mode: " + (heat >= threshold ? "OVERHEATED" : "NOMINAL");
        }
    }

    private void updateMode() {
        if (heat >= threshold) lock.notifyAll();
        else lock.notifyAll();
    }
}
