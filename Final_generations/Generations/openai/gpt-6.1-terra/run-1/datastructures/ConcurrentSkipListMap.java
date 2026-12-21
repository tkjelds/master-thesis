@ConcurrentSkipListMap.ThreadSafe
public class ConcurrentSkipListMap<K extends Comparable<? super K>, V> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 32;
    private static final int STRIPE_COUNT = 64;

    private static final class Link<K, V> {
        volatile Node<K, V> next;
    }

    private static final class Node<K, V> {
        final K key;
        volatile V value;
        final Link<K, V>[] links;
        volatile boolean marked;
        volatile boolean fullyLinked;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int height) {
            this.key = key;
            this.value = value;
            this.links = (Link<K, V>[]) new Link<?, ?>[height];
            for (int i = 0; i < height; i++) {
                links[i] = new Link<K, V>();
            }
        }
    }

    private static final class Stripe {
        long count;
        long randomState;

        Stripe(long seed) {
            randomState = seed;
        }
    }

    private final Node<K, V> head;
    private final Stripe[] stripes;

    public ConcurrentSkipListMap() {
        head = new Node<K, V>(null, null, MAX_LEVEL);
        head.fullyLinked = true;
        stripes = new Stripe[STRIPE_COUNT];
        for (int i = 0; i < stripes.length; i++) {
            long seed = 0x9E3779B97F4A7C15L * (i + 1L);
            seed ^= seed >>> 30;
            seed *= 0xBF58476D1CE4E5B9L;
            seed ^= seed >>> 27;
            seed *= 0x94D049BB133111EBL;
            seed ^= seed >>> 31;
            stripes[i] = new Stripe(seed == 0 ? 1 : seed);
        }
    }

    private void checkKey(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private void checkValue(V value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    private Stripe currentStripe() {
        int h = System.identityHashCode(Thread.currentThread());
        h ^= h >>> 16;
        h *= 0x7FEB352D;
        h ^= h >>> 15;
        return stripes[h & (STRIPE_COUNT - 1)];
    }

    private int randomHeight() {
        Stripe stripe = currentStripe();
        long bits;
        synchronized (stripe) {
            long x = stripe.randomState;
            x ^= x >>> 12;
            x ^= x << 25;
            x ^= x >>> 27;
            stripe.randomState = x;
            bits = x * 0x2545F4914F6CDD1DL;
        }

        int height = 1;
        while (height < MAX_LEVEL && (bits & 1L) != 0) {
            height++;
            bits >>>= 1;
        }
        return height;
    }

    @SuppressWarnings("unchecked")
    private Node<K, V>[] newNodeArray() {
        return (Node<K, V>[]) new Node<?, ?>[MAX_LEVEL];
    }

    private void find(K key, Node<K, V>[] predecessors, Node<K, V>[] successors) {
        Node<K, V> predecessor = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> current = predecessor.links[level].next;
            while (current != null && key.compareTo(current.key) > 0) {
                predecessor = current;
                current = predecessor.links[level].next;
            }
            predecessors[level] = predecessor;
            successors[level] = current;
        }
    }

    public V get(K key) {
        checkKey(key);
        Node<K, V>[] predecessors = newNodeArray();
        Node<K, V>[] successors = newNodeArray();

        for (;;) {
            find(key, predecessors, successors);
            Node<K, V> node = successors[0];
            if (node == null || key.compareTo(node.key) != 0) {
                return null;
            }
            synchronized (node) {
                if (!node.marked && node.fullyLinked) {
                    return node.value;
                }
            }
        }
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    public V put(K key, V value) {
        return putInternal(key, value, false);
    }

    public V putIfAbsent(K key, V value) {
        return putInternal(key, value, true);
    }

    private V putInternal(K key, V value, boolean onlyIfAbsent) {
        checkKey(key);
        checkValue(value);

        Node<K, V>[] predecessors = newNodeArray();
        Node<K, V>[] successors = newNodeArray();
        Node<K, V> newNode = null;

        for (;;) {
            find(key, predecessors, successors);
            Node<K, V> existing = successors[0];
            if (existing != null && key.compareTo(existing.key) == 0) {
                synchronized (existing) {
                    if (!existing.marked && existing.fullyLinked) {
                        V oldValue = existing.value;
                        if (!onlyIfAbsent) {
                            existing.value = value;
                        }
                        return oldValue;
                    }
                }
                continue;
            }

            if (newNode == null) {
                newNode = new Node<K, V>(key, value, randomHeight());
            }

            synchronized (newNode) {
                if (lockForInsert(newNode, predecessors, successors, 0)) {
                    return null;
                }
            }
        }
    }

    /*
     * Distinct predecessors occur in descending key order when visited
     * from the bottom level upward. All structural updates lock nodes
     * in that order.
     */
    private boolean lockForInsert(
            Node<K, V> node,
            Node<K, V>[] predecessors,
            Node<K, V>[] successors,
            int level) {
        if (level == node.links.length) {
            for (int i = 0; i < node.links.length; i++) {
                Node<K, V> predecessor = predecessors[i];
                Node<K, V> successor = successors[i];
                if (predecessor.marked
                        || predecessor.links[i].next != successor
                        || (successor != null && successor.marked)) {
                    return false;
                }
            }

            for (int i = 0; i < node.links.length; i++) {
                node.links[i].next = successors[i];
            }
            for (int i = 0; i < node.links.length; i++) {
                predecessors[i].links[i].next = node;
            }

            Stripe stripe = currentStripe();
            synchronized (stripe) {
                stripe.count++;
                node.fullyLinked = true;
            }
            return true;
        }

        Node<K, V> predecessor = predecessors[level];
        if (level > 0 && predecessor == predecessors[level - 1]) {
            return lockForInsert(node, predecessors, successors, level + 1);
        }
        synchronized (predecessor) {
            return lockForInsert(node, predecessors, successors, level + 1);
        }
    }

    public V remove(K key) {
        return removeInternal(key, null, false);
    }

    public boolean remove(K key, V value) {
        checkValue(value);
        return removeInternal(key, value, true) != null;
    }

    private V removeInternal(K key, V expectedValue, boolean conditional) {
        checkKey(key);
        Node<K, V>[] predecessors = newNodeArray();
        Node<K, V>[] successors = newNodeArray();

        for (;;) {
            find(key, predecessors, successors);
            Node<K, V> node = successors[0];
            if (node == null || key.compareTo(node.key) != 0) {
                return null;
            }

            synchronized (node) {
                if (node.marked || !node.fullyLinked) {
                    continue;
                }
                V oldValue = node.value;
                if (conditional && !oldValue.equals(expectedValue)) {
                    return null;
                }
                if (lockForRemove(node, predecessors, 0)) {
                    return oldValue;
                }
            }
        }
    }

    private boolean lockForRemove(
            Node<K, V> node, Node<K, V>[] predecessors, int level) {
        if (level == node.links.length) {
            for (int i = 0; i < node.links.length; i++) {
                if (predecessors[i].marked
                        || predecessors[i].links[i].next != node) {
                    return false;
                }
            }

            Stripe stripe = currentStripe();
            synchronized (stripe) {
                node.marked = true;
                stripe.count--;
            }
            for (int i = node.links.length - 1; i >= 0; i--) {
                predecessors[i].links[i].next = node.links[i].next;
            }
            return true;
        }

        Node<K, V> predecessor = predecessors[level];
        if (level > 0 && predecessor == predecessors[level - 1]) {
            return lockForRemove(node, predecessors, level + 1);
        }
        synchronized (predecessor) {
            return lockForRemove(node, predecessors, level + 1);
        }
    }

    public V replace(K key, V value) {
        checkKey(key);
        checkValue(value);
        Node<K, V>[] predecessors = newNodeArray();
        Node<K, V>[] successors = newNodeArray();

        for (;;) {
            find(key, predecessors, successors);
            Node<K, V> node = successors[0];
            if (node == null || key.compareTo(node.key) != 0) {
                return null;
            }
            synchronized (node) {
                if (!node.marked && node.fullyLinked) {
                    V oldValue = node.value;
                    node.value = value;
                    return oldValue;
                }
            }
        }
    }

    public boolean replace(K key, V oldValue, V newValue) {
        checkKey(key);
        checkValue(oldValue);
        checkValue(newValue);
        Node<K, V>[] predecessors = newNodeArray();
        Node<K, V>[] successors = newNodeArray();

        for (;;) {
            find(key, predecessors, successors);
            Node<K, V> node = successors[0];
            if (node == null || key.compareTo(node.key) != 0) {
                return false;
            }
            synchronized (node) {
                if (!node.marked && node.fullyLinked) {
                    if (!node.value.equals(oldValue)) {
                        return false;
                    }
                    node.value = newValue;
                    return true;
                }
            }
        }
    }

    public long mappingCount() {
        return countWithLocks(0);
    }

    private long countWithLocks(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].count;
            }
            return total;
        }
        synchronized (stripes[index]) {
            return countWithLocks(index + 1);
        }
    }

    public int size() {
        long count = mappingCount();
        return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    public boolean isEmpty() {
        return mappingCount() == 0;
    }
}
