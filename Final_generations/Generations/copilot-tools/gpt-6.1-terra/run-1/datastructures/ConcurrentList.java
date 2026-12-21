/**
 * A dynamically sized, thread-safe list. Null elements are permitted.
 * Invalid indices throw IndexOutOfBoundsException; exceeding the maximum
 * size throws IllegalStateException.
 *
 * Operations wait for internal locks. Interrupted waiters continue waiting
 * and restore their interrupt status after acquiring the lock. Writers are
 * preferred over new readers, but individual waiter fairness is not guaranteed.
 */
@ConcurrentList.ThreadSafe
public final class ConcurrentList<E> {
    @interface ThreadSafe {}

    private static final int SEGMENT_SHIFT = 6;
    private static final int SEGMENT_SIZE = 1 << SEGMENT_SHIFT;
    private static final int SEGMENT_MASK = SEGMENT_SIZE - 1;

    private final Object gate = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writer;

    private Object[][] segments = new Object[1][];
    private int size;

    private void readLock() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writer || waitingWriters != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException ex) {
                    interrupted = true;
                }
            }
            readers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void readUnlock() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void writeLock() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            try {
                while (writer || readers != 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException ex) {
                        interrupted = true;
                    }
                }
                writer = true;
            } finally {
                waitingWriters--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void writeUnlock() {
        synchronized (gate) {
            writer = false;
            gate.notifyAll();
        }
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", size: " + size);
        }
    }

    private void checkPosition(int index) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", size: " + size);
        }
    }

    private void ensureSlot(int index) {
        int segmentIndex = index >>> SEGMENT_SHIFT;
        if (segmentIndex >= segments.length) {
            int newLength = segments.length * 2;
            if (newLength <= segmentIndex) {
                newLength = segmentIndex + 1;
            }
            Object[][] expanded = new Object[newLength][];
            for (int i = 0; i < segments.length; i++) {
                expanded[i] = segments[i];
            }
            segments = expanded;
        }
        if (segments[segmentIndex] == null) {
            segments[segmentIndex] = new Object[SEGMENT_SIZE];
        }
    }

    private Object elementAt(int index) {
        return segments[index >>> SEGMENT_SHIFT][index & SEGMENT_MASK];
    }

    private void putElement(int index, Object value) {
        segments[index >>> SEGMENT_SHIFT][index & SEGMENT_MASK] = value;
    }

    public int size() {
        readLock();
        try {
            return size;
        } finally {
            readUnlock();
        }
    }

    public boolean isEmpty() {
        readLock();
        try {
            return size == 0;
        } finally {
            readUnlock();
        }
    }

    @SuppressWarnings("unchecked")
    public E get(int index) {
        readLock();
        try {
            checkIndex(index);
            Object[] segment = segments[index >>> SEGMENT_SHIFT];
            synchronized (segment) {
                return (E) segment[index & SEGMENT_MASK];
            }
        } finally {
            readUnlock();
        }
    }

    @SuppressWarnings("unchecked")
    public E set(int index, E value) {
        readLock();
        try {
            checkIndex(index);
            Object[] segment = segments[index >>> SEGMENT_SHIFT];
            synchronized (segment) {
                int offset = index & SEGMENT_MASK;
                E previous = (E) segment[offset];
                segment[offset] = value;
                return previous;
            }
        } finally {
            readUnlock();
        }
    }

    public boolean add(E value) {
        writeLock();
        try {
            if (size == Integer.MAX_VALUE) {
                throw new IllegalStateException("List is too large");
            }
            ensureSlot(size);
            putElement(size, value);
            size++;
            return true;
        } finally {
            writeUnlock();
        }
    }

    public void add(int index, E value) {
        writeLock();
        try {
            checkPosition(index);
            if (size == Integer.MAX_VALUE) {
                throw new IllegalStateException("List is too large");
            }
            ensureSlot(size);
            for (int i = size; i > index; i--) {
                putElement(i, elementAt(i - 1));
            }
            putElement(index, value);
            size++;
        } finally {
            writeUnlock();
        }
    }

    @SuppressWarnings("unchecked")
    public E remove(int index) {
        writeLock();
        try {
            checkIndex(index);
            E previous = (E) elementAt(index);
            for (int i = index; i < size - 1; i++) {
                putElement(i, elementAt(i + 1));
            }
            putElement(size - 1, null);
            size--;
            return previous;
        } finally {
            writeUnlock();
        }
    }

    public void clear() {
        writeLock();
        try {
            segments = new Object[1][];
            size = 0;
        } finally {
            writeUnlock();
        }
    }

    /** Returns an independent, atomic snapshot in list order. */
    public Object[] snapshot() {
        writeLock();
        try {
            Object[] result = new Object[size];
            for (int i = 0; i < size; i++) {
                result[i] = elementAt(i);
            }
            return result;
        } finally {
            writeUnlock();
        }
    }
}
