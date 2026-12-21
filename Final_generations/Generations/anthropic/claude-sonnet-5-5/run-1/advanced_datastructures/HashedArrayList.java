import java.lang.*;

@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}


    private static final class Node {
        Object item;
        int hash;
        int index;
        Node next;

        Node(Object item, int hash, int index) {
            this.item = item;
            this.hash = hash;
            this.index = index;
        }
    }

    // Readers-writer lock built from a monitor, wait and notifyAll.
    // Readers run in parallel; writers are exclusive and have preference.
    private final Object lock = new Object();
    private int activeReaders = 0;
    private int waitingWriters = 0;
    private boolean writing = false;

    // Guarded by the lock above.
    private Node[] seq = new Node[10];
    private Node[] table = new Node[16];
    private volatile int size = 0;

    public HashedArrayList() {
    }

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (lock) {
            while (writing || waitingWriters > 0) {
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
            while (writing || activeReaders > 0) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writing = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (lock) {
            writing = false;
            lock.notifyAll();
        }
    }

    private static int spread(Object item) {
        int h = item.hashCode();
        return h ^ (h >>> 16);
    }

    private static void checkNotNull(Object o) {
        if (o == null) {
            throw new NullPointerException("item is null");
        }
    }

    // ---- internal helpers; caller holds appropriate lock ----

    private Node find(Object item, int hash) {
        Node n = table[hash & (table.length - 1)];
        while (n != null) {
            if (n.hash == hash && (n.item == item || n.item.equals(item))) {
                return n;
            }
            n = n.next;
        }
        return null;
    }

    private void link(Node n) {
        int b = n.hash & (table.length - 1);
        n.next = table[b];
        table[b] = n;
    }

    private void unlink(Node n) {
        int b = n.hash & (table.length - 1);
        Node cur = table[b];
        Node prev = null;
        while (cur != null) {
            if (cur == n) {
                if (prev == null) {
                    table[b] = cur.next;
                } else {
                    prev.next = cur.next;
                }
                n.next = null;
                return;
            }
            prev = cur;
            cur = cur.next;
        }
    }

    private void rehashIfNeeded() {
        if (size + 1 <= table.length - (table.length >> 2)) {
            return;
        }
        Node[] nt = new Node[table.length * 2];
        int mask = nt.length - 1;
        int count = size;
        for (int i = 0; i < count; i++) {
            Node n = seq[i];
            int b = n.hash & mask;
            n.next = nt[b];
            nt[b] = n;
        }
        table = nt;
    }

    private void ensureSeqCapacity() {
        if (size == seq.length) {
            Node[] ns = new Node[seq.length * 2];
            System.arraycopy(seq, 0, ns, 0, size);
            seq = ns;
        }
    }

    private boolean insertInternal(int index, Object item, int hash) {
        if (find(item, hash) != null) {
            return false;
        }
        ensureSeqCapacity();
        rehashIfNeeded();
        int s = size;
        Node n = new Node(item, hash, index);
        if (index < s) {
            System.arraycopy(seq, index, seq, index + 1, s - index);
        }
        seq[index] = n;
        for (int i = index + 1; i <= s; i++) {
            seq[i].index = i;
        }
        link(n);
        size = s + 1;
        return true;
    }

    private Object removeInternal(int index) {
        Node n = seq[index];
        int s = size;
        unlink(n);
        System.arraycopy(seq, index + 1, seq, index, s - index - 1);
        seq[s - 1] = null;
        for (int i = index; i < s - 1; i++) {
            seq[i].index = i;
        }
        size = s - 1;
        return n.item;
    }

    // ---- public API ----

    public boolean add(T item) {
        checkNotNull(item);
        int hash = spread(item);
        acquireWrite();
        try {
            return insertInternal(size, item, hash);
        } finally {
            releaseWrite();
        }
    }

    public boolean insert(int index, T item) {
        checkNotNull(item);
        int hash = spread(item);
        acquireWrite();
        try {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("index " + index + ", size " + size);
            }
            return insertInternal(index, item, hash);
        } finally {
            releaseWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public T get(int index) {
        acquireRead();
        try {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("index " + index + ", size " + size);
            }
            return (T) seq[index].item;
        } finally {
            releaseRead();
        }
    }

    @SuppressWarnings("unchecked")
    public T set(int index, T item) {
        checkNotNull(item);
        int hash = spread(item);
        acquireWrite();
        try {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("index " + index + ", size " + size);
            }
            Node cur = seq[index];
            Node found = find(item, hash);
            if (found != null && found != cur) {
                throw new IllegalArgumentException("equal item at another index");
            }
            Object old = cur.item;
            unlink(cur);
            cur.item = item;
            cur.hash = hash;
            link(cur);
            return (T) old;
        } finally {
            releaseWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public T removeAt(int index) {
        acquireWrite();
        try {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("index " + index + ", size " + size);
            }
            return (T) removeInternal(index);
        } finally {
            releaseWrite();
        }
    }

    public boolean remove(T item) {
        checkNotNull(item);
        int hash = spread(item);
        acquireWrite();
        try {
            Node n = find(item, hash);
            if (n == null) {
                return false;
            }
            removeInternal(n.index);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean contains(T item) {
        checkNotNull(item);
        int hash = spread(item);
        acquireRead();
        try {
            return find(item, hash) != null;
        } finally {
            releaseRead();
        }
    }

    public int indexOf(T item) {
        checkNotNull(item);
        int hash = spread(item);
        acquireRead();
        try {
            Node n = find(item, hash);
            return n == null ? -1 : n.index;
        } finally {
            releaseRead();
        }
    }

    public int size() {
        return size;
    }

    public Object[] snapshot() {
        acquireRead();
        try {
            int s = size;
            Object[] out = new Object[s];
            for (int i = 0; i < s; i++) {
                out[i] = seq[i].item;
            }
            return out;
        } finally {
            releaseRead();
        }
    }
}
