@ConcurrentCounter.ThreadSafe
public final class ConcurrentCounter {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 64;

    private static final int READ = 0;
    private static final int GET_AND_ADD = 1;
    private static final int GET_AND_SET = 2;

    private static final class Cell {
        long value;
    }

    /*
     * A fresh identity supplies a stripe choice without a shared selector lock.
     */
    private static final class Probe {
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

    /*
     * Arithmetic wraps according to Java long arithmetic.
     * Updates that do not return a value lock only one stripe.
     */
    public void add(long delta) {
        int hash = new Probe().hashCode();
        hash ^= hash >>> 16;
        Cell cell = cells[hash & (STRIPE_COUNT - 1)];
        synchronized (cell) {
            cell.value += delta;
        }
    }

    public void increment() {
        add(1L);
    }

    public void decrement() {
        add(-1L);
    }

    public long get() {
        return withAllCells(0, READ, 0L);
    }

    public long getAndAdd(long delta) {
        return withAllCells(0, GET_AND_ADD, delta);
    }

    public long addAndGet(long delta) {
        return getAndAdd(delta) + delta;
    }

    public long getAndIncrement() {
        return getAndAdd(1L);
    }

    public long incrementAndGet() {
        return addAndGet(1L);
    }

    public long getAndDecrement() {
        return getAndAdd(-1L);
    }

    public long decrementAndGet() {
        return addAndGet(-1L);
    }

    public long getAndSet(long value) {
        return withAllCells(0, GET_AND_SET, value);
    }

    public void set(long value) {
        getAndSet(value);
    }

    public void reset() {
        set(0L);
    }

    /*
     * Snapshot and compound operations acquire every stripe in index order.
     * Ordinary updates never acquire more than one stripe.
     */
    private long withAllCells(int index, int operation, long argument) {
        if (index < cells.length) {
            synchronized (cells[index]) {
                return withAllCells(index + 1, operation, argument);
            }
        }

        long previous = 0L;
        for (int i = 0; i < cells.length; i++) {
            previous += cells[i].value;
        }

        if (operation == GET_AND_ADD) {
            cells[0].value += argument;
        } else if (operation == GET_AND_SET) {
            cells[0].value = argument;
            for (int i = 1; i < cells.length; i++) {
                cells[i].value = 0L;
            }
        }

        return previous;
    }
}
