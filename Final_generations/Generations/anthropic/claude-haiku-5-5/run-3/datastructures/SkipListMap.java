@SkipListMap.ThreadSafe
public final class SkipListMap<K extends Comparable<K>, V> {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 32;

    /*
     * Concurrency policy
     * ------------------
     * - The map is a probabilistic skip list with a sorted order defined by K's compareTo.
     * - Null keys and null values are rejected with NullPointerException.
     * - Readers (get, containsKey, size, isEmpty, firstKey, lastKey, snapshot) may run
     *   concurrently with each other. Writers (put, remove, clear, takeFirst) are exclusive.
     *   A reader/writer monitor is built from a single intrinsic lock object plus wait/notifyAll,
     *   and waits are guarded by while loops. Writers are preferred once waiting, which
     *   prevents writer starvation.
     * - Every public operation is linearizable: it takes effect atomically at a single point
     *   while holding the appropriate lock. snapshot() returns a consistent point-in-time copy.
     * - put never blocks for capacity (the map is unbounded). Operations that cannot complete
     *   immediately follow this policy: get/remove/firstKey/lastKey on a missing or empty
     *   structure return null immediately; takeFirst() blocks (via wait) until the map is
     *   non-empty or the calling thread is interrupted, in which case InterruptedException
     *   is thrown.
     */

    private final Object lock = new Object();
    private int activeReaders = 0;
    private boolean writerActive = false;
    private int waitingWriters = 0;

    private final Node<K, V> head = new Node<>(null, null, MAX_LEVEL);
    private int level = 1;
    private volatile int size = 0;
    private long seed = 0x2545F4914F6CDD1DL;

    public SkipListMap() {
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /** Inserts or replaces the mapping; returns the previous value or null if none. */
    public V put(K key, V value) {
        checkKey(key);
        if (value == null) {
            throw new NullPointerException("value");
        }
        acquireWrite();
        try {
            return putLocked(key, value);
        } finally {
            releaseWrite();
        }
    }

    /** Returns the value mapped to key, or null if absent. */
    public V get(K key) {
        checkKey(key);
        acquireRead();
        try {
            Node<K, V> c = findNode(key);
            return c == null ? null : c.value;
        } finally {
            releaseRead();
        }
    }

    /** Returns true if key is mapped. */
    public boolean containsKey(K key) {
        checkKey(key);
        acquireRead();
        try {
            return findNode(key) != null;
        } finally {
            releaseRead();
        }
    }

    /** Removes the mapping; returns the removed value or null if absent. */
    public V remove(K key) {
        checkKey(key);
        acquireWrite();
        try {
            return removeLocked(key);
        } finally {
            releaseWrite();
        }
    }

    /** Returns the number of mappings. */
    public int size() {
        acquireRead();
        try {
            return size;
        } finally {
            releaseRead();
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** Returns the smallest key, or null if empty. */
    public K firstKey() {
        acquireRead();
        try {
            Node<K, V> c = head.next[0];
            return c == null ? null : c.key;
        } finally {
            releaseRead();
        }
    }

    /** Returns the largest key, or null if empty. */
    public K lastKey() {
        acquireRead();
        try {
            Node<K, V> x = head;
            for (int i = level - 1; i >= 0; i--) {
                while (x.next[i] != null) {
                    x = x.next[i];
                }
            }
            return x == head ? null : x.key;
        } finally {
            releaseRead();
        }
    }

    /** Removes all mappings. */
    public void clear() {
        acquireWrite();
        try {
            for (int i = 0; i < MAX_LEVEL; i++) {
                head.next[i] = null;
            }
            level = 1;
            size = 0;
        } finally {
            releaseWrite();
        }
    }

    /**
     * Returns an atomic, point-in-time snapshot of all mappings in ascending key order.
     * Each element is an Entry.
     */
    public Entry<K, V>[] snapshot() {
        acquireRead();
        try {
            int n = size;
            @SuppressWarnings("unchecked")
            Entry<K, V>[] out = new Entry[n];
            int idx = 0;
            Node<K, V> c = head.next[0];
            while (c != null && idx < n) {
                out[idx++] = new Entry<>(c.key, c.value);
                c = c.next[0];
            }
            return out;
        } finally {
            releaseRead();
        }
    }

    /**
     * Blocks until the map is non-empty, then atomically removes and returns the entry
     * with the smallest key. Throws InterruptedException if the calling thread is interrupted
     * while waiting.
     */
    public Entry<K, V> takeFirst() throws InterruptedException {
        while (true) {
            acquireWrite();
            try {
                Node<K, V> c = head.next[0];
                if (c != null) {
                    Entry<K, V> e = new Entry<>(c.key, c.value);
                    removeLocked(c.key);
                    return e;
                }
            } finally {
                releaseWrite();
            }
            synchronized (lock) {
                while (size == 0) {
                    lock.wait();
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Entry type returned by snapshot() and takeFirst()
    // ------------------------------------------------------------------

    public static final class Entry<K, V> {
        private final K key;
        private final V value;

        public Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }

        public K getKey() {
            return key;
        }

        public V getValue() {
            return value;
        }
    }

    // ------------------------------------------------------------------
    // Internal structure (must be called while holding the appropriate lock)
    // ------------------------------------------------------------------

    private static final class Node<K, V> {
        final K key;
        V value;
        final Node<K, V>[] next;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int height) {
            this.key = key;
            this.value = value;
            this.next = (Node<K, V>[]) new Node[height];
        }
    }

    private static void checkKey(Object key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private Node<K, V> findNode(K key) {
        Node<K, V> x = head;
        for (int i = level - 1; i >= 0; i--) {
            Node<K, V> n = x.next[i];
            while (n != null && n.key.compareTo(key) < 0) {
                x = n;
                n = x.next[i];
            }
        }
        Node<K, V> c = x.next[0];
        if (c != null && c.key.compareTo(key) == 0) {
            return c;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private V putLocked(K key, V value) {
        Node<K, V>[] update = (Node<K, V>[]) new Node[MAX_LEVEL];
        Node<K, V> x = head;
        for (int i = level - 1; i >= 0; i--) {
            Node<K, V> n = x.next[i];
            while (n != null && n.key.compareTo(key) < 0) {
                x = n;
                n = x.next[i];
            }
            update[i] = x;
        }
        Node<K, V> c = x.next[0];
        if (c != null && c.key.compareTo(key) == 0) {
            V old = c.value;
            c.value = value;
            return old;
        }

        int r = randomLevel();
        if (r > level) {
            for (int i = level; i < r; i++) {
                update[i] = head;
            }
            level = r;
        }
        Node<K, V> node = new Node<>(key, value, r);
        for (int i = 0; i < r; i++) {
            node.next[i] = update[i].next[i];
            update[i].next[i] = node;
        }
        size = size + 1;
        return null;
    }

    @SuppressWarnings("unchecked")
    private V removeLocked(K key) {
        Node<K, V>[] update = (Node<K, V>[]) new Node[MAX_LEVEL];
        Node<K, V> x = head;
        for (int i = level - 1; i >= 0; i--) {
            Node<K, V> n = x.next[i];
            while (n != null && n.key.compareTo(key) < 0) {
                x = n;
                n = x.next[i];
            }
            update[i] = x;
        }
        Node<K, V> target = x.next[0];
        if (target == null || target.key.compareTo(key) != 0) {
            return null;
        }
        for (int i = 0; i < target.next.length; i++) {
            if (update[i].next[i] == target) {
                update[i].next[i] = target.next[i];
            }
        }
        while (level > 1 && head.next[level - 1] == null) {
            level--;
        }
        size = size - 1;
        return target.value;
    }

    private int randomLevel() {
        seed ^= seed << 13;
        seed ^= seed >>> 7;
        seed ^= seed << 17;
        int r = 1;
        while (r < MAX_LEVEL && ((seed >>> r) & 1L) == 0) {
            r++;
        }
        return r;
    }

    // ------------------------------------------------------------------
    // Reader/writer monitor built from intrinsic locks and wait/notifyAll
    // ------------------------------------------------------------------

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (lock) {
            while (writerActive || waitingWriters > 0) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeReaders++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseRead() {
        synchronized (lock) {
            activeReaders--;
            if (activeReaders == 0) {
                lock.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (lock) {
            waitingWriters++;
            while (writerActive || activeReaders > 0) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writerActive = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (lock) {
            writerActive = false;
            lock.notifyAll();
        }
    }
}
