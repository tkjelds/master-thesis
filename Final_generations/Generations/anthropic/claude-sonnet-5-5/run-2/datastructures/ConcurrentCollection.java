import java.lang.reflect.Array;

/**
 * A thread-safe concurrent hash-set style collection using lock striping.
 *
 * Policy:
 *  - Operations never block waiting for conditions; they return immediately
 *    (add returns false if the element is already present, remove returns false
 *    if absent).
 *  - Single-element operations (add, remove, contains) lock only one segment,
 *    so operations on different segments run in parallel.
 *  - Whole-collection operations (size, isEmpty, toArray, clear) acquire all
 *    segment locks in a fixed ascending order (deadlock-free) and therefore
 *    observe/modify an atomic, consistent snapshot.
 *  - Null elements are rejected with NullPointerException.
 */
@ConcurrentCollection.ThreadSafe
public class ConcurrentCollection<E> {
    @interface ThreadSafe {}


    private static final int SEGMENT_COUNT = 16; // power of two
    private static final int SEGMENT_MASK = SEGMENT_COUNT - 1;
    private static final int INITIAL_BUCKETS = 8;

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

    private static final class Segment {
        Node[] table = new Node[INITIAL_BUCKETS];
        int count = 0;
    }

    private final Segment[] segments;

    public ConcurrentCollection() {
        segments = new Segment[SEGMENT_COUNT];
        for (int i = 0; i < SEGMENT_COUNT; i++) {
            segments[i] = new Segment();
        }
    }

    private static int spread(Object o) {
        int h = o.hashCode();
        h ^= (h >>> 16);
        h *= 0x85ebca6b;
        h ^= (h >>> 13);
        return h;
    }

    /** Adds the element; returns true if it was not already present. */
    public boolean add(E e) {
        if (e == null) throw new NullPointerException();
        int h = spread(e);
        Segment seg = segments[h & SEGMENT_MASK];
        synchronized (seg) {
            int idx = (h >>> 4) & (seg.table.length - 1);
            for (Node n = seg.table[idx]; n != null; n = n.next) {
                if (n.hash == h && (n.item == e || n.item.equals(e))) {
                    return false;
                }
            }
            seg.table[idx] = new Node(e, h, seg.table[idx]);
            seg.count++;
            if (seg.count > (seg.table.length >> 1) + (seg.table.length >> 2)) {
                resize(seg);
            }
            return true;
        }
    }

    // Must be called holding the segment's lock.
    private void resize(Segment seg) {
        Node[] old = seg.table;
        Node[] nt = new Node[old.length * 2];
        int mask = nt.length - 1;
        for (int i = 0; i < old.length; i++) {
            Node n = old[i];
            while (n != null) {
                Node next = n.next;
                int idx = (n.hash >>> 4) & mask;
                n.next = nt[idx];
                nt[idx] = n;
                n = next;
            }
        }
        seg.table = nt;
    }

    /** Removes the element; returns true if it was present. */
    public boolean remove(Object o) {
        if (o == null) throw new NullPointerException();
        int h = spread(o);
        Segment seg = segments[h & SEGMENT_MASK];
        synchronized (seg) {
            int idx = (h >>> 4) & (seg.table.length - 1);
            Node prev = null;
            for (Node n = seg.table[idx]; n != null; prev = n, n = n.next) {
                if (n.hash == h && (n.item == o || n.item.equals(o))) {
                    if (prev == null) {
                        seg.table[idx] = n.next;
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

    /** Returns true if the element is present. */
    public boolean contains(Object o) {
        if (o == null) throw new NullPointerException();
        int h = spread(o);
        Segment seg = segments[h & SEGMENT_MASK];
        synchronized (seg) {
            int idx = (h >>> 4) & (seg.table.length - 1);
            for (Node n = seg.table[idx]; n != null; n = n.next) {
                if (n.hash == h && (n.item == o || n.item.equals(o))) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Atomic size across all segments. */
    public int size() {
        return sizeFrom(0);
    }

    private int sizeFrom(int i) {
        if (i == SEGMENT_COUNT) return 0;
        synchronized (segments[i]) {
            return segments[i].count + sizeFrom(i + 1);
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
        if (i == SEGMENT_COUNT) return;
        synchronized (segments[i]) {
            clearFrom(i + 1);
            segments[i].table = new Node[INITIAL_BUCKETS];
            segments[i].count = 0;
        }
    }

    /** Returns an atomic snapshot of the elements. */
    public Object[] toArray() {
        return snapshotFrom(0);
    }

    private Object[] snapshotFrom(int i) {
        if (i == SEGMENT_COUNT) {
            int total = 0;
            for (int s = 0; s < SEGMENT_COUNT; s++) {
                total += segments[s].count;
            }
            Object[] result = new Object[total];
            int pos = 0;
            for (int s = 0; s < SEGMENT_COUNT; s++) {
                Node[] t = segments[s].table;
                for (int b = 0; b < t.length; b++) {
                    for (Node n = t[b]; n != null; n = n.next) {
                        result[pos++] = n.item;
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
