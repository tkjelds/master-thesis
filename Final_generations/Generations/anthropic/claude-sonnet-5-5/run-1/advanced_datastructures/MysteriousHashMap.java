import java.lang.*;

/**
 * Minimal functional interface, defined locally because no library imports are allowed.
 */
interface BiConsumer<K, V> {
    void accept(K k, V v);
}

@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}


    private static final int STRIPES = 32; // power of two
    private static final int STRIPE_BITS = 5;
    private static final int INITIAL_BUCKETS = 16; // power of two

    /** Immutable key-value pair that is also an immutable list node. */
    private static final class Node<K, V> {
        final K key;
        final V value;
        final Node<K, V> next;

        Node(K key, V value, Node<K, V> next) {
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    /** A stripe owns its own bucket array and its own size field. */
    private static final class Stripe<K, V> {
        // Replaced (never mutated in place after being replaced) on reallocation.
        volatile Node<K, V>[] table;
        // Written (volatile) after every modification, under the stripe lock.
        // Readers read it first so that preceding bucket writes are visible.
        volatile int size;

        // padding to reduce false sharing between neighbouring stripe objects
        long p0, p1, p2, p3, p4, p5, p6;

        @SuppressWarnings("unchecked")
        Stripe() {
            table = (Node<K, V>[]) new Node[INITIAL_BUCKETS];
            size = 0;
        }
    }

    private final Stripe<K, V>[] stripes;

    @SuppressWarnings("unchecked")
    public MysteriousHashMap() {
        stripes = (Stripe<K, V>[]) new Stripe[STRIPES];
        for (int i = 0; i < STRIPES; i++) {
            stripes[i] = new Stripe<K, V>();
        }
    }

    private static int hash(Object k) {
        if (k == null) {
            throw new NullPointerException();
        }
        int h = k.hashCode();
        h ^= (h >>> 16);
        h *= 0x85ebca6b;
        h ^= (h >>> 13);
        return h;
    }

    private Stripe<K, V> stripeFor(int h) {
        return stripes[h & (STRIPES - 1)];
    }

    private static int bucketIndex(int h, int length) {
        return (h >>> STRIPE_BITS) & (length - 1);
    }

    // ---------------------------------------------------------------- lock-free reads

    public boolean containsKey(K k) {
        int h = hash(k);
        Stripe<K, V> s = stripeFor(h);
        int sz = s.size; // volatile read: makes earlier bucket writes visible
        Node<K, V>[] t = s.table;
        for (Node<K, V> n = t[bucketIndex(h, t.length)]; n != null; n = n.next) {
            if (n.key.equals(k)) {
                return true;
            }
        }
        return sz < 0; // never true; keeps the volatile read meaningful
    }

    public V get(K k) {
        int h = hash(k);
        Stripe<K, V> s = stripeFor(h);
        int sz = s.size; // volatile read
        Node<K, V>[] t = s.table;
        for (Node<K, V> n = t[bucketIndex(h, t.length)]; n != null; n = n.next) {
            if (n.key.equals(k)) {
                return n.value;
            }
        }
        return sz < 0 ? null : null;
    }

    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException();
        }
        for (int i = 0; i < STRIPES; i++) {
            Stripe<K, V> s = stripes[i];
            int sz = s.size; // volatile read
            Node<K, V>[] t = s.table;
            if (sz < 0) {
                continue;
            }
            for (int b = 0; b < t.length; b++) {
                for (Node<K, V> n = t[b]; n != null; n = n.next) {
                    consumer.accept(n.key, n.value);
                }
            }
        }
    }

    // ---------------------------------------------------------------- locked updates

    public V put(K k, V v) {
        if (v == null) {
            throw new NullPointerException();
        }
        int h = hash(k);
        Stripe<K, V> s = stripeFor(h);
        synchronized (s) {
            Node<K, V>[] t = s.table;
            int idx = bucketIndex(h, t.length);
            Node<K, V> head = t[idx];
            V old = null;
            boolean found = false;
            for (Node<K, V> n = head; n != null; n = n.next) {
                if (n.key.equals(k)) {
                    old = n.value;
                    found = true;
                    break;
                }
            }
            Node<K, V> rest = found ? removeFrom(head, k) : head;
            t[idx] = new Node<K, V>(k, v, rest);
            int newSize = found ? s.size : s.size + 1;
            if (!found && newSize > (t.length >> 1) + (t.length >> 2)) {
                reallocate(s, t);
            }
            s.size = newSize; // volatile write publishes bucket writes
            return old;
        }
    }

    public V remove(K k) {
        int h = hash(k);
        Stripe<K, V> s = stripeFor(h);
        synchronized (s) {
            Node<K, V>[] t = s.table;
            int idx = bucketIndex(h, t.length);
            Node<K, V> head = t[idx];
            V old = null;
            boolean found = false;
            for (Node<K, V> n = head; n != null; n = n.next) {
                if (n.key.equals(k)) {
                    old = n.value;
                    found = true;
                    break;
                }
            }
            if (!found) {
                return null;
            }
            t[idx] = removeFrom(head, k);
            s.size = s.size - 1; // volatile write
            return old;
        }
    }

    /** Returns a new list equal to list without the node with key k (list is not modified). */
    private static <K, V> Node<K, V> removeFrom(Node<K, V> list, K k) {
        if (list == null) {
            return null;
        }
        if (list.key.equals(k)) {
            return list.next;
        }
        Node<K, V> rest = removeFrom(list.next, k);
        if (rest == list.next) {
            return list; // key not in this suffix
        }
        return new Node<K, V>(list.key, list.value, rest);
    }

    /** Called with the stripe lock held; builds a doubled array and publishes it. */
    @SuppressWarnings("unchecked")
    private void reallocate(Stripe<K, V> s, Node<K, V>[] old) {
        int newLen = old.length << 1;
        if (newLen <= 0 || newLen > (1 << 26)) {
            return; // too large; keep chaining
        }
        Node<K, V>[] nt = (Node<K, V>[]) new Node[newLen];
        for (int b = 0; b < old.length; b++) {
            for (Node<K, V> n = old[b]; n != null; n = n.next) {
                int idx = bucketIndex(hash(n.key), newLen);
                nt[idx] = new Node<K, V>(n.key, n.value, nt[idx]);
            }
        }
        s.table = nt; // old array is never modified again
    }

    // ---------------------------------------------------------------- size

    /** Exact snapshot: acquires all stripe locks in fixed order (no deadlock). */
    public int size() {
        return sizeFrom(0);
    }

    private int sizeFrom(int i) {
        if (i == STRIPES) {
            return 0;
        }
        Stripe<K, V> s = stripes[i];
        synchronized (s) {
            int mine = s.size;
            return mine + sizeFrom(i + 1);
        }
    }
}
