/**
 * A linearizable, dynamically sized list. Null elements are permitted.
 *
 * Indexed operations throw IndexOutOfBoundsException for invalid indices.
 * The list is unbounded except by array-size and memory limits. Lock waits
 * are uninterruptible; an interrupted thread has its interrupt status restored.
 *
 * Reads and replacements at different stripes may proceed concurrently.
 * Structural changes and snapshots exclude other operations.
 */
@ConcurrentList.ThreadSafe
public final class ConcurrentList<E> {
    @interface ThreadSafe {}

    private static final int INITIAL_CAPACITY = 16;
    private static final int STRIPE_COUNT = 64;
    private static final int MAX_CAPACITY = 2147483639;

    private final Object gate = new Object();
    private final Object[] stripes = new Object[STRIPE_COUNT];

    private int readers;
    private int waitingWriters;
    private boolean writer;

    private Object[] elements = new Object[INITIAL_CAPACITY];
    private int size;

    public ConcurrentList() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Object();
        }
    }

    private void lockRead() {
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

    private void unlockRead() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void lockWrite() {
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

    private void unlockWrite() {
        synchronized (gate) {
            writer = false;
            gate.notifyAll();
        }
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException();
        }
    }

    private void checkPositionIndex(int index) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException();
        }
    }

    private void ensureRoomForOne() {
        if (size == MAX_CAPACITY) {
            throw new OutOfMemoryError("List capacity exceeded");
        }
        if (size < elements.length) {
            return;
        }

        long candidate = (long) elements.length + (elements.length >> 1) + 1;
        int newCapacity = candidate > MAX_CAPACITY
                ? MAX_CAPACITY : (int) candidate;
        Object[] replacement = new Object[newCapacity];
        for (int i = 0; i < size; i++) {
            replacement[i] = elements[i];
        }
        elements = replacement;
    }

    public int size() {
        lockRead();
        try {
            return size;
        } finally {
            unlockRead();
        }
    }

    public boolean isEmpty() {
        lockRead();
        try {
            return size == 0;
        } finally {
            unlockRead();
        }
    }

    @SuppressWarnings("unchecked")
    public E get(int index) {
        lockRead();
        try {
            checkElementIndex(index);
            synchronized (stripes[index & (STRIPE_COUNT - 1)]) {
                return (E) elements[index];
            }
        } finally {
            unlockRead();
        }
    }

    @SuppressWarnings("unchecked")
    public E set(int index, E element) {
        lockRead();
        try {
            checkElementIndex(index);
            synchronized (stripes[index & (STRIPE_COUNT - 1)]) {
                E previous = (E) elements[index];
                elements[index] = element;
                return previous;
            }
        } finally {
            unlockRead();
        }
    }

    public boolean add(E element) {
        lockWrite();
        try {
            ensureRoomForOne();
            elements[size] = element;
            size++;
            return true;
        } finally {
            unlockWrite();
        }
    }

    public void add(int index, E element) {
        lockWrite();
        try {
            checkPositionIndex(index);
            ensureRoomForOne();
            for (int i = size; i > index; i--) {
                elements[i] = elements[i - 1];
            }
            elements[index] = element;
            size++;
        } finally {
            unlockWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public E remove(int index) {
        lockWrite();
        try {
            checkElementIndex(index);
            E previous = (E) elements[index];
            for (int i = index; i < size - 1; i++) {
                elements[i] = elements[i + 1];
            }
            elements[--size] = null;
            return previous;
        } finally {
            unlockWrite();
        }
    }

    public void clear() {
        lockWrite();
        try {
            for (int i = 0; i < size; i++) {
                elements[i] = null;
            }
            size = 0;
        } finally {
            unlockWrite();
        }
    }

    /**
     * Returns an independent array representing one atomic list state.
     */
    public Object[] snapshot() {
        lockWrite();
        try {
            Object[] result = new Object[size];
            for (int i = 0; i < size; i++) {
                result[i] = elements[i];
            }
            return result;
        } finally {
            unlockWrite();
        }
    }

    public Object[] toArray() {
        return snapshot();
    }
}
