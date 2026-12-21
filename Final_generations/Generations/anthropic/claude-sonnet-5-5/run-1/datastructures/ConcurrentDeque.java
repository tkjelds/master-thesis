@ConcurrentDeque.ThreadSafe
public class ConcurrentDeque<E> {
    @interface ThreadSafe {}


    // Deque order (front -> back):
    //   front[fSize-1], ..., front[0], back[0], ..., back[bSize-1]
    // The front end is guarded by frontLock, the back end by backLock.
    // Lock order is always: signal -> frontLock -> backLock.
    private final Object frontLock = new Object();
    private final Object backLock = new Object();
    private final Object signal = new Object();

    private Object[] front = new Object[16];
    private Object[] back = new Object[16];
    private int fSize = 0;
    private int bSize = 0;

    private volatile int waiters = 0;

    public ConcurrentDeque() {
    }

    // ---------- insertion (unbounded, never blocks) ----------

    public void addFirst(E e) {
        if (e == null) throw new NullPointerException();
        synchronized (frontLock) {
            if (fSize == front.length) front = grow(front);
            front[fSize++] = e;
        }
        signalIfWaiting();
    }

    public void addLast(E e) {
        if (e == null) throw new NullPointerException();
        synchronized (backLock) {
            if (bSize == back.length) back = grow(back);
            back[bSize++] = e;
        }
        signalIfWaiting();
    }

    // ---------- non-blocking removal (null if empty) ----------

    @SuppressWarnings("unchecked")
    public E pollFirst() {
        synchronized (frontLock) {
            if (fSize > 0) {
                Object r = front[--fSize];
                front[fSize] = null;
                return (E) r;
            }
            synchronized (backLock) {
                if (bSize == 0) return null;
                Object result = back[0];
                int move = (bSize - 1) / 2;
                if (front.length < move) front = new Object[move + 16];
                // push back[move] ... back[1] so that back[1] ends on top
                for (int i = move; i >= 1; i--) {
                    front[fSize++] = back[i];
                }
                int remaining = bSize - move - 1;
                System.arraycopy(back, move + 1, back, 0, remaining);
                for (int i = remaining; i < bSize; i++) back[i] = null;
                bSize = remaining;
                return (E) result;
            }
        }
    }

    @SuppressWarnings("unchecked")
    public E pollLast() {
        synchronized (backLock) {
            if (bSize > 0) {
                Object r = back[--bSize];
                back[bSize] = null;
                return (E) r;
            }
        }
        synchronized (frontLock) {
            synchronized (backLock) {
                if (bSize > 0) {
                    Object r = back[--bSize];
                    back[bSize] = null;
                    return (E) r;
                }
                if (fSize == 0) return null;
                Object result = front[0];
                int move = (fSize - 1) / 2;
                if (back.length < move) back = new Object[move + 16];
                for (int i = move; i >= 1; i--) {
                    back[bSize++] = front[i];
                }
                int remaining = fSize - move - 1;
                System.arraycopy(front, move + 1, front, 0, remaining);
                for (int i = remaining; i < fSize; i++) front[i] = null;
                fSize = remaining;
                return (E) result;
            }
        }
    }

    // ---------- blocking removal (waits while empty) ----------

    public E takeFirst() throws InterruptedException {
        synchronized (signal) {
            waiters++;
            try {
                while (true) {
                    E e = pollFirst();
                    if (e != null) return e;
                    signal.wait();
                }
            } finally {
                waiters--;
            }
        }
    }

    public E takeLast() throws InterruptedException {
        synchronized (signal) {
            waiters++;
            try {
                while (true) {
                    E e = pollLast();
                    if (e != null) return e;
                    signal.wait();
                }
            } finally {
                waiters--;
            }
        }
    }

    // ---------- inspection ----------

    @SuppressWarnings("unchecked")
    public E peekFirst() {
        synchronized (frontLock) {
            if (fSize > 0) return (E) front[fSize - 1];
            synchronized (backLock) {
                return bSize > 0 ? (E) back[0] : null;
            }
        }
    }

    @SuppressWarnings("unchecked")
    public E peekLast() {
        synchronized (backLock) {
            if (bSize > 0) return (E) back[bSize - 1];
        }
        synchronized (frontLock) {
            synchronized (backLock) {
                if (bSize > 0) return (E) back[bSize - 1];
                return fSize > 0 ? (E) front[0] : null;
            }
        }
    }

    public int size() {
        synchronized (frontLock) {
            synchronized (backLock) {
                return fSize + bSize;
            }
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    // ---------- helpers ----------

    private void signalIfWaiting() {
        if (waiters > 0) {
            synchronized (signal) {
                signal.notifyAll();
            }
        }
    }

    private static Object[] grow(Object[] a) {
        Object[] n = new Object[a.length * 2];
        System.arraycopy(a, 0, n, 0, a.length);
        return n;
    }
}
