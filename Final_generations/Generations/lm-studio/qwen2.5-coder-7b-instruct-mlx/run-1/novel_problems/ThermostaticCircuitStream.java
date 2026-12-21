@ThermostaticCircuitStream.ThreadSafe
public class ThermostaticCircuitStream {
    @interface ThreadSafe {}

    private byte[] storage;
    private int cursor;
    private long heat;
    private volatile long threshold;
    private String mode;
    private final Object lock;

    public ThermostaticCircuitStream(long initialThreshold) {
        if (initialThreshold <= 0) {
            throw new IllegalArgumentException("Threshold must be positive");
        }
        this.threshold = initialThreshold;
        this.storage = new byte[0];
        this.cursor = 0;
        this.heat = 0;
        this.mode = "NOMINAL";
        this.lock = new Object();
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null || data.length == 0) {
            return;
        }
        synchronized (lock) {
            while (heat + data.length > threshold || mode.equals("OVERHEATED")) {
                lock.wait();
            }
            byte[] copy = data.clone();
            heat += data.length;
            if (heat >= threshold) {
                mode = "OVERHEATED";
            } else {
                mode = "NOMINAL";
            }
            byte[] newStorage = new byte[storage.length + copy.length];
            System.arraycopy(storage, 0, newStorage, 0, storage.length);
            System.arraycopy(copy, 0, newStorage, storage.length, copy.length);
            storage = newStorage;
        }
    }

    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("Max bytes must be positive");
        }
        synchronized (lock) {
            if (mode.equals("CLOSED")) {
                return null;
            }
            while (cursor == storage.length && mode.equals("NOMINAL")) {
                lock.wait();
            }
            if (mode.equals("CLOSED") || cursor == storage.length) {
                return null;
            }
            byte[] result = new byte[Math.min(maxBytes, storage.length - cursor)];
            System.arraycopy(storage, cursor, result, 0, result.length);
            cursor += result.length;
            return result;
        }
    }

    public void cool(long amount) {
        if (amount < 0) {
            return;
        }
        synchronized (lock) {
            heat = Math.max(heat - amount, 0);
            if (heat < threshold) {
                mode = "NOMINAL";
            } else {
                mode = "OVERHEATED";
            }
            lock.notifyAll();
        }
    }

    public void setThreshold(long threshold) {
        if (threshold <= 0) {
            return;
        }
        synchronized (lock) {
            this.threshold = threshold;
            if (heat >= threshold) {
                mode = "OVERHEATED";
            } else {
                mode = "NOMINAL";
            }
            lock.notifyAll();
        }
    }

    public void close() {
        synchronized (lock) {
            mode = "CLOSED";
            lock.notifyAll();
        }
    }

    public Object snapshot() {
        synchronized (lock) {
            return new Object[] {storage.clone(), cursor, heat, threshold, mode};
        }
    }
}
