@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}


    private static final int STRIPE_COUNT = 16;
    private static final int INITIAL_BUCKETS = 8;

    // Guards list structure (head, tail, size, sequence links) and serializes structural mutations.
    // Lock order: listLock, then one or more stripe monitors (stripes are nested only under listLock).
    private final Object listLock = new Object();
    private final Stripe<T>[] stripes;

    // Guarded by listLock.
    private Node<T> head;
    private Node<T> tail;
    private int size;

    public HashedLinkedList() {
        stripes = (Stripe<T>[]) new Stripe[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<T>(INITIAL_BUCKETS);
        }
    }

    // ---------------------------------------------------------------- public API

    public boolean add(T item) {
        requireItem(item);
        int h = mix(item);
        synchronized (listLock) {
            Stripe<T> s = stripeFor(h);
            synchronized (s) {
                if (s.find(item, h) != null) {
                    return false;
                }
                Node<T> n = new Node<T>(item, h);
                linkLast(n);
                s.insert(n);
            }
        }
        return true;
    }

    public boolean addFirst(T item) {
        requireItem(item);
        int h = mix(item);
        synchronized (listLock) {
            Stripe<T> s = stripeFor(h);
            synchronized (s) {
                if (s.find(item, h) != null) {
                    return false;
                }
                Node<T> n = new Node<T>(item, h);
                linkFirst(n);
                s.insert(n);
            }
        }
        return true;
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        int h = mix(item);
        synchronized (listLock) {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
            }
            Stripe<T> s = stripeFor(h);
            synchronized (s) {
                if (s.find(item, h) != null) {
                    return false;
                }
                Node<T> n = new Node<T>(item, h);
                if (index == size) {
                    linkLast(n);
                } else {
                    Node<T> succ = nodeAt(index);
                    linkBefore(succ, n);
                }
                s.insert(n);
            }
        }
        return true;
    }

    public T get(int index) {
        synchronized (listLock) {
            checkIndex(index);
            return nodeAt(index).item;
        }
    }

    public T set(int index, T item) {
        requireItem(item);
        synchronized (listLock) {
            checkIndex(index);
            Node<T> node = nodeAt(index);
            T old = node.item;
            if (item.equals(old)) {
                // Equal item: same hash, same stripe; replace representative in place.
                Stripe<T> s = stripeFor(node.hash);
                synchronized (s) {
                    node.item = item;
                }
                return old;
            }
            int h = mix(item);
            Stripe<T> s1 = stripeFor(node.hash);
            Stripe<T> s2 = stripeFor(h);
            synchronized (s1) {
                synchronized (s2) {
                    Node<T> other = s2.find(item, h);
                    if (other != null) {
                        throw new IllegalArgumentException("equal item already present at another position");
                    }
                    s1.remove(node);
                    node.item = item;
                    node.hash = h;
                    s2.insert(node);
                }
            }
            return old;
        }
    }

    public T removeAt(int index) {
        synchronized (listLock) {
            checkIndex(index);
            return removeNode(nodeAt(index));
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        int h = mix(item);
        synchronized (listLock) {
            Stripe<T> s = stripeFor(h);
            synchronized (s) {
                Node<T> node = s.find(item, h);
                if (node == null) {
                    return false;
                }
                s.remove(node);
                unlink(node);
            }
        }
        return true;
    }

    public T removeFirst() {
        synchronized (listLock) {
            if (head == null) {
                throw new IllegalStateException("list is empty");
            }
            return removeNode(head);
        }
    }

    public T removeLast() {
        synchronized (listLock) {
            if (tail == null) {
                throw new IllegalStateException("list is empty");
            }
            return removeNode(tail);
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        int h = mix(item);
        Stripe<T> s = stripeFor(h);
        synchronized (s) {
            return s.find(item, h) != null;
        }
    }

    public int size() {
        synchronized (listLock) {
            return size;
        }
    }

    public Object[] snapshot() {
        synchronized (listLock) {
            Object[] out = new Object[size];
            int i = 0;
            for (Node<T> n = head; n != null; n = n.next) {
                out[i++] = n.item;
            }
            return out;
        }
    }

    // ---------------------------------------------------------------- helpers (listLock held)

    private T removeNode(Node<T> n) {
        T item = n.item;
        Stripe<T> s = stripeFor(n.hash);
        synchronized (s) {
            s.remove(n);
            unlink(n);
        }
        return item;
    }

    private Node<T> nodeAt(int index) {
        if (index < (size >>> 1)) {
            Node<T> n = head;
            for (int i = 0; i < index; i++) {
                n = n.next;
            }
            return n;
        } else {
            Node<T> n = tail;
            for (int i = size - 1; i > index; i--) {
                n = n.prev;
            }
            return n;
        }
    }

    private void linkFirst(Node<T> n) {
        n.prev = null;
        n.next = head;
        if (head != null) {
            head.prev = n;
        } else {
            tail = n;
        }
        head = n;
        size++;
    }

    private void linkLast(Node<T> n) {
        n.next = null;
        n.prev = tail;
        if (tail != null) {
            tail.next = n;
        } else {
            head = n;
        }
        tail = n;
        size++;
    }

    private void linkBefore(Node<T> succ, Node<T> n) {
        n.next = succ;
        n.prev = succ.prev;
        if (succ.prev != null) {
            succ.prev.next = n;
        } else {
            head = n;
        }
        succ.prev = n;
        size++;
    }

    private void unlink(Node<T> n) {
        if (n.prev != null) {
            n.prev.next = n.next;
        } else {
            head = n.next;
        }
        if (n.next != null) {
            n.next.prev = n.prev;
        } else {
            tail = n.prev;
        }
        n.prev = null;
        n.next = null;
        size--;
    }

    // ---------------------------------------------------------------- hashing helpers

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException("item must not be null");
        }
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
        }
    }

    private static int mix(Object item) {
        int x = item.hashCode() * 0x9E3779B9;
        return x ^ (x >>> 16);
    }

    private Stripe<T> stripeFor(int h) {
        return stripes[h & (STRIPE_COUNT - 1)];
    }

    // ---------------------------------------------------------------- nested types

    private static final class Node<T> {
        T item;
        int hash;
        Node<T> prev;
        Node<T> next;
        Node<T> chain;

        Node(T item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    /**
     * One independently resizable hash table segment. All access is guarded
     * by this object's monitor. Growth relinks the same Node objects, so list
     * node identity is preserved.
     */
    private static final class Stripe<T> {
        private Node<T>[] buckets;
        private int count;

        Stripe(int initialBuckets) {
            buckets = (Node<T>[]) new Node[initialBuckets];
        }

        private static int indexFor(int h, int len) {
            return (h >>> 4) & (len - 1);
        }

        Node<T> find(T item, int h) {
            int idx = indexFor(h, buckets.length);
            for (Node<T> n = buckets[idx]; n != null; n = n.chain) {
                if (n.hash == h && item.equals(n.item)) {
                    return n;
                }
            }
            return null;
        }

        void insert(Node<T> n) {
            if ((count + 1) * 4 > buckets.length * 3) {
                resize();
            }
            int idx = indexFor(n.hash, buckets.length);
            n.chain = buckets[idx];
            buckets[idx] = n;
            count++;
        }

        void remove(Node<T> n) {
            int idx = indexFor(n.hash, buckets.length);
            Node<T> prev = null;
            for (Node<T> cur = buckets[idx]; cur != null; prev = cur, cur = cur.chain) {
                if (cur == n) {
                    if (prev == null) {
                        buckets[idx] = cur.chain;
                    } else {
                        prev.chain = cur.chain;
                    }
                    cur.chain = null;
                    count--;
                    return;
                }
            }
        }

        private void resize() {
            int newLen = buckets.length * 2;
            Node<T>[] newBuckets = (Node<T>[]) new Node[newLen];
            for (int i = 0; i < buckets.length; i++) {
                Node<T> cur = buckets[i];
                while (cur != null) {
                    Node<T> next = cur.chain;
                    int idx = indexFor(cur.hash, newLen);
                    cur.chain = newBuckets[idx];
                    newBuckets[idx] = cur;
                    cur = next;
                }
            }
            buckets = newBuckets;
        }
    }
}
