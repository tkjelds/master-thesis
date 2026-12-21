@ConcurrentSkipListMap.ThreadSafe
public class ConcurrentSkipListMap<K extends Comparable<? super K>, V> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 32;

    private static final class Link<K, V> {
        volatile Node<K, V> next;
    }

    private static final class Node<K, V> {
        final K key;
        volatile V value;
        final Link<K, V>[] links;
        volatile boolean fullyLinked;
        volatile boolean marked;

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

    private final Node<K, V> head = new Node<K, V>(null, null, MAX_LEVEL);
    private final Object countLock = new Object();
    private final Object randomLock = new Object();
    private long count;
    private long randomState = 0x9e3779b97f4a7c15L;

    @SuppressWarnings("unchecked")
    private Node<K, V>[] newNodeArray() {
        return (Node<K, V>[]) new Node<?, ?>[MAX_LEVEL];
    }

    private int randomHeight() {
        long bits;
        synchronized (randomLock) {
            randomState ^= randomState << 13;
            randomState ^= randomState >>> 7;
            randomState ^= randomState << 17;
            bits = randomState;
        }

        int height = 1;
        while (height < MAX_LEVEL && (bits & 1L) != 0) {
            height++;
            bits >>>= 1;
        }
        return height;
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

    private Node<K, V> find(
            K key, Node<K, V>[] predecessors, Node<K, V>[] successors) {
        for (;;) {
            Node<K, V> predecessor = head;
            boolean restart = false;

            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                Node<K, V> current = predecessor.links[level].next;

                while (current != null) {
                    if (current.marked || !current.fullyLinked) {
                        synchronized (current) {
                            // Wait for the structural change to finish.
                        }
                        restart = true;
                        break;
                    }

                    if (current.key.compareTo(key) >= 0) {
                        break;
                    }
                    predecessor = current;
                    current = predecessor.links[level].next;
                }

                if (restart) {
                    break;
                }
                predecessors[level] = predecessor;
                successors[level] = current;
            }

            if (!restart) {
                Node<K, V> candidate = successors[0];
                if (candidate != null && candidate.key.compareTo(key) == 0) {
                    return candidate;
                }
                return null;
            }
        }
    }

    public V get(K key) {
        checkKey(key);
        Node<K, V> node = find(key, newNodeArray(), newNodeArray());
        if (node == null) {
            return null;
        }
        V value = node.value;
        return node.marked ? null : value;
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    public V put(K key, V value) {
        checkKey(key);
        checkValue(value);

        Node<K, V>[] predecessors = newNodeArray();
        Node<K, V>[] successors = newNodeArray();

        for (;;) {
            Node<K, V> existing = find(key, predecessors, successors);
            if (existing != null) {
                synchronized (existing) {
                    if (!existing.marked) {
                        V previous = existing.value;
                        existing.value = value;
                        return previous;
                    }
                }
                continue;
            }

            Node<K, V> node = new Node<K, V>(key, value, randomHeight());
            synchronized (node) {
                if (insertWithLocks(node, predecessors, successors, 0, null)) {
                    return null;
                }
            }
        }
    }

    private boolean insertWithLocks(
            Node<K, V> node,
            Node<K, V>[] predecessors,
            Node<K, V>[] successors,
            int level,
            Node<K, V> lastLocked) {
        if (level == node.links.length) {
            for (int i = 0; i < node.links.length; i++) {
                if (predecessors[i].marked
                        || predecessors[i].links[i].next != successors[i]) {
                    return false;
                }
            }

            for (int i = 0; i < node.links.length; i++) {
                node.links[i].next = successors[i];
                predecessors[i].links[i].next = node;
            }
            synchronized (countLock) {
                count++;
                node.fullyLinked = true;
            }
            return true;
        }

        Node<K, V> predecessor = predecessors[level];
        if (predecessor == lastLocked) {
            return insertWithLocks(
                    node, predecessors, successors, level + 1, lastLocked);
        }
        synchronized (predecessor) {
            return insertWithLocks(
                    node, predecessors, successors, level + 1, predecessor);
        }
    }

    public V remove(K key) {
        checkKey(key);
        Node<K, V>[] predecessors = newNodeArray();
        Node<K, V>[] successors = newNodeArray();

        for (;;) {
            Node<K, V> node = find(key, predecessors, successors);
            if (node == null) {
                return null;
            }

            synchronized (node) {
                if (node.marked) {
                    continue;
                }
                V previous = node.value;
                if (removeWithLocks(node, predecessors, 0, null)) {
                    return previous;
                }
            }
        }
    }

    private boolean removeWithLocks(
            Node<K, V> node,
            Node<K, V>[] predecessors,
            int level,
            Node<K, V> lastLocked) {
        if (level == node.links.length) {
            for (int i = 0; i < node.links.length; i++) {
                if (predecessors[i].marked
                        || predecessors[i].links[i].next != node) {
                    return false;
                }
            }

            synchronized (countLock) {
                count--;
                node.marked = true;
            }
            for (int i = node.links.length - 1; i >= 0; i--) {
                predecessors[i].links[i].next = node.links[i].next;
            }
            return true;
        }

        Node<K, V> predecessor = predecessors[level];
        if (predecessor == lastLocked) {
            return removeWithLocks(node, predecessors, level + 1, lastLocked);
        }
        synchronized (predecessor) {
            return removeWithLocks(node, predecessors, level + 1, predecessor);
        }
    }

    public int size() {
        synchronized (countLock) {
            return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
        }
    }

    public boolean isEmpty() {
        synchronized (countLock) {
            return count == 0;
        }
    }
}
