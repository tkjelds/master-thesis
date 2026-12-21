@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}


    private static final class Node {
        Object item;
        int hash;
        int index;
        Node next; // bucket chain

        Node(Object item, int hash, int index) {
            this.item = item;
            this.hash = hash;
            this.index = index;
        }
    }

    // ---- Readers/writer gate built from an intrinsic monitor ----
    // Readers (get, contains, indexOf, size, snapshot) run in parallel.
    // Mutators are exclusive. Waiting writers block new readers so writers
    // are not starved.
    private final Object gate = new Object();
    private int activeReaders = 0;
    private int waitingWriters = 0;
    private boolean writerActive = false;

    // ---- State guarded by the gate ----
    private Node[] seq = new Node[16];   // sequence order
    private int size = 0;
    private Node[] table = new Node[16]; // hash buckets (power of two length)

    public HashedArrayList() {
    }

    // ---------- gate operations ----------
    private void readLock() {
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
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void readUnlock() {
        synchronized (gate) {
            activeReaders--;
            if (activeReaders == 0) {
                gate.notifyAll();
            }
        }
    }

    private void writeLock() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            try {
                while (writerActive || activeReaders > 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
            } finally {
                waitingWriters--;
            }
            writerActive = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void writeUnlock() {
        synchronized (gate) {
            writerActive = false;
            gate.notifyAll();
        }
    }

    // ---------- hash helpers (call with gate held) ----------
    private static int spread(int h) {
        return h ^ (h >>> 16);
    }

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

    private void linkNode(Node n) {
        int b = n.hash & (table.length - 1);
        n.next = table[b];
        table[b] = n;
    }

    private void unlinkNode(Node n) {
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
                cur.next = null;
                return;
            }
            prev = cur;
            cur = cur.next;
        }
    }

    private void rehashIfNeeded() {
        if (size * 4 <= table.length * 3) {
            return;
        }
        Node[] nt = new Node[table.length * 2];
        int mask = nt.length - 1;
        for (int i = 0; i < size; i++) {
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

    private void insertLocked(int index, Object item, int hash) {
        ensureSeqCapacity();
        for (int i = size; i > index; i--) {
            Node n = seq[i - 1];
            n.index = i;
            seq[i] = n;
        }
        Node node = new Node(item, hash, index);
        seq[index] = node;
        size++;
        // grow table before linking so the table is consistent after
        rehashIfNeededBeforeLink(node);
    }

    private void rehashIfNeededBeforeLink(Node node) {
        // node is already in seq; rehash re-links all nodes in seq (including node)
        if (size * 4 > table.length * 3) {
            Node[] nt = new Node[table.length * 2];
            int mask = nt.length - 1;
            for (int i = 0; i < size; i++) {
                Node n = seq[i];
                int b = n.hash & mask;
                n.next = nt[b];
                nt[b] = n;
            }
            table = nt;
        } else {
            linkNode(node);
        }
    }

    private Object removeLocked(int index) {
        Node node = seq[index];
        unlinkNode(node);
        for (int i = index; i < size - 1; i++) {
            Node n = seq[i + 1];
            n.index = i;
            seq[i] = n;
        }
        seq[size - 1] = null;
        size--;
        return node.item;
    }

    // ---------- public API ----------
    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        int hash = spread(item.hashCode());
        writeLock();
        try {
            if (find(item, hash) != null) {
                return false;
            }
            insertLocked(size, item, hash);
            return true;
        } finally {
            writeUnlock();
        }
    }

    public boolean insert(int index, T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        int hash = spread(item.hashCode());
        writeLock();
        try {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("index " + index + ", size " + size);
            }
            if (find(item, hash) != null) {
                return false;
            }
            insertLocked(index, item, hash);
            return true;
        } finally {
            writeUnlock();
        }
    }

    @SuppressWarnings("unchecked")
    public T get(int index) {
        readLock();
        try {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("index " + index + ", size " + size);
            }
            return (T) seq[index].item;
        } finally {
            readUnlock();
        }
    }

    @SuppressWarnings("unchecked")
    public T set(int index, T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        int hash = spread(item.hashCode());
        writeLock();
        try {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("index " + index + ", size " + size);
            }
            Node node = seq[index];
            Node existing = find(item, hash);
            if (existing != null && existing != node) {
                throw new IllegalArgumentException("equal item present at another index");
            }
            Object old = node.item;
            if (existing == node) {
                // equal to the item already here: replace representative, same bucket
                node.item = item;
                node.hash = hash;
            } else {
                unlinkNode(node);
                node.item = item;
                node.hash = hash;
                linkNode(node);
            }
            return (T) old;
        } finally {
            writeUnlock();
        }
    }

    @SuppressWarnings("unchecked")
    public T removeAt(int index) {
        writeLock();
        try {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("index " + index + ", size " + size);
            }
            return (T) removeLocked(index);
        } finally {
            writeUnlock();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        int hash = spread(item.hashCode());
        writeLock();
        try {
            Node n = find(item, hash);
            if (n == null) {
                return false;
            }
            removeLocked(n.index);
            return true;
        } finally {
            writeUnlock();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        int hash = spread(item.hashCode());
        readLock();
        try {
            return find(item, hash) != null;
        } finally {
            readUnlock();
        }
    }

    public int indexOf(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        int hash = spread(item.hashCode());
        readLock();
        try {
            Node n = find(item, hash);
            return n == null ? -1 : n.index;
        } finally {
            readUnlock();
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

    public Object[] snapshot() {
        readLock();
        try {
            Object[] out = new Object[size];
            for (int i = 0; i < size; i++) {
                out[i] = seq[i].item;
            }
            return out;
        } finally {
            readUnlock();
        }
    }
}
