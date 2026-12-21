/**
 * An unbounded, index-based concurrent list. Null elements are permitted.
 *
 * Operations wait uninterruptibly for access and preserve interrupt status.
 * Reads and replacements at different stripes can proceed concurrently;
 * structural changes and snapshots have exclusive access.
 *
 * get, set, size and isEmpty take O(1) time. Appending takes amortized O(1)
 * time. Indexed insertion, removal, clear and snapshot take O(n) time.
 */
@ConcurrentList.ThreadSafe
public final class ConcurrentList<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 64;

    private final Object gate = new Object();
    private final Object[] stripes = new Object[STRIPE_COUNT];
    private Object[] elements;
    private int size;

    private int readers;
    private int waitingWriters;
    private boolean writer;

    public ConcurrentList() {
        this(0);
    }

    public ConcurrentList(int initialCapacity) {
        if (initialCapacity < 0) {
            throw new IllegalArgumentException("Negative capacity");
        }
        elements = new Object[initialCapacity];
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Object();
        }
    }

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

    private void checkElementIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", size: " + size);
        }
    }

    private void checkPositionIndex(int index) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", size: " + size);
        }
    }

    private void ensureRoom() {
        if (size == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("List too large");
        }
        if (size == elements.length) {
            long grown = elements.length == 0 ? 10L : (long) elements.length * 2;
            int capacity = (int) (grown > Integer.MAX_VALUE ? Integer.MAX_VALUE : grown);
            Object[] replacement = new Object[capacity];
            for (int i = 0; i < size; i++) {
                replacement[i] = elements[i];
            }
            elements = replacement;
        }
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
        return size() == 0;
    }

    @SuppressWarnings("unchecked")
    public E get(int index) {
        readLock();
        try {
            checkElementIndex(index);
            synchronized (stripes[index % STRIPE_COUNT]) {
                return (E) elements[index];
            }
        } finally {
            readUnlock();
        }
    }

    @SuppressWarnings("unchecked")
    public E set(int index, E value) {
        readLock();
        try {
            checkElementIndex(index);
            synchronized (stripes[index % STRIPE_COUNT]) {
                E previous = (E) elements[index];
                elements[index] = value;
                return previous;
            }
        } finally {
            readUnlock();
        }
    }

    public boolean add(E value) {
        writeLock();
        try {
            ensureRoom();
            elements[size++] = value;
            return true;
        } finally {
            writeUnlock();
        }
    }

    public void add(int index, E value) {
        writeLock();
        try {
            checkPositionIndex(index);
            ensureRoom();
            for (int i = size; i > index; i--) {
                elements[i] = elements[i - 1];
            }
            elements[index] = value;
            size++;
        } finally {
            writeUnlock();
        }
    }

    @SuppressWarnings("unchecked")
    public E remove(int index) {
        writeLock();
        try {
            checkElementIndex(index);
            E previous = (E) elements[index];
            for (int i = index; i < size - 1; i++) {
                elements[i] = elements[i + 1];
            }
            elements[--size] = null;
            return previous;
        } finally {
            writeUnlock();
        }
    }

    public void clear() {
        writeLock();
        try {
            for (int i = 0; i < size; i++) {
                elements[i] = null;
            }
            size = 0;
        } finally {
            writeUnlock();
        }
    }

    public Object[] snapshot() {
        writeLock();
        try {
            Object[] result = new Object[size];
            for (int i = 0; i < size; i++) {
                result[i] = elements[i];
            }
            return result;
        } finally {
            writeUnlock();
        }
    }
}
