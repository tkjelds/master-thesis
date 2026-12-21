@ConcurrentSet.ThreadSafe
public class ConcurrentSet<E> {
    @interface ThreadSafe {}


    private static final int SEGMENT_COUNT = 16; // must be a power of two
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

    private static final class Segment {
        Node[] table = new Node[INITIAL_BUCKETS];
        int count = 0;
    }

    private final Segment[] segments;

    public ConcurrentSet() {
        segments = new Segment[SEGMENT_COUNT];
        for (int i = 0; i < SEGMENT_COUNT; i++) {
            segments[i] = new Segment();
        }
    }

    private static int spread(Object o) {
        int h = o.hashCode();
        h *= 0x9E3779B9;
        h ^= (h >>> 15);
        return h;
    }

    private Segment segmentFor(int hash) {
        return segments[(hash >>> 24) & (SEGMENT_COUNT - 1)];
    }

    // Adds element; returns true if it was not already present.
    public boolean add(E e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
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
            if (seg.count > (tab.length * 3) / 4) {
                resize(seg);
            }
            return true;
        }
    }

    // Must be called holding the segment's monitor.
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

    // Removes element; returns true if it was present.
    public boolean remove(Object o) {
        if (o == null) {
            throw new NullPointerException("null elements are not permitted");
        }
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
        if (o == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int h = spread(o);
        Segment seg = segmentFor(h);
        synchronized (seg) {
            Node[] tab = seg.table;
            int idx = h & (tab.length - 1);
            for (Node n = tab[idx]; n != null; n = n.next) {
                if (n.hash == h && (n.key == o || n.key.equals(o))) {
                    return true;
                }
            }
            return false;
        }
    }

    // Linearizable size: briefly holds all segment locks (acquired in fixed order).
    public int size() {
        return sizeFrom(0, 0);
    }

    private int sizeFrom(int i, int acc) {
        if (i == SEGMENT_COUNT) {
            return acc;
        }
        synchronized (segments[i]) {
            return sizeFrom(i + 1, acc + segments[i].count);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    // Atomically removes all elements.
    public void clear() {
        clearFrom(0);
    }

    private void clearFrom(int i) {
        if (i == SEGMENT_COUNT) {
            return;
        }
        synchronized (segments[i]) {
            clearFrom(i + 1);
            segments[i].table = new Node[INITIAL_BUCKETS];
            segments[i].count = 0;
        }
    }

    // Returns an atomic snapshot of the elements.
    public Object[] toArray() {
        Object[] result = snapshotFrom(0, 0, null);
        return result;
    }

    private Object[] snapshotFrom(int i, int offset, Object[] out) {
        if (i == SEGMENT_COUNT) {
            return new Object[offset];
        }
        synchronized (segments[i]) {
            Object[] res = snapshotFrom(i + 1, offset + segments[i].count, out);
            Segment seg = segments[i];
            int pos = offset;
            for (int b = 0; b < seg.table.length; b++) {
                for (Node n = seg.table[b]; n != null; n = n.next) {
                    res[pos++] = n.key;
                }
            }
            return res;
        }
    }
}
