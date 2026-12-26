import java.lang.reflect.Array;

@ConcurrentSet.ThreadSafe
public class ConcurrentSet<E> {
    @interface ThreadSafe {}


    private static final class Node<E> {
        final E item;
        final int hash;
        Node<E> next;

        Node(E item, int hash, Node<E> next) {
            this.item = item;
            this.hash = hash;
            this.next = next;
        }
    }

    private interface Action<R> {
        R run();
    }

    private static final int STRIPES = 32;           // power of two
    private static final int INITIAL_TABLE = 64;     // multiple of STRIPES, power of two
    private static final int MAX_TABLE = 1 << 30;
    private static final int MAX_CHAIN_AVG = 4;

    private final Object[] locks = new Object[STRIPES];
    private final int[] counts = new int[STRIPES]; // counts[i] guarded by locks[i]
    private volatile Node<E>[] table;

    @SuppressWarnings("unchecked")
    public ConcurrentSet() {
        for (int i = 0; i < STRIPES; i++) {
            locks[i] = new Object();
        }
        table = (Node<E>[]) new Node[INITIAL_TABLE];
    }

    private static int spread(Object o) {
        int h = o.hashCode();
        return h ^ (h >>> 16);
    }

    public boolean add(E item) {
        if (item == null) throw new NullPointerException();
        int hash = spread(item);
        int stripe = hash & (STRIPES - 1);
        boolean added = false;
        boolean needResize = false;
        Node<E>[] seen;
        synchronized (locks[stripe]) {
            Node<E>[] t = table;
            seen = t;
            int idx = hash & (t.length - 1);
            Node<E> n = t[idx];
            while (n != null) {
                if (n.hash == hash && n.item.equals(item)) {
                    break;
                }
                n = n.next;
            }
            if (n == null) {
                t[idx] = new Node<E>(item, hash, t[idx]);
                counts[stripe]++;
                added = true;
                if (t.length < MAX_TABLE
                        && counts[stripe] > (t.length / STRIPES) * MAX_CHAIN_AVG) {
                    needResize = true;
                }
            }
        }
        if (needResize) {
            resize(seen);
        }
        return added;
    }

    public boolean remove(Object item) {
        if (item == null) throw new NullPointerException();
        int hash = spread(item);
        int stripe = hash & (STRIPES - 1);
        synchronized (locks[stripe]) {
            Node<E>[] t = table;
            int idx = hash & (t.length - 1);
            Node<E> prev = null;
            Node<E> n = t[idx];
            while (n != null) {
                if (n.hash == hash && n.item.equals(item)) {
                    if (prev == null) {
                        t[idx] = n.next;
                    } else {
                        prev.next = n.next;
                    }
                    counts[stripe]--;
                    return true;
                }
                prev = n;
                n = n.next;
            }
            return false;
        }
    }

    public boolean contains(Object item) {
        if (item == null) throw new NullPointerException();
        int hash = spread(item);
        int stripe = hash & (STRIPES - 1);
        synchronized (locks[stripe]) {
            Node<E>[] t = table;
            Node<E> n = t[hash & (t.length - 1)];
            while (n != null) {
                if (n.hash == hash && n.item.equals(item)) {
                    return true;
                }
                n = n.next;
            }
            return false;
        }
    }

    // Atomic snapshot size: acquires all stripes in order.
    public int size() {
        return lockAll(0, new Action<Integer>() {
            public Integer run() {
                int s = 0;
                for (int i = 0; i < STRIPES; i++) s += counts[i];
                return s;
            }
        });
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        lockAll(0, new Action<Object>() {
            @SuppressWarnings("unchecked")
            public Object run() {
                table = (Node<E>[]) new Node[INITIAL_TABLE];
                for (int i = 0; i < STRIPES; i++) counts[i] = 0;
                return null;
            }
        });
    }

    // Atomic snapshot of contents.
    public Object[] toArray() {
        return lockAll(0, new Action<Object[]>() {
            public Object[] run() {
                int total = 0;
                for (int i = 0; i < STRIPES; i++) total += counts[i];
                Object[] out = new Object[total];
                int k = 0;
                Node<E>[] t = table;
                for (int i = 0; i < t.length; i++) {
                    for (Node<E> n = t[i]; n != null; n = n.next) {
                        out[k++] = n.item;
                    }
                }
                return out;
            }
        });
    }

    private void resize(final Node<E>[] oldTable) {
        lockAll(0, new Action<Object>() {
            @SuppressWarnings("unchecked")
            public Object run() {
                if (table != oldTable) return null; // someone else already resized
                int newLen = oldTable.length << 1;
                if (newLen <= 0 || newLen > MAX_TABLE) return null;
                Node<E>[] nt = (Node<E>[]) new Node[newLen];
                for (int i = 0; i < oldTable.length; i++) {
                    Node<E> n = oldTable[i];
                    while (n != null) {
                        Node<E> next = n.next;
                        int idx = n.hash & (newLen - 1);
                        nt[idx] = new Node<E>(n.item, n.hash, nt[idx]);
                        n = next;
                    }
                }
                table = nt;
                return null;
            }
        });
    }

    // Acquire locks in index order (deadlock-free), then run the action.
    private <R> R lockAll(int i, Action<R> action) {
        if (i == STRIPES) {
            return action.run();
        }
        synchronized (locks[i]) {
            return lockAll(i + 1, action);
        }
    }
}
