interface Order<K> {
    int compare(K left, K right);
}

interface Entry<K, V> {
    K key();

    V value();
}

interface Snapshot<K, V> {
    int size();

    V get(K key);

    Entry<K, V> entryAt(int index);
}

@TreeDictionary.ThreadSafe
public class TreeDictionary<K, V> {
    @interface ThreadSafe {}


    // Immutable persistent node (left-leaning red-black tree).
    private static final class Node<K, V> {
        final K key;
        final V value;
        final Node<K, V> left, right;
        final boolean red;
        final int size;

        Node(K key, V value, Node<K, V> left, Node<K, V> right, boolean red) {
            this.key = key;
            this.value = value;
            this.left = left;
            this.right = right;
            this.red = red;
            this.size = 1 + sz(left) + sz(right);
        }

        Node<K, V> withLeft(Node<K, V> l) {
            return new Node<K, V>(key, value, l, right, red);
        }

        Node<K, V> withRight(Node<K, V> r) {
            return new Node<K, V>(key, value, left, r, red);
        }

        Node<K, V> withRed(boolean c) {
            return red == c ? this : new Node<K, V>(key, value, left, right, c);
        }
    }

    private static final class EntryImpl<K, V> implements Entry<K, V> {
        private final K k;
        private final V v;

        EntryImpl(K k, V v) {
            this.k = k;
            this.v = v;
        }

        public K key() {
            return k;
        }

        public V value() {
            return v;
        }

        @Override
        public String toString() {
            return k + "=" + v;
        }
    }

    private static final class SnapshotImpl<K, V> implements Snapshot<K, V> {
        private final Node<K, V> root;
        private final Order<K> order;

        SnapshotImpl(Node<K, V> root, Order<K> order) {
            this.root = root;
            this.order = order;
        }

        public int size() {
            return sz(root);
        }

        public V get(K key) {
            if (key == null) throw new NullPointerException("key");
            Node<K, V> n = find(root, key, order);
            return n == null ? null : n.value;
        }

        public Entry<K, V> entryAt(int index) {
            return entryAtRoot(root, index);
        }
    }

    private final Order<K> order;
    private volatile Node<K, V> root;
    // Guards only the tiny compare-and-publish step; tree construction is done outside it.
    private final Object commitLock = new Object();

    public TreeDictionary(Order<K> order) {
        if (order == null) throw new NullPointerException("order");
        this.order = order;
    }

    private static <K, V> int sz(Node<K, V> n) {
        return n == null ? 0 : n.size;
    }

    private static <K, V> boolean isRed(Node<K, V> n) {
        return n != null && n.red;
    }

    private static <K, V> Node<K, V> find(Node<K, V> n, K key, Order<K> order) {
        while (n != null) {
            int c = order.compare(key, n.key);
            if (c == 0) return n;
            n = c < 0 ? n.left : n.right;
        }
        return null;
    }

    private static <K, V> Entry<K, V> entryAtRoot(Node<K, V> r, int index) {
        if (index < 0 || index >= sz(r)) throw new IndexOutOfBoundsException("index " + index);
        Node<K, V> n = r;
        int i = index;
        while (true) {
            int ls = sz(n.left);
            if (i < ls) {
                n = n.left;
            } else if (i == ls) {
                return new EntryImpl<K, V>(n.key, n.value);
            } else {
                i -= ls + 1;
                n = n.right;
            }
        }
    }

    // ---- persistent LLRB helpers ----

    private Node<K, V> rotateLeft(Node<K, V> h) {
        Node<K, V> x = h.right;
        Node<K, V> nh = new Node<K, V>(h.key, h.value, h.left, x.left, true);
        return new Node<K, V>(x.key, x.value, nh, x.right, h.red);
    }

    private Node<K, V> rotateRight(Node<K, V> h) {
        Node<K, V> x = h.left;
        Node<K, V> nh = new Node<K, V>(h.key, h.value, x.right, h.right, true);
        return new Node<K, V>(x.key, x.value, x.left, nh, h.red);
    }

    private Node<K, V> flip(Node<K, V> h) {
        Node<K, V> l = h.left == null ? null : h.left.withRed(!h.left.red);
        Node<K, V> r = h.right == null ? null : h.right.withRed(!h.right.red);
        return new Node<K, V>(h.key, h.value, l, r, !h.red);
    }

    private Node<K, V> balance(Node<K, V> h) {
        if (isRed(h.right) && !isRed(h.left)) h = rotateLeft(h);
        if (isRed(h.left) && isRed(h.left.left)) h = rotateRight(h);
        if (isRed(h.left) && isRed(h.right)) h = flip(h);
        return h;
    }

    private Node<K, V> moveRedLeft(Node<K, V> h) {
        h = flip(h);
        if (isRed(h.right.left)) {
            h = h.withRight(rotateRight(h.right));
            h = rotateLeft(h);
            h = flip(h);
        }
        return h;
    }

    private Node<K, V> moveRedRight(Node<K, V> h) {
        h = flip(h);
        if (isRed(h.left.left)) {
            h = rotateRight(h);
            h = flip(h);
        }
        return h;
    }

    private Node<K, V> insert(Node<K, V> h, K k, V v) {
        if (h == null) return new Node<K, V>(k, v, null, null, true);
        int c = order.compare(k, h.key);
        if (c < 0) {
            h = h.withLeft(insert(h.left, k, v));
        } else if (c > 0) {
            h = h.withRight(insert(h.right, k, v));
        } else {
            h = new Node<K, V>(h.key, v, h.left, h.right, h.red);
        }
        return balance(h);
    }

    private Node<K, V> min(Node<K, V> h) {
        while (h.left != null) h = h.left;
        return h;
    }

    private Node<K, V> deleteMin(Node<K, V> h) {
        if (h.left == null) return null;
        if (!isRed(h.left) && !isRed(h.left.left)) h = moveRedLeft(h);
        h = h.withLeft(deleteMin(h.left));
        return balance(h);
    }

    // Precondition: key is present in subtree h.
    private Node<K, V> delete(Node<K, V> h, K key) {
        if (order.compare(key, h.key) < 0) {
            if (!isRed(h.left) && !isRed(h.left.left)) h = moveRedLeft(h);
            h = h.withLeft(delete(h.left, key));
        } else {
            if (isRed(h.left)) h = rotateRight(h);
            int c = order.compare(key, h.key);
            if (c == 0 && h.right == null) return null;
            if (!isRed(h.right) && !isRed(h.right.left)) {
                h = moveRedRight(h);
                c = order.compare(key, h.key);
            }
            if (c == 0) {
                Node<K, V> m = min(h.right);
                h = new Node<K, V>(m.key, m.value, h.left, deleteMin(h.right), h.red);
            } else {
                h = h.withRight(delete(h.right, key));
            }
        }
        return balance(h);
    }

    // ---- public API ----

    public V put(K key, V value) {
        if (key == null) throw new NullPointerException("key");
        if (value == null) throw new NullPointerException("value");
        while (true) {
            Node<K, V> r = root;
            Node<K, V> old = find(r, key, order);
            V prev = old == null ? null : old.value;
            Node<K, V> nr = insert(r, key, value).withRed(false);
            synchronized (commitLock) {
                if (root == r) {
                    root = nr;
                    return prev;
                }
            }
        }
    }

    public V get(K key) {
        if (key == null) throw new NullPointerException("key");
        Node<K, V> n = find(root, key, order);
        return n == null ? null : n.value;
    }

    public V remove(K key) {
        if (key == null) throw new NullPointerException("key");
        while (true) {
            Node<K, V> r = root;
            Node<K, V> old = find(r, key, order);
            if (old == null) return null;
            Node<K, V> t = r;
            if (!isRed(t.left) && !isRed(t.right)) t = t.withRed(true);
            Node<K, V> nr = delete(t, key);
            if (nr != null) nr = nr.withRed(false);
            synchronized (commitLock) {
                if (root == r) {
                    root = nr;
                    return old.value;
                }
            }
        }
    }

    public boolean containsKey(K key) {
        if (key == null) throw new NullPointerException("key");
        return find(root, key, order) != null;
    }

    public int size() {
        return sz(root);
    }

    public Entry<K, V> entryAt(int index) {
        return entryAtRoot(root, index);
    }

    public int rank(K key) {
        if (key == null) throw new NullPointerException("key");
        Node<K, V> n = root;
        int count = 0;
        while (n != null) {
            int c = order.compare(key, n.key);
            if (c <= 0) {
                n = n.left;
            } else {
                count += sz(n.left) + 1;
                n = n.right;
            }
        }
        return count;
    }

    public Snapshot<K, V> snapshot() {
        return new SnapshotImpl<K, V>(root, order);
    }
}
