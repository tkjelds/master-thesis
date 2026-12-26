@ConcurrentSkipListMap.ThreadSafe
public final class ConcurrentSkipListMap<K extends Comparable<? super K>, V> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 16;

    private static final class Link<K, V> {
        volatile Node<K, V> next;
    }

    private static final class Node<K, V> {
        final K key;
        final Link<K, V>[] links;
        volatile V value;
        volatile boolean deleted;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int height) {
            this.key = key;
            this.value = value;
            this.links = (Link<K, V>[]) new Link[height];
            for (int i = 0; i < height; i++) {
                this.links[i] = new Link<K, V>();
            }
        }

        int height() {
            return links.length;
        }
    }

    private static final class Search<K, V> {
        final Node<K, V>[] predecessors;
        final Node<K, V>[] successors;
        final Node<K, V> found;

        Search(Node<K, V>[] predecessors, Node<K, V>[] successors,
               Node<K, V> found) {
            this.predecessors = predecessors;
            this.successors = successors;
            this.found = found;
        }
    }

    private static final class PutResult<V> {
        final boolean retry;
        final V previous;

        PutResult(boolean retry, V previous) {
            this.retry = retry;
            this.previous = previous;
        }
    }

    private static final class RemoveResult<V> {
        final boolean retry;
        final boolean found;
        final V value;

        RemoveResult(boolean retry, boolean found, V value) {
            this.retry = retry;
            this.found = found;
            this.value = value;
        }
    }

    private final Node<K, V> head = new Node<K, V>(null, null, MAX_LEVEL);

    public V get(K key) {
        requireKey(key);
        for (;;) {
            Node<K, V> node = find(key).found;
            if (node == null) {
                return null;
            }
            synchronized (node) {
                if (!node.deleted) {
                    return node.value;
                }
            }
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);
        for (;;) {
            Node<K, V> node = find(key).found;
            if (node == null) {
                return false;
            }
            synchronized (node) {
                if (!node.deleted) {
                    return true;
                }
            }
        }
    }

    public V put(K key, V value) {
        requireKey(key);
        for (;;) {
            Search<K, V> search = find(key);
            Node<K, V> existing = search.found;
            if (existing != null) {
                synchronized (existing) {
                    if (!existing.deleted) {
                        V previous = existing.value;
                        existing.value = value;
                        return previous;
                    }
                }
                continue;
            }

            int height = heightFor(key);
            Node<K, V> inserted = new Node<K, V>(key, value, height);
            Node<K, V>[] locks = orderedPredecessors(search.predecessors, height);
            PutResult<V> result = putWithLocks(
                    locks, 0, search.predecessors, search.successors, inserted);
            if (!result.retry) {
                return result.previous;
            }
        }
    }

    public V remove(K key) {
        requireKey(key);
        for (;;) {
            Search<K, V> search = find(key);
            Node<K, V> target = search.found;
            if (target == null) {
                return null;
            }

            Node<K, V>[] locks = orderedPredecessors(
                    search.predecessors, target.height());
            RemoveResult<V> result = removeWithLocks(
                    locks, 0, search.predecessors, target);
            if (!result.retry) {
                return result.found ? result.value : null;
            }
        }
    }

    public int size() {
        int count = 0;
        Node<K, V> node = head.links[0].next;
        while (node != null) {
            if (!node.deleted) {
                count++;
            }
            node = node.links[0].next;
        }
        return count;
    }

    public boolean isEmpty() {
        Node<K, V> node = head.links[0].next;
        while (node != null) {
            if (!node.deleted) {
                return false;
            }
            node = node.links[0].next;
        }
        return true;
    }

    private Search<K, V> find(K key) {
        @SuppressWarnings("unchecked")
        Node<K, V>[] predecessors = (Node<K, V>[]) new Node[MAX_LEVEL];
        @SuppressWarnings("unchecked")
        Node<K, V>[] successors = (Node<K, V>[]) new Node[MAX_LEVEL];

        Node<K, V> current = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> next = current.links[level].next;
            while (next != null && next.key.compareTo(key) < 0) {
                current = next;
                next = current.links[level].next;
            }
            predecessors[level] = current;
            successors[level] = next;
        }

        Node<K, V> found = successors[0];
        if (found != null && found.key.compareTo(key) == 0) {
            return new Search<K, V>(predecessors, successors, found);
        }
        return new Search<K, V>(predecessors, successors, null);
    }

    private PutResult<V> putWithLocks(Node<K, V>[] locks, int index,
                                      Node<K, V>[] predecessors,
                                      Node<K, V>[] successors,
                                      Node<K, V> inserted) {
        if (index < locks.length) {
            synchronized (locks[index]) {
                return putWithLocks(locks, index + 1, predecessors,
                                    successors, inserted);
            }
        }

        for (int level = 0; level < inserted.height(); level++) {
            Node<K, V> predecessor = predecessors[level];
            if (predecessor.deleted
                    || predecessor.links[level].next != successors[level]) {
                return new PutResult<V>(true, null);
            }
        }

        for (int level = 0; level < inserted.height(); level++) {
            inserted.links[level].next = successors[level];
        }
        for (int level = inserted.height() - 1; level > 0; level--) {
            predecessors[level].links[level].next = inserted;
        }
        predecessors[0].links[0].next = inserted;
        return new PutResult<V>(false, null);
    }

    private RemoveResult<V> removeWithLocks(Node<K, V>[] locks, int index,
                                            Node<K, V>[] predecessors,
                                            Node<K, V> target) {
        if (index < locks.length) {
            synchronized (locks[index]) {
                return removeWithLocks(locks, index + 1, predecessors, target);
            }
        }

        for (int level = 0; level < target.height(); level++) {
            Node<K, V> predecessor = predecessors[level];
            if (predecessor.deleted || predecessor.links[level].next != target) {
                return new RemoveResult<V>(true, false, null);
            }
        }

        synchronized (target) {
            if (target.deleted) {
                return new RemoveResult<V>(true, false, null);
            }
            V value = target.value;
            target.deleted = true;
            for (int level = target.height() - 1; level > 0; level--) {
                predecessors[level].links[level].next = target.links[level].next;
            }
            predecessors[0].links[0].next = target.links[0].next;
            return new RemoveResult<V>(false, true, value);
        }
    }

    @SuppressWarnings("unchecked")
    private Node<K, V>[] orderedPredecessors(Node<K, V>[] predecessors, int height) {
        Node<K, V>[] ordered = (Node<K, V>[]) new Node[height];
        int count = 0;
        for (int level = 0; level < height; level++) {
            Node<K, V> node = predecessors[level];
            boolean alreadyPresent = false;
            for (int i = 0; i < count; i++) {
                if (ordered[i] == node) {
                    alreadyPresent = true;
                    break;
                }
            }
            if (!alreadyPresent) {
                ordered[count++] = node;
            }
        }

        for (int i = 1; i < count; i++) {
            Node<K, V> node = ordered[i];
            int j = i - 1;
            while (j >= 0 && compareNodes(node, ordered[j]) < 0) {
                ordered[j + 1] = ordered[j];
                j--;
            }
            ordered[j + 1] = node;
        }

        if (count == height) {
            return ordered;
        }
        Node<K, V>[] result = (Node<K, V>[]) new Node[count];
        for (int i = 0; i < count; i++) {
            result[i] = ordered[i];
        }
        return result;
    }

    private int compareNodes(Node<K, V> first, Node<K, V> second) {
        if (first == second) {
            return 0;
        }
        if (first == head) {
            return -1;
        }
        if (second == head) {
            return 1;
        }
        return first.key.compareTo(second.key);
    }

    private int heightFor(K key) {
        int bits = key.hashCode();
        bits ^= bits >>> 16;
        bits *= 0x7feb352d;
        bits ^= bits >>> 15;

        int height = 1;
        while (height < MAX_LEVEL && (bits & 1) == 0) {
            height++;
            bits >>>= 1;
        }
        return height;
    }

    private void requireKey(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }
}
