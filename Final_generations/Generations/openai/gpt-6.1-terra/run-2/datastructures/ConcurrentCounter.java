@ConcurrentCounter.ThreadSafe
public final class ConcurrentCounter {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private static final class Cell {
        long value;
    }

    private final Cell[] cells;

    public ConcurrentCounter() {
        this(0L);
    }

    public ConcurrentCounter(long initialValue) {
        cells = new Cell[STRIPE_COUNT];
        for (int i = 0; i < cells.length; i++) {
            cells[i] = new Cell();
        }
        cells[0].value = initialValue;
    }

    public void increment() {
        add(1L);
    }

    public void decrement() {
        add(-1L);
    }

    /**
     * Adds delta to the counter. Arithmetic wraps as for Java long values.
     */
    public void add(long delta) {
        long id = Thread.currentThread().getId();
        int index = (int) (id ^ (id >>> 32)) & (STRIPE_COUNT - 1);
        Cell cell = cells[index];
        synchronized (cell) {
            cell.value += delta;
        }
    }

    /**
     * Returns a linearizable snapshot of the counter.
     */
    public long get() {
        return snapshot(0, false);
    }

    /**
     * Atomically resets the counter to zero.
     */
    public void reset() {
        snapshot(0, true);
    }

    /**
     * Atomically returns the previous value and resets the counter to zero.
     */
    public long getAndReset() {
        return snapshot(0, true);
    }

    /*
     * Acquires cells in a fixed order. At the base case every cell is locked,
     * so the sum and optional reset are atomic with respect to all operations.
     */
    private long snapshot(int index, boolean reset) {
        if (index == cells.length) {
            long sum = 0L;
            for (int i = 0; i < cells.length; i++) {
                sum += cells[i].value;
                if (reset) {
                    cells[i].value = 0L;
                }
            }
            return sum;
        }

        synchronized (cells[index]) {
            return snapshot(index + 1, reset);
        }
    }
}
