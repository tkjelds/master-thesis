@ConcurrentCounter.ThreadSafe
public class ConcurrentCounter {
    @interface ThreadSafe {}


    private static final int STRIPES = 16;

    private static final class Cell {
        long value;
    }

    private final Cell[] cells;

    public ConcurrentCounter() {
        cells = new Cell[STRIPES];
        for (int i = 0; i < STRIPES; i++) {
            cells[i] = new Cell();
        }
    }

    private Cell pick() {
        long id = Thread.currentThread().getId();
        int h = (int) (id ^ (id >>> 16));
        h ^= (h >>> 7);
        return cells[(h & 0x7fffffff) % STRIPES];
    }

    public void increment() {
        add(1L);
    }

    public void decrement() {
        add(-1L);
    }

    public void add(long delta) {
        Cell c = pick();
        synchronized (c) {
            c.value += delta;
        }
    }

    // Linearizable read: holds all stripe locks (acquired in fixed order) while summing.
    public long get() {
        return sumFrom(0, 0L);
    }

    private long sumFrom(int i, long acc) {
        if (i == STRIPES) {
            return acc;
        }
        Cell c = cells[i];
        synchronized (c) {
            return sumFrom(i + 1, acc + c.value);
        }
    }

    // Atomically returns the current value and resets the counter to zero.
    public long getAndReset() {
        return resetFrom(0, 0L);
    }

    private long resetFrom(int i, long acc) {
        if (i == STRIPES) {
            return acc;
        }
        Cell c = cells[i];
        synchronized (c) {
            long old = c.value;
            c.value = 0L;
            return resetFrom(i + 1, acc + old);
        }
    }

    public void reset() {
        getAndReset();
    }
}
