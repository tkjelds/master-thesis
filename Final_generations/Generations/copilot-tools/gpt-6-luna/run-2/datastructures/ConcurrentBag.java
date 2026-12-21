@ConcurrentBag.ThreadSafe
public final class ConcurrentBag<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;

    private final Segment[] segments = new Segment[STRIPE_COUNT];

    public ConcurrentBag() {
        for (int i = 0; i < segments.length; i++) {
            segments[i] = new Segment();
        }
    }

    public boolean add(E value) {
        requireNonNull(value);
        Segment segment = segments[stripeIndex(value)];
        segment.gate.acquire();
        try {
            segment.ensureCapacity();
            segment.items[segment.size++] = value;
            return true;
        } finally {
            segment.gate.release();
        }
    }

    public boolean remove(Object value) {
        if (value == null) {
            return false;
        }

        Segment segment = segments[stripeIndex(value)];
        segment.gate.acquire();
        try {
            for (int i = 0; i < segment.size; i++) {
                if (segment.items[i].equals(value)) {
                    segment.items[i] = segment.items[--segment.size];
                    segment.items[segment.size] = null;
                    return true;
                }
            }
            return false;
        } finally {
            segment.gate.release();
        }
    }

    public boolean contains(Object value) {
        if (value == null) {
            return false;
        }

        Segment segment = segments[stripeIndex(value)];
        segment.gate.acquire();
        try {
            for (int i = 0; i < segment.size; i++) {
                if (segment.items[i].equals(value)) {
                    return true;
                }
            }
            return false;
        } finally {
            segment.gate.release();
        }
    }

    public long count(Object value) {
        if (value == null) {
            return 0;
        }

        Segment segment = segments[stripeIndex(value)];
        segment.gate.acquire();
        try {
            long count = 0;
            for (int i = 0; i < segment.size; i++) {
                if (segment.items[i].equals(value)) {
                    count++;
                }
            }
            return count;
        } finally {
            segment.gate.release();
        }
    }

    public long size() {
        acquireAll();
        try {
            long total = 0;
            for (Segment segment : segments) {
                total += segment.size;
            }
            return total;
        } finally {
            releaseAll();
        }
    }

    public Object[] snapshot() {
        acquireAll();
        try {
            long total = 0;
            for (Segment segment : segments) {
                total += segment.size;
            }
            if (total > Integer.MAX_VALUE) {
                throw new OutOfMemoryError("Bag is too large to snapshot");
            }

            Object[] result = new Object[(int) total];
            int index = 0;
            for (Segment segment : segments) {
                for (int i = 0; i < segment.size; i++) {
                    result[index++] = segment.items[i];
                }
            }
            return result;
        } finally {
            releaseAll();
        }
    }

    private void acquireAll() {
        int acquired = 0;
        try {
            for (; acquired < segments.length; acquired++) {
                segments[acquired].gate.acquire();
            }
        } catch (RuntimeException | Error failure) {
            for (int i = acquired - 1; i >= 0; i--) {
                segments[i].gate.release();
            }
            throw failure;
        }
    }

    private void releaseAll() {
        for (int i = segments.length - 1; i >= 0; i--) {
            segments[i].gate.release();
        }
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("Bag elements cannot be null");
        }
    }

    private static int stripeIndex(Object value) {
        int hash = value.hashCode();
        hash ^= hash >>> 16;
        return hash & (STRIPE_COUNT - 1);
    }

    private static final class Segment {
        private final Gate gate = new Gate();
        private Object[] items = new Object[8];
        private int size;

        private void ensureCapacity() {
            if (size < items.length) {
                return;
            }
            if (items.length == Integer.MAX_VALUE) {
                throw new OutOfMemoryError("Bag segment is too large");
            }

            int newCapacity = items.length <= Integer.MAX_VALUE / 2
                    ? items.length * 2
                    : Integer.MAX_VALUE;
            Object[] expanded = new Object[newCapacity];
            for (int i = 0; i < size; i++) {
                expanded[i] = items[i];
            }
            items = expanded;
        }
    }

    private static final class Gate {
        private boolean held;

        private void acquire() {
            boolean interrupted = false;
            synchronized (this) {
                while (held) {
                    try {
                        wait();
                    } catch (InterruptedException exception) {
                        interrupted = true;
                    }
                }
                held = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        private void release() {
            synchronized (this) {
                held = false;
                notifyAll();
            }
        }
    }
}
