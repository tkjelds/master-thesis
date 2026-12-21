import java.lang.reflect.Array;

@ConcurrentCollection.ThreadSafe
public class ConcurrentCollection<E> {
    @interface ThreadSafe {}


    private static final int DEFAULT_SEGMENTS = 16;
    private static final int INITIAL_TABLE = 8;

    private static final class Node {
        final Object item;
        final int hash;
        Node next;

        Node(Object item, int hash, Node next) {
            this.item = item;
            this.hash = hash;
            this.next = next;
        }
    }

    // Each segment has its own lock and its own independently resizing table.
    private static final class Segment {
        final Object lock = new Object();
        Node[] table = new Node[INITIAL_TABLE];
        int count = 0;
    }

    private final Segment[] segments;
    private final int segmentMask;
    private final int segmentBits;

    public ConcurrentCollection() {
        this(DEFAULT_SEGMENTS);
    }

    public ConcurrentCollection(int concurrencyLevel) {
        if (concurrencyLevel < 1) {
            throw new IllegalArgumentException("concurrencyLevel must be positive");
        }
        int n = 1;
        int bits = 0;
        while (n < concurrencyLevel) {
            n <<= 1;
            bits++;
        }
        segments = new Segment[n];
        for (int i = 0; i < n; i++) {
            segments[i] = new Segment();
        }
        segmentMask = n - 1;
        segmentBits = bits;
    }

    private static int spread(Object o) {
        int h = o.hashCode();
        h ^= (h >>> 16);
        h *= 0x85ebca6b;
        h ^= (h >>> 13);
        return h;
    }

    private static void checkNotNull(Object o) {
        if (o == null) {
            throw new NullPointerException("null elements are not permitted");
        }
    }

    /** Adds the element if not already present. Returns true if added. Never blocks indefinitely. */
    public boolean add(E element) {
        checkNotNull(element);
        int h = spread(element);
        Segment seg = segments[h & segmentMask];
        synchronized (seg.lock) {
            Node[] tab = seg.table;
            int idx = (h >>> segmentBits) & (tab.length - 1);
            for (Node n = tab[idx]; n != null; n = n.next) {
                if (n.hash == h && n.item.equals(element)) {
                    return false;
                }
            }
            tab[idx] = new Node(element, h, tab[idx]);
            seg.count++;
            if (seg.count > (tab.length * 3) / 4) {
                resize(seg);
            }
            return true;
        }
    }

    private void resize(Segment seg) {
        Node[] old = seg.table;
        Node[] nt = new Node[old.length * 2];
        for (int i = 0; i < old.length; i++) {
            Node n = old[i];
            while (n != null) {
                Node next = n.next;
                int idx = (n.hash >>> segmentBits) & (nt.length - 1);
                n.next = nt[idx];
                nt[idx] = n;
                n = next;
            }
        }
        seg.table = nt;
    }

    /** Removes the element if present. Returns true if removed. */
    public boolean remove(Object element) {
        checkNotNull(element);
        int h = spread(element);
        Segment seg = segments[h & segmentMask];
        synchronized (seg.lock) {
            Node[] tab = seg.table;
            int idx = (h >>> segmentBits) & (tab.length - 1);
            Node prev = null;
            for (Node n = tab[idx]; n != null; prev = n, n = n.next) {
                if (n.hash == h && n.item.equals(element)) {
                    if (prev == null) {
                        tab[idx] = n.next;
                    } else {
                        prev.next = n.next;
                    }
                    seg.count--;
                    return true;
                }
            }
            return false;
        }
    }

    public boolean contains(Object element) {
        checkNotNull(element);
        int h = spread(element);
        Segment seg = segments[h & segmentMask];
        synchronized (seg.lock) {
            Node[] tab = seg.table;
            int idx = (h >>> segmentBits) & (tab.length - 1);
            for (Node n = tab[idx]; n != null; n = n.next) {
                if (n.hash == h && n.item.equals(element)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Atomic size: acquires all segment locks in index order (consistent snapshot). */
    public int size() {
        return sizeLocked(0);
    }

    private int sizeLocked(int i) {
        if (i == segments.length) {
            return 0;
        }
        synchronized (segments[i].lock) {
            return segments[i].count + sizeLocked(i + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** Atomically removes all elements. */
    public void clear() {
        clearLocked(0);
    }

    private void clearLocked(int i) {
        if (i == segments.length) {
            for (int k = 0; k < segments.length; k++) {
                Segment s = segments[k];
                s.table = new Node[INITIAL_TABLE];
                s.count = 0;
            }
            return;
        }
        synchronized (segments[i].lock) {
            clearLocked(i + 1);
        }
    }

    /** Returns an atomic snapshot of the elements as an array. */
    public Object[] toArray() {
        Object[][] holder = new Object[1][];
        snapshotLocked(0, holder);
        return holder[0];
    }

    /** Returns an atomic snapshot of the elements, typed by the provided array's component type. */
    @SuppressWarnings("unchecked")
    public E[] toArray(E[] a) {
        Object[] snap = toArray();
        E[] result = a;
        if (a.length < snap.length) {
            result = (E[]) Array.newInstance(a.getClass().getComponentType(), snap.length);
        }
        for (int i = 0; i < snap.length; i++) {
            result[i] = (E) snap[i];
        }
        if (result.length > snap.length) {
            result[snap.length] = null;
        }
        return result;
    }

    private void snapshotLocked(int i, Object[][] holder) {
        if (i == segments.length) {
            int total = 0;
            for (int k = 0; k < segments.length; k++) {
                total += segments[k].count;
            }
            Object[] out = new Object[total];
            int pos = 0;
            for (int k = 0; k < segments.length; k++) {
                Node[] tab = segments[k].table;
                for (int b = 0; b < tab.length; b++) {
                    for (Node n = tab[b]; n != null; n = n.next) {
                        out[pos++] = n.item;
                    }
                }
            }
            holder[0] = out;
            return;
        }
        synchronized (segments[i].lock) {
            snapshotLocked(i + 1, holder);
        }
    }
}
