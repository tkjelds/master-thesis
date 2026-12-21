import java.lang.Object;

@ConcurrentHashSet.ThreadSafe
public class ConcurrentHashSet<E> {
    @interface ThreadSafe {}


    private static final int SEGMENT_BITS = 4;
    private static final int SEGMENT_COUNT = 1 << SEGMENT_BITS;
    private static final int INITIAL_BUCKETS = 8;

    private static final class Node {
        final Object key;
        final int hash;
        Node next;

        Node(Object key, int hash, Node next) {
            this.key = key;
            this.hash = hash;
            this.next = next;
        }
    }

    // Each segment is guarded by its own intrinsic monitor.
    private static final class Segment {
        Node[] table = new Node[INITIAL_BUCKETS];
        int count = 0;
    }

    private final Segment[] segments = new Segment[SEGMENT_COUNT];

    public ConcurrentHashSet() {
        for (int i = 0; i < SEGMENT_COUNT; i++) {
            segments[i] = new Segment();
        }
    }

    private static int spread(Object o) {
        if (o == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int h = o.hashCode() * 0x9E3779B9;
        return h ^ (h >>> 15);
    }

    private Segment segmentFor(int h) {
        return segments[h >>> (32 - SEGMENT_BITS)];
    }

    /** Adds the element; returns true if it was not already present. */
    public boolean add(E e) {
        int h = spread(e);
        Segment seg = segmentFor(h);
        synchronized (seg) {
            Node[] tab = seg.table;
            int idx = h & (tab.length - 1);
            for (Node n = tab[idx]; n != null; n = n.next) {
                if (n.hash == h && (n.key == e || n.key.equals(e))) {
                    return false;
                }
            }
            tab[idx] = new Node(e, h, tab[idx]);
            seg.count++;
            if (seg.count > (tab.length >> 1) + (tab.length >> 2)) {
                resize(seg);
            }
            return true;
        }
    }

    // Caller must hold the segment's monitor.
    private void resize(Segment seg) {
        Node[] old = seg.table;
        Node[] nt = new Node[old.length * 2];
        for (int i = 0; i < old.length; i++) {
            Node n = old[i];
            while (n != null) {
                Node next = n.next;
                int idx = n.hash & (nt.length - 1);
                n.next = nt[idx];
                nt[idx] = n;
                n = next;
            }
        }
        seg.table = nt;
    }

    /** Removes the element; returns true if it was present. */
    public boolean remove(Object o) {
        int h = spread(o);
        Segment seg = segmentFor(h);
        synchronized (seg) {
            Node[] tab = seg.table;
            int idx = h & (tab.length - 1);
            Node prev = null;
            for (Node n = tab[idx]; n != null; prev = n, n = n.next) {
                if (n.hash == h && (n.key == o || n.key.equals(o))) {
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

    public boolean contains(Object o) {
        int h = spread(o);
        Segment seg = segmentFor(h);
        synchronized (seg) {
            Node[] tab = seg.table;
            for (Node n = tab[h & (tab.length - 1)]; n != null; n = n.next) {
                if (n.hash == h && (n.key == o || n.key.equals(o))) {
                    return true;
                }
            }
            return false;
        }
    }

    // ---- Whole-collection operations: lock all segments in index order (deadlock-free) ----

    /** Atomic size across all segments. */
    public int size() {
        return sizeFrom(0);
    }

    private int sizeFrom(int i) {
        if (i == SEGMENT_COUNT) {
            int total = 0;
            for (int j = 0; j < SEGMENT_COUNT; j++) {
                total += segments[j].count;
            }
            return total;
        }
        synchronized (segments[i]) {
            return sizeFrom(i + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** Removes all elements atomically. */
    public void clear() {
        clearFrom(0);
    }

    private void clearFrom(int i) {
        if (i == SEGMENT_COUNT) {
            for (int j = 0; j < SEGMENT_COUNT; j++) {
                segments[j].table = new Node[INITIAL_BUCKETS];
                segments[j].count = 0;
            }
            return;
        }
        synchronized (segments[i]) {
            clearFrom(i + 1);
        }
    }

    /** Returns an atomic snapshot of the elements. */
    public Object[] toArray() {
        return snapshotFrom(0);
    }

    private Object[] snapshotFrom(int i) {
        if (i == SEGMENT_COUNT) {
            int total = 0;
            for (int j = 0; j < SEGMENT_COUNT; j++) {
                total += segments[j].count;
            }
            Object[] result = new Object[total];
            int p = 0;
            for (int j = 0; j < SEGMENT_COUNT; j++) {
                Node[] tab = segments[j].table;
                for (int b = 0; b < tab.length; b++) {
                    for (Node n = tab[b]; n != null; n = n.next) {
                        result[p++] = n.key;
                    }
                }
            }
            return result;
        }
        synchronized (segments[i]) {
            return snapshotFrom(i + 1);
        }
    }
}
