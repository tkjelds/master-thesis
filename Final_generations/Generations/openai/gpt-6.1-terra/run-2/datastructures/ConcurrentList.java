/**
 * A linearizable, index-based concurrent list. Null elements are permitted.
 *
 * Reads and replacements may run concurrently, except when their indices map
 * to the same stripe. Structural changes are exclusive. Waiting writers are
 * preferred over new readers; individual waiter fairness is not guaranteed.
 *
 * Operations that need to wait may be interrupted and then throw
 * InterruptedException without changing the list.
 */
@ConcurrentList.ThreadSafe
public final class ConcurrentList<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private final Object gate = new Object();
    private final Object[] stripes = new Object[STRIPE_COUNT];

    private int readers;
    private int waitingWriters;
    private boolean writerActive;

    private Object[] elements;
    private volatile int size;

    public ConcurrentList() {
        elements = new Object[16];
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Object();
        }
    }

    private void acquireRead() throws InterruptedException {
        synchronized (gate) {
            while (writerActive || waitingWriters != 0) {
                gate.wait();
            }
            readers++;
        }
    }

    private void releaseRead() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void acquireWrite() throws InterruptedException {
        synchronized (gate) {
            waitingWriters++;
            try {
                while (writerActive || readers != 0) {
                    gate.wait();
                }
                writerActive = true;
            } finally {
                waitingWriters--;
                // In particular, wake readers if the last waiting writer
                // was interrupted.
                gate.notifyAll();
            }
        }
    }

    private void releaseWrite() {
        synchronized (gate) {
            writerActive = false;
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

    private Object stripeFor(int index) {
        return stripes[index % STRIPE_COUNT];
    }

    private void ensureRoom() {
        if (size < elements.length) {
            return;
        }
        if (size == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("List is too large");
        }

        int oldCapacity = elements.length;
        int newCapacity = oldCapacity + (oldCapacity >> 1) + 1;
        if (newCapacity <= oldCapacity) {
            newCapacity = Integer.MAX_VALUE;
        }

        Object[] replacement = new Object[newCapacity];
        for (int i = 0; i < size; i++) {
            replacement[i] = elements[i];
        }
        elements = replacement;
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    @SuppressWarnings("unchecked")
    public E get(int index) throws InterruptedException {
        acquireRead();
        try {
            checkElementIndex(index);
            synchronized (stripeFor(index)) {
                return (E) elements[index];
            }
        } finally {
            releaseRead();
        }
    }

    @SuppressWarnings("unchecked")
    public E set(int index, E value) throws InterruptedException {
        acquireRead();
        try {
            checkElementIndex(index);
            synchronized (stripeFor(index)) {
                E previous = (E) elements[index];
                elements[index] = value;
                return previous;
            }
        } finally {
            releaseRead();
        }
    }

    public boolean add(E value) throws InterruptedException {
        acquireWrite();
        try {
            ensureRoom();
            elements[size] = value;
            size++;
            return true;
        } finally {
            releaseWrite();
        }
    }

    public void add(int index, E value) throws InterruptedException {
        acquireWrite();
        try {
            checkPositionIndex(index);
            ensureRoom();
            for (int i = size; i > index; i--) {
                elements[i] = elements[i - 1];
            }
            elements[index] = value;
            size++;
        } finally {
            releaseWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public E remove(int index) throws InterruptedException {
        acquireWrite();
        try {
            checkElementIndex(index);
            E previous = (E) elements[index];
            int last = size - 1;
            for (int i = index; i < last; i++) {
                elements[i] = elements[i + 1];
            }
            elements[last] = null;
            size = last;
            return previous;
        } finally {
            releaseWrite();
        }
    }

    public void clear() throws InterruptedException {
        acquireWrite();
        try {
            for (int i = 0; i < size; i++) {
                elements[i] = null;
            }
            size = 0;
        } finally {
            releaseWrite();
        }
    }
}
