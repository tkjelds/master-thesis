@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}


    private static final class Node {
        Object item;
        final int hash;
        int index;
        Node next;

        Node(Object item, int hash, int index) {
            this.item = item;
            this.hash = hash;
            this.index = index;
        }
    }

    // ---- state, guarded by the monitor-based read/write gate below ----
    private Node[] seq = new Node[16];
    private int size = 0;
    private Node[] table = new Node[16];

    // ---- readers-writer gate built from a monitor (readers run concurrently) ----
    private final Object gate = new Object();
    private int activeReaders = 0;
    private int waitingWriters = 0;
    private boolean writerActive = false;

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writerActive || waitingWriters > 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeReaders++;
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void releaseRead() {
        synchronized (gate) {
            activeReaders--;
            if (activeReaders == 0) gate.notifyAll();
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            while (writerActive || activeReaders > 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writerActive = true;
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void releaseWrite() {
        synchronized (gate) {
            writerActive = false;
            gate.notifyAll();
        }
    }

    // ---- hashing helpers ----
    private static int spread(Object item) {
        int h = item.hashCode();
        return h ^ (h >>> 16);
    }

    private Node find(Object item, int hash) {
        Node[] t = table;
        for (Node n = t[hash & (t.length - 1)]; n != null; n = n.next) {
            if (n.hash == hash && (n.item == item || n.item.equals(item))) return n;
        }
        return null;
    }

    private void linkNode(Node n) {
        int b = n.hash & (table.length - 1);
        n.next = table[b];
        table[b] = n;
    }

    private void unlinkNode(Node n) {
        int b = n.hash & (table.length - 1);
        Node prev = null;
        for (Node c = table[b]; c != null; prev = c, c = c.next) {
            if (c == n) {
                if (prev == null) table[b] = c.next;
                else prev.next = c.next;
                c.next = null;
                return;
            }
        }
    }

    private void ensureCapacityForInsert() {
        if (size == seq.length) {
            Node[] ns = new Node[seq.length * 2];
            System.arraycopy(seq, 0, ns, 0, size);
            seq = ns;
        }
        if (size + 1 > (table.length >> 1) + (table.length >> 2)) {
            Node[] nt = new Node[table.length * 2];
            Node[] old = table;
            table = nt;
            for (int i = 0; i < old.length; i++) {
                Node n = old[i];
                while (n != null) {
                    Node nx = n.next;
                    linkNode(n);
                    n = nx;
                }
            }
        }
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    // ---- public operations ----

    public boolean add(T item) {
        if (item == null) throw new NullPointerException("item");
        int h = spread(item);
        acquireWrite();
        try {
            if (find(item, h) != null) return false;
            ensureCapacityForInsert();
            Node n = new Node(item, h, size);
            seq[size++] = n;
            linkNode(n);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean insert(int index, T item) {
        if (item == null) throw new NullPointerException("item");
        int h = spread(item);
        acquireWrite();
        try {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
            }
            if (find(item, h) != null) return false;
            ensureCapacityForInsert();
            System.arraycopy(seq, index, seq, index + 1, size - index);
            Node n = new Node(item, h, index);
            seq[index] = n;
            size++;
            for (int i = index + 1; i < size; i++) seq[i].index = i;
            linkNode(n);
            return true;
        } finally {
            releaseWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public T get(int index) {
        acquireRead();
        try {
            checkIndex(index);
            return (T) seq[index].item;
        } finally {
            releaseRead();
        }
    }

    @SuppressWarnings("unchecked")
    public T set(int index, T item) {
        if (item == null) throw new NullPointerException("item");
        int h = spread(item);
        acquireWrite();
        try {
            checkIndex(index);
            Node cur = seq[index];
            Node found = find(item, h);
            if (found != null && found != cur) {
                throw new IllegalArgumentException("Equal item already present at another index");
            }
            Object old = cur.item;
            if (found == cur) {
                cur.item = item; // equal item, same hash: same bucket position
            } else {
                unlinkNode(cur);
                Node n = new Node(item, h, index);
                seq[index] = n;
                linkNode(n);
            }
            return (T) old;
        } finally {
            releaseWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public T removeAt(int index) {
        acquireWrite();
        try {
            checkIndex(index);
            Node n = seq[index];
            removeNode(n);
            return (T) n.item;
        } finally {
            releaseWrite();
        }
    }

    private void removeNode(Node n) {
        int index = n.index;
        unlinkNode(n);
        System.arraycopy(seq, index + 1, seq, index, size - index - 1);
        seq[--size] = null;
        for (int i = index; i < size; i++) seq[i].index = i;
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException("item");
        int h = spread(item);
        acquireWrite();
        try {
            Node n = find(item, h);
            if (n == null) return false;
            removeNode(n);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean contains(T item) {
        if (item == null) throw new NullPointerException("item");
        int h = spread(item);
        acquireRead();
        try {
            return find(item, h) != null;
        } finally {
            releaseRead();
        }
    }

    public int indexOf(T item) {
        if (item == null) throw new NullPointerException("item");
        int h = spread(item);
        acquireRead();
        try {
            Node n = find(item, h);
            return n == null ? -1 : n.index;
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
            Object[] out = new Object[size];
            for (int i = 0; i < size; i++) out[i] = seq[i].item;
            return out;
        } finally {
            releaseRead();
        }
    }
}
