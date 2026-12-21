@HashedLinkedList.ThreadSafe
public final class HashedLinkedList<T> {
    @interface ThreadSafe {}


    private static final int STRIPE_COUNT = 64;
    private static final int INITIAL_CAPACITY = 64;

    private static final class Node<E> {
        E item;
        int hash;
        Node<E> prev;
        Node<E> next;
        Node<E> hashNext;

        Node(E item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    // Guards the sequence structure (head, tail, size, node links) and serializes
    // all mutations. Lock order: listLock -> stripe locks (ascending stripe index).
    private final Object listLock = new Object();

    // Striped monitors guarding hash-bucket chains. Stripe of bucket b is b & (STRIPE_COUNT - 1).
    private final Object[] stripeLocks = new Object[STRIPE_COUNT];

    // Replaced only while holding all stripe locks (during growth); read volatilely by lock-free-of-list readers.
    private volatile Node<T>[] table;

    private Node<T> head;
    private Node<T> tail;
    private int size;

    // Policy: no operation blocks. Duplicate insertion returns false, removeFirst/removeLast on an
    // empty list throw IllegalStateException immediately, and invalid indices throw before mutation.

    public HashedLinkedList() {
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripeLocks[i] = new Object();
        }
        table = newNodeArray(INITIAL_CAPACITY);
    }

    public boolean add(T item) {
        checkNotNull(item);
        int h = hashOf(item);
        synchronized (listLock) {
            if (findNode(item, h) != null) {
                return false;
            }
            Node<T> n = new Node<>(item, h);
            maybeGrowLocked();
            linkLast(n);
            hashLink(n);
            return true;
        }
    }

    public boolean addFirst(T item) {
        checkNotNull(item);
        int h = hashOf(item);
        synchronized (listLock) {
            if (findNode(item, h) != null) {
                return false;
            }
            Node<T> n = new Node<>(item, h);
            maybeGrowLocked();
            linkFirst(n);
            hashLink(n);
            return true;
        }
    }

    public boolean insert(int index, T item) {
        checkNotNull(item);
        int h = hashOf(item);
        synchronized (listLock) {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("index " + index + " not in [0," + size + "]");
            }
            if (findNode(item, h) != null) {
                return false;
            }
            Node<T> n = new Node<>(item, h);
            maybeGrowLocked();
            if (index == size) {
                linkLast(n);
            } else if (index == 0) {
                linkFirst(n);
            } else {
                linkBefore(nodeAt(index), n);
            }
            hashLink(n);
            return true;
        }
    }

    public T get(int index) {
        synchronized (listLock) {
            checkIndex(index);
            return nodeAt(index).item;
        }
    }

    public T set(int index, T item) {
        checkNotNull(item);
        int h = hashOf(item);
        synchronized (listLock) {
            checkIndex(index);
            Node<T> n = nodeAt(index);
            Node<T> existing = findNode(item, h);
            if (existing != null && existing != n) {
                throw new IllegalArgumentException("equal item already present at another position");
            }
            T old = n.item;
            moveNode(n, item, h);
            return old;
        }
    }

    public T removeAt(int index) {
        synchronized (listLock) {
            checkIndex(index);
            Node<T> n = nodeAt(index);
            T item = n.item;
            hashUnlink(n);
            unlinkNode(n);
            return item;
        }
    }

    public boolean remove(T item) {
        checkNotNull(item);
        int h = hashOf(item);
        synchronized (listLock) {
            Node<T> n = findNode(item, h);
            if (n == null) {
                return false;
            }
            hashUnlink(n);
            unlinkNode(n);
            return true;
        }
    }

    public T removeFirst() {
        synchronized (listLock) {
            if (head == null) {
                throw new IllegalStateException("list is empty");
            }
            Node<T> n = head;
            T item = n.item;
            hashUnlink(n);
            unlinkNode(n);
            return item;
        }
    }

    public T removeLast() {
        synchronized (listLock) {
            if (tail == null) {
                throw new IllegalStateException("list is empty");
            }
            Node<T> n = tail;
            T item = n.item;
            hashUnlink(n);
            unlinkNode(n);
            return item;
        }
    }

    public boolean contains(T item) {
        checkNotNull(item);
        return findNode(item, hashOf(item)) != null;
    }

    public int size() {
        synchronized (listLock) {
            return size;
        }
    }

    public Object[] snapshot() {
        synchronized (listLock) {
            Object[] result = new Object[size];
            int i = 0;
            for (Node<T> n = head; n != null; n = n.next) {
                result[i++] = n.item;
            }
            return result;
        }
    }

    // ---------------- Sequence helpers (caller holds listLock) ----------------

    private void checkIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index " + index + " not in [0," + size + ")");
        }
    }

    private Node<T> nodeAt(int index) {
        if (index < (size >> 1)) {
            Node<T> n = head;
            for (int i = 0; i < index; i++) {
                n = n.next;
            }
            return n;
        } else {
            Node<T> n = tail;
            for (int i = size - 1; i > index; i--) {
                n = n.prev;
            }
            return n;
        }
    }

    private void linkLast(Node<T> n) {
        n.prev = tail;
        n.next = null;
        if (tail != null) {
            tail.next = n;
        } else {
            head = n;
        }
        tail = n;
        size++;
    }

    private void linkFirst(Node<T> n) {
        n.next = head;
        n.prev = null;
        if (head != null) {
            head.prev = n;
        } else {
            tail = n;
        }
        head = n;
        size++;
    }

    private void linkBefore(Node<T> at, Node<T> n) {
        n.next = at;
        n.prev = at.prev;
        if (at.prev != null) {
            at.prev.next = n;
        } else {
            head = n;
        }
        at.prev = n;
        size++;
    }

    private void unlinkNode(Node<T> n) {
        if (n.prev != null) {
            n.prev.next = n.next;
        } else {
            head = n.next;
        }
        if (n.next != null) {
            n.next.prev = n.prev;
        } else {
            tail = n.prev;
        }
        n.prev = null;
        n.next = null;
        size--;
    }

    // ---------------- Hash table helpers ----------------

    private static void checkNotNull(Object o) {
        if (o == null) {
            throw new NullPointerException("null items are not permitted");
        }
    }

    private static int spread(int h) {
        h ^= (h >>> 16);
        h *= 0x85ebca6b;
        h ^= (h >>> 13);
        return h;
    }

    private static int hashOf(Object item) {
        return spread(item.hashCode());
    }

    private static int stripeIndex(int bucket) {
        return bucket & (STRIPE_COUNT - 1);
    }

    @SuppressWarnings("unchecked")
    private static <E> Node<E>[] newNodeArray(int n) {
        return (Node<E>[]) new Node[n];
    }

    // Looks up the node equal to key. Acquires only the relevant stripe lock.
    private Node<T> findNode(Object key, int h) {
        while (true) {
            Node<T>[] t = table;
            int idx = h & (t.length - 1);
            synchronized (stripeLocks[stripeIndex(idx)]) {
                if (t != table) {
                    continue; // table was replaced by a growth; retry with the new table
                }
                for (Node<T> n = t[idx]; n != null; n = n.hashNext) {
                    if (n.hash == h && key.equals(n.item)) {
                        return n;
                    }
                }
                return null;
            }
        }
    }

    // Caller holds listLock; table is stable for the duration.
    private void hashLink(Node<T> n) {
        Node<T>[] t = table;
        int idx = n.hash & (t.length - 1);
        synchronized (stripeLocks[stripeIndex(idx)]) {
            linkRaw(t, n);
        }
    }

    // Caller holds listLock; table is stable for the duration.
    private void hashUnlink(Node<T> n) {
        Node<T>[] t = table;
        int idx = n.hash & (t.length - 1);
        synchronized (stripeLocks[stripeIndex(idx)]) {
            unlinkRaw(t, n);
        }
    }

    // Changes a retained node's item and hash, keeping the node itself in place.
    // Both the old and new bucket stripes are held (ascending order) so the change is atomic to readers.
    private void moveNode(Node<T> n, T item, int h) {
        Node<T>[] t = table;
        int oldStripe = stripeIndex(n.hash & (t.length - 1));
        int newStripe = stripeIndex(h & (t.length - 1));
        int lo = Math.min(oldStripe, newStripe);
        int hi = Math.max(oldStripe, newStripe);
        synchronized (stripeLocks[lo]) {
            synchronized (stripeLocks[hi]) {
                unlinkRaw(t, n);
                n.item = item;
                n.hash = h;
                linkRaw(t, n);
            }
        }
    }

    // No locking: caller must hold the appropriate stripe lock(s).
    private static <E> void linkRaw(Node<E>[] t, Node<E> n) {
        int idx = n.hash & (t.length - 1);
        n.hashNext = t[idx];
        t[idx] = n;
    }

    // No locking: caller must hold the appropriate stripe lock(s).
    private static <E> void unlinkRaw(Node<E>[] t, Node<E> n) {
        int idx = n.hash & (t.length - 1);
        if (t[idx] == n) {
            t[idx] = n.hashNext;
        } else {
            Node<E> p = t[idx];
            while (p.hashNext != n) {
                p = p.hashNext;
            }
            p.hashNext = n.hashNext;
        }
        n.hashNext = null;
    }

    // Caller holds listLock. Grows when the load factor would exceed 3/4 after one more insertion.
    private void maybeGrowLocked() {
        if (size + 1 > (table.length * 3) / 4) {
            lockAllStripesAndResize(0);
        }
    }

    private void lockAllStripesAndResize(int i) {
        if (i == STRIPE_COUNT) {
            doResize();
            return;
        }
        synchronized (stripeLocks[i]) {
            lockAllStripesAndResize(i + 1);
        }
    }

    // Called with all stripe locks held. Re-links existing nodes; node identity is preserved.
    private void doResize() {
        Node<T>[] old = table;
        Node<T>[] nt = newNodeArray(old.length * 2);
        for (int j = 0; j < old.length; j++) {
            Node<T> n = old[j];
            while (n != null) {
                Node<T> next = n.hashNext;
                linkRaw(nt, n);
                n = next;
            }
        }
        table = nt;
    }
}
