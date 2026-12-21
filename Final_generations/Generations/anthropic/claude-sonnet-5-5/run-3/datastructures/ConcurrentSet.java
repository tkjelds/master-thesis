@ConcurrentSet.ThreadSafe
public class ConcurrentSet<E> {
    @interface ThreadSafe {}


    private static final int STRIPES = 32; // power of two
    private static final int STRIPE_MASK = STRIPES - 1;
    private static final int MAX_CAPACITY = 1 << 30;

    private interface Action {
        void run();
    }

    private static final class Node {
        final Object key;
        final int hash;
        Node next; // guarded by the stripe lock of this node's bucket

        Node(Object key, int hash, Node next) {
            this.key = key;
            this.hash = hash;
            this.next = next;
        }
    }

    private final Object[] locks = new Object[STRIPES];
    private final Object sizeLock = new Object();
    private int count = 0; // guarded by sizeLock
    // Replaced only while holding all stripe locks; read while holding any stripe lock.
    private volatile Node[] table;

    public ConcurrentSet() {
        for (int i = 0; i < STRIPES; i++) {
            locks[i] = new Object();
        }
        table = new Node[STRIPES * 2];
    }

    private static int hash(Object o) {
        if (o == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int h = o.hashCode();
        return h ^ (h >>> 16);
    }

    public boolean add(E e) {
        int h = hash(e);
        int s = h & STRIPE_MASK;
        Node[] t;
        int c;
        synchronized (locks[s]) {
            t = table;
            int idx = h & (t.length - 1);
            for (Node n = t[idx]; n != null; n = n.next) {
                if (n.hash == h && n.key.equals(e)) {
                    return false;
                }
            }
            t[idx] = new Node(e, h, t[idx]);
            synchronized (sizeLock) {
                c = ++count;
            }
        }
        if (t.length < MAX_CAPACITY && c > (t.length >> 1) + (t.length >> 2)) {
            resize(t);
        }
        return true;
    }

    public boolean remove(Object e) {
        int h = hash(e);
        int s = h & STRIPE_MASK;
        synchronized (locks[s]) {
            Node[] t = table;
            int idx = h & (t.length - 1);
            Node prev = null;
            for (Node n = t[idx]; n != null; prev = n, n = n.next) {
                if (n.hash == h && n.key.equals(e)) {
                    if (prev == null) {
                        t[idx] = n.next;
                    } else {
                        prev.next = n.next;
                    }
                    synchronized (sizeLock) {
                        count--;
                    }
                    return true;
                }
            }
            return false;
        }
    }

    public boolean contains(Object e) {
        int h = hash(e);
        int s = h & STRIPE_MASK;
        synchronized (locks[s]) {
            Node[] t = table;
            int idx = h & (t.length - 1);
            for (Node n = t[idx]; n != null; n = n.next) {
                if (n.hash == h && n.key.equals(e)) {
                    return true;
                }
            }
            return false;
        }
    }

    public int size() {
        synchronized (sizeLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        lockAll(0, new Action() {
            public void run() {
                Node[] t = table;
                for (int i = 0; i < t.length; i++) {
                    t[i] = null;
                }
                synchronized (sizeLock) {
                    count = 0;
                }
            }
        });
    }

    // Returns a consistent snapshot of the elements.
    public Object[] toArray() {
        final Object[][] result = new Object[1][];
        lockAll(0, new Action() {
            public void run() {
                Node[] t = table;
                int c;
                synchronized (sizeLock) {
                    c = count;
                }
                Object[] out = new Object[c];
                int k = 0;
                for (int i = 0; i < t.length; i++) {
                    for (Node n = t[i]; n != null; n = n.next) {
                        out[k++] = n.key;
                    }
                }
                result[0] = out;
            }
        });
        return result[0];
    }

    private void resize(final Node[] expected) {
        lockAll(0, new Action() {
            public void run() {
                if (table != expected) {
                    return; // someone else already resized
                }
                Node[] old = expected;
                if (old.length >= MAX_CAPACITY) {
                    return;
                }
                Node[] nt = new Node[old.length * 2];
                for (int i = 0; i < old.length; i++) {
                    for (Node n = old[i]; n != null; n = n.next) {
                        int idx = n.hash & (nt.length - 1);
                        nt[idx] = new Node(n.key, n.hash, nt[idx]);
                    }
                }
                table = nt;
            }
        });
    }

    // Acquires all stripe locks in ascending order, then runs the action.
    private void lockAll(int i, Action action) {
        if (i == STRIPES) {
            action.run();
            return;
        }
        synchronized (locks[i]) {
            lockAll(i + 1, action);
        }
    }
}
