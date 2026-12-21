@SkipListMap.ThreadSafe
public class SkipListMap<K extends Comparable<? super K>, V> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 32;

    private static final class Link<K, V> {
        volatile Node<K, V> next;
    }

    private static final class Node<K, V> {
        final K key;
        volatile V value;
        final int topLevel;
        final Link<K, V>[] links;
        volatile boolean fullyLinked;
        volatile boolean marked;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int topLevel) {
            this.key = key;
            this.value = value;
            this.topLevel = topLevel;
            this.links = (Link<K, V>[]) new Link[topLevel + 1];
            for (int i = 0; i <= topLevel; i++) {
                links[i] = new Link<K, V>();
            }
        }
    }

    private final Node<K, V> head;
    private final Object countLock = new Object();
    private final Object randomLock = new Object();
    private long count;
    private int randomState = 0x6d2b79f5;

    public SkipListMap() {
        head = new Node<K, V>(null, null, MAX_LEVEL - 1);
        head.fullyLinked = true;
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

    private int randomLevel() {
        int bits;
        synchronized (randomLock) {
            int x = randomState;
            x ^= x << 13;
            x ^= x >>> 17;
            x ^= x << 5;
            randomState = x;
            bits = x;
        }

        int level = 0;
        while (level < MAX_LEVEL - 1 && (bits & 1) == 0) {
            level++;
            bits >>>= 1;
        }
        return level;
    }

    /*
     * Records the predecessor and successor at every level. The returned
     * matching node, if any, may have been concurrently marked or unlinked.
     */
    private Node<K, V> find(
            K key, Node<K, V>[] predecessors, Node<K, V>[] successors) {
        Node<K, V> predecessor = head;
        Node<K, V> found = null;

        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> current = predecessor.links[level].next;
            while (current != null && key.compareTo(current.key) > 0) {
                predecessor = current;
                current = predecessor.links[level].next;
            }
            if (found == null && current != null
                    && key.compareTo(current.key) == 0) {
                found = current;
            }
            predecessors[level] = predecessor;
            successors[level] = current;
        }
        return found;
    }

    private Node<K, V> findNode(K key) {
        Node<K, V> predecessor = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> current = predecessor.links[level].next;
            while (current != null && key.compareTo(current.key) > 0) {
                predecessor = current;
                current = predecessor.links[level].next;
            }
            if (current != null && key.compareTo(current.key) == 0) {
                return current;
            }
        }
        return null;
    }

    /**
     * Returns the value associated with key, or null if absent.
     * Null keys and values are not supported.
     */
    public V get(K key) {
        checkKey(key);
        Node<K, V> node = findNode(key);
        if (node != null && node.fullyLinked && !node.marked) {
            return node.value;
        }
        return null;
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    /**
     * Associates value with key and returns the previous value, or null.
     */
    public V put(K key, V value) {
        return putInternal(key, value, false);
    }

    /**
     * Associates value with key only if key is absent.
     * Returns the existing value, or null if a mapping was added.
     */
    public V putIfAbsent(K key, V value) {
        return putInternal(key, value, true);
    }

    @SuppressWarnings("unchecked")
    private V putInternal(K key, V value, boolean onlyIfAbsent) {
        checkKey(key);
        checkValue(value);

        Node<K, V>[] predecessors = (Node<K, V>[]) new Node[MAX_LEVEL];
        Node<K, V>[] successors = (Node<K, V>[]) new Node[MAX_LEVEL];
        int topLevel = -1;

        for (;;) {
            Node<K, V> found = find(key, predecessors, successors);
            if (found != null) {
                /*
                 * An inserting thread holds the new node's monitor until it
                 * is fully linked. A removing thread holds it until unlinked.
                 */
                synchronized (found) {
                    if (found.fullyLinked && !found.marked) {
                        V previous = found.value;
                        if (!onlyIfAbsent) {
                            found.value = value;
                        }
                        return previous;
                    }
                }
                continue;
            }

            if (topLevel < 0) {
                topLevel = randomLevel();
            }
            if (tryInsert(key, value, topLevel, predecessors, successors, 0)) {
                return null;
            }
        }
    }

    /*
     * Predecessors are acquired from the bottom level upward. Their keys
     * are nonincreasing in that order. Repeated predecessors are reentrant
     * acquisitions of the same monitor.
     */
    private boolean tryInsert(
            K key, V value, int topLevel,
            Node<K, V>[] predecessors, Node<K, V>[] successors, int level) {
        if (level <= topLevel) {
            synchronized (predecessors[level]) {
                return tryInsert(
                        key, value, topLevel, predecessors, successors, level + 1);
            }
        }

        for (int i = 0; i <= topLevel; i++) {
            Node<K, V> predecessor = predecessors[i];
            Node<K, V> successor = successors[i];
            if (predecessor.marked
                    || predecessor.links[i].next != successor
                    || (successor != null && successor.marked)) {
                return false;
            }
        }

        Node<K, V> node = new Node<K, V>(key, value, topLevel);
        synchronized (node) {
            for (int i = 0; i <= topLevel; i++) {
                node.links[i].next = successors[i];
            }
            for (int i = 0; i <= topLevel; i++) {
                predecessors[i].links[i].next = node;
            }
            synchronized (countLock) {
                count++;
                node.fullyLinked = true;
            }
        }
        return true;
    }

    /**
     * Removes key and returns its previous value, or null if absent.
     */
    @SuppressWarnings("unchecked")
    public V remove(K key) {
        checkKey(key);

        Node<K, V>[] predecessors = (Node<K, V>[]) new Node[MAX_LEVEL];
        Node<K, V>[] successors = (Node<K, V>[]) new Node[MAX_LEVEL];

        for (;;) {
            Node<K, V> victim = find(key, predecessors, successors);
            if (victim == null) {
                return null;
            }

            synchronized (victim) {
                if (!victim.fullyLinked || victim.marked) {
                    continue;
                }
                V previous = victim.value;
                if (tryRemove(victim, predecessors, 0)) {
                    return previous;
                }
            }
        }
    }

    private boolean tryRemove(
            Node<K, V> victim, Node<K, V>[] predecessors, int level) {
        if (level <= victim.topLevel) {
            synchronized (predecessors[level]) {
                return tryRemove(victim, predecessors, level + 1);
            }
        }

        for (int i = 0; i <= victim.topLevel; i++) {
            Node<K, V> predecessor = predecessors[i];
            if (predecessor.marked || predecessor.links[i].next != victim) {
                return false;
            }
        }

        synchronized (countLock) {
            count--;
            victim.marked = true;
        }
        for (int i = victim.topLevel; i >= 0; i--) {
            predecessors[i].links[i].next = victim.links[i].next;
        }
        return true;
    }

    /**
     * Replaces an existing value and returns the previous value, or null
     * if key is absent.
     */
    public V replace(K key, V value) {
        checkKey(key);
        checkValue(value);

        for (;;) {
            Node<K, V> node = findNode(key);
            if (node == null) {
                return null;
            }
            synchronized (node) {
                if (node.fullyLinked && !node.marked) {
                    V previous = node.value;
                    node.value = value;
                    return previous;
                }
            }
        }
    }

    /**
     * Returns the number of mappings, capped at Integer.MAX_VALUE.
     */
    public int size() {
        synchronized (countLock) {
            return count > 2147483647L ? 2147483647 : (int) count;
        }
    }

    public boolean isEmpty() {
        synchronized (countLock) {
            return count == 0;
        }
    }
}
