@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}


    // ---------- Internal node: serves both as list link and hash-chain link ----------
    private static final class Node<T> {
        T item;
        final int hash;          // hash of item, cached (item's hash is stable while retained)
        Node<T> prev;
        Node<T> next;
        Node<T> hashNext;        // bucket chain link

        Node(T item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    // ---------- Lock: monitor-based readers-writer lock ----------
    // Readers (get, contains, size, snapshot) share access; writers are exclusive.
    // Waiting writers block new readers so writers are not starved.
    // All waits are guarded by while loops; no busy-waiting or sleeping is used.
    private final Object rwLock = new Object();
    private int activeReaders;
    private boolean writerActive;
    private int writersWaiting;

    // ---------- List state (guarded by the lock above) ----------
    private Node<T> head;
    private Node<T> tail;
    private int size;

    // ---------- Hash table state (guarded by the lock above) ----------
    private static final int INITIAL_CAPACITY = 16;
    private Node<T>[] table;
    private int hashCount;

    @SuppressWarnings("unchecked")
    public HashedLinkedList() {
        table = (Node<T>[]) new Node[INITIAL_CAPACITY];
    }

    // =====================================================================
    // Public API
    // =====================================================================

    public boolean add(T item) {
        requireNonNull(item);
        int h = hashOf(item);
        acquireWrite();
        try {
            if (findNode(item, h) != null) {
                return false;
            }
            Node<T> n = new Node<>(item, h);
            hashInsert(n);
            linkLast(n);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean addFirst(T item) {
        requireNonNull(item);
        int h = hashOf(item);
        acquireWrite();
        try {
            if (findNode(item, h) != null) {
                return false;
            }
            Node<T> n = new Node<>(item, h);
            hashInsert(n);
            linkFirst(n);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean insert(int index, T item) {
        requireNonNull(item);
        int h = hashOf(item);
        acquireWrite();
        try {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("index " + index + " not in [0, " + size + "]");
            }
            if (findNode(item, h) != null) {
                return false;
            }
            Node<T> n = new Node<>(item, h);
            hashInsert(n);
            if (index == size) {
                linkLast(n);
            } else if (index == 0) {
                linkFirst(n);
            } else {
                linkBefore(nodeAt(index), n);
            }
            return true;
        } finally {
            releaseWrite();
        }
    }

    public T get(int index) {
        acquireRead();
        try {
            checkIndex(index);
            return nodeAt(index).item;
        } finally {
            releaseRead();
        }
    }

    public T set(int index, T item) {
        requireNonNull(item);
        int h = hashOf(item);
        acquireWrite();
        try {
            checkIndex(index);
            Node<T> target = nodeAt(index);
            Node<T> existing = findNode(item, h);
            if (existing != null && existing != target) {
                throw new IllegalArgumentException("an equal item already exists at another position");
            }
            T previous = target.item;
            // Re-key the node in the hash table under the new representative.
            hashRemove(target);
            target.item = item;
            hashInsertWithHash(target, h);
            return previous;
        } finally {
            releaseWrite();
        }
    }

    public T removeAt(int index) {
        acquireWrite();
        try {
            checkIndex(index);
            Node<T> n = nodeAt(index);
            unlinkNode(n);
            hashRemove(n);
            T item = n.item;
            n.item = null;
            return item;
        } finally {
            releaseWrite();
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        int h = hashOf(item);
        acquireWrite();
        try {
            Node<T> n = findNode(item, h);
            if (n == null) {
                return false;
            }
            unlinkNode(n);
            hashRemove(n);
            n.item = null;
            return true;
        } finally {
            releaseWrite();
        }
    }

    public T removeFirst() {
        acquireWrite();
        try {
            if (size == 0) {
                throw new IllegalStateException("list is empty");
            }
            Node<T> n = head;
            unlinkNode(n);
            hashRemove(n);
            T item = n.item;
            n.item = null;
            return item;
        } finally {
            releaseWrite();
        }
    }

    public T removeLast() {
        acquireWrite();
        try {
            if (size == 0) {
                throw new IllegalStateException("list is empty");
            }
            Node<T> n = tail;
            unlinkNode(n);
            hashRemove(n);
            T item = n.item;
            n.item = null;
            return item;
        } finally {
            releaseWrite();
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        int h = hashOf(item);
        acquireRead();
        try {
            return findNode(item, h) != null;
        } finally {
            releaseRead();
        }
    }

    public int size() {
        acquireRead();
        try {
            return size;
        } finally {
            releaseRead();
        }
    }

    public Object[] snapshot() {
        acquireRead();
        try {
            Object[] result = new Object[size];
            int i = 0;
            for (Node<T> n = head; n != null; n = n.next) {
                result[i++] = n.item;
            }
            return result;
        } finally {
            releaseRead();
        }
    }

    // =====================================================================
    // Readers-writer lock
    // =====================================================================

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (rwLock) {
            while (writerActive || writersWaiting > 0) {
                try {
                    rwLock.wait();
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
        synchronized (rwLock) {
            activeReaders--;
            if (activeReaders == 0) {
                rwLock.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (rwLock) {
            writersWaiting++;
            while (writerActive || activeReaders > 0) {
                try {
                    rwLock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            writersWaiting--;
            writerActive = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (rwLock) {
            writerActive = false;
            rwLock.notifyAll();
        }
    }

    // =====================================================================
    // Helpers (caller must hold the appropriate lock)
    // =====================================================================

    private static void requireNonNull(Object item) {
        if (item == null) {
            throw new NullPointerException("null items are not permitted");
        }
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index " + index + " not in [0, " + size + ")");
        }
    }

    private static int hashOf(Object item) {
        int h = item.hashCode();
        return h ^ (h >>> 16);
    }

    private int bucketIndex(int hash) {
        return hash & (table.length - 1);
    }

    private Node<T> findNode(T item, int hash) {
        for (Node<T> n = table[bucketIndex(hash)]; n != null; n = n.hashNext) {
            if (n.hash == hash && item.equals(n.item)) {
                return n;
            }
        }
        return null;
    }

    private void hashInsert(Node<T> n) {
        if (hashCount + 1 > table.length * 3 / 4) {
            resize(table.length * 2);
        }
        hashInsertWithHash(n, n.hash);
    }

    // Inserts node into the bucket for the given hash (no duplicate check).
    private void hashInsertWithHash(Node<T> n, int hash) {
        if (hashCount + 1 > table.length * 3 / 4) {
            resize(table.length * 2);
        }
        int idx = hashBucket(hash);
        n.hashNext = table[idx];
        table[idx] = n;
        hashCount++;
    }

    private int hashBucket(int hash) {
        return hash & (table.length - 1);
    }

    private void hashRemove(Node<T> n) {
        int idx = hashBucket(n.hash);
        Node<T> prev = null;
        for (Node<T> cur = table[idx]; cur != null; prev = cur, cur = cur.hashNext) {
            if (cur == n) {
                if (prev == null) {
                    table[idx] = cur.hashNext;
                } else {
                    prev.hashNext = cur.hashNext;
                }
                n.hashNext = null;
                hashCount--;
                return;
            }
        }
    }

    // Rehash by relinking existing nodes; node identity is preserved.
    @SuppressWarnings("unchecked")
    private void resize(int newCapacity) {
        Node<T>[] old = table;
        Node<T>[] fresh = (Node<T>[]) new Node[newCapacity];
        for (Node<T> bucket : old) {
            Node<T> n = bucket;
            while (n != null) {
                Node<T> next = n.hashNext;
                int idx = n.hash & (newCapacity - 1);
                n.hashNext = fresh[idx];
                fresh[idx] = n;
                n = next;
            }
        }
        table = fresh;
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

    private void linkFirst(Node<T> n) {
        n.prev = null;
        n.next = head;
        if (head == null) {
            tail = n;
        } else {
            head.prev = n;
        }
        head = n;
        size++;
    }

    private void linkLast(Node<T> n) {
        n.next = null;
        n.prev = tail;
        if (tail == null) {
            head = n;
        } else {
            tail.next = n;
        }
        tail = n;
        size++;
    }

    // Links n immediately before 'at' (at must be non-null and in the list).
    private void linkBefore(Node<T> at, Node<T> n) {
        n.next = at;
        n.prev = at.prev;
        if (at.prev == null) {
            head = n;
        } else {
            at.prev.next = n;
        }
        at.prev = n;
        size++;
    }

    private void unlinkNode(Node<T> n) {
        if (n.prev == null) {
            head = n.next;
        } else {
            n.prev.next = n.next;
        }
        if (n.next == null) {
            tail = n.prev;
        } else {
            n.next.prev = n.prev;
        }
        n.prev = null;
        n.next = null;
        size--;
    }
}
