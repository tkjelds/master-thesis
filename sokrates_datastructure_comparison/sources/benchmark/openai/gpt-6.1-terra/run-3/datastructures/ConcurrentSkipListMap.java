@ConcurrentSkipListMap.ThreadSafe
public final class ConcurrentSkipListMap<K extends Comparable<? super K>, V> {
    @interface ThreadSafe {}

    /*
     * Keys must have stable ordering and hash codes while present. Keys whose
     * compareTo result is zero must have equal hash codes. Null keys and
     * values are not supported.
     *
     * Ordinary operations lock only one shard. Aggregate operations acquire
     * all shards in order, providing an atomic view of the entire map.
     * The map is unbounded; absent lookups and removals return immediately.
     */
    private static final int SHARD_COUNT = 32;
    private static final int MAX_LEVEL = 32;

    public static final class Entry<K, V> {
        private final K key;
        private final V value;

        private Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }

        public K getKey() {
            return key;
        }

        public V getValue() {
            return value;
        }
    }

    private static final class Node<K, V> {
        final K key;
        V value;
        final Node<K, V>[] next;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int levels) {
            this.key = key;
            this.value = value;
            this.next = (Node<K, V>[]) new Node<?, ?>[levels];
        }
    }

    private static final class Shard<K, V> {
        final Object lock = new Object();
        final Node<K, V> head = new Node<K, V>(null, null, MAX_LEVEL);
        long count;
        int levels = 1;
        int randomState;

        Shard(int seed) {
            randomState = seed;
        }

        int randomLevel() {
            int x = randomState;
            x ^= x << 13;
            x ^= x >>> 17;
            x ^= x << 5;
            randomState = x;

            int level = 1;
            while (level < MAX_LEVEL && (x & 1) == 0) {
                level++;
                x >>>= 1;
            }
            return level;
        }
    }

    private interface Action<T> {
        T run();
    }

    private final Shard<K, V>[] shards;

    @SuppressWarnings("unchecked")
    public ConcurrentSkipListMap() {
        shards = (Shard<K, V>[]) new Shard<?, ?>[SHARD_COUNT];
        for (int i = 0; i < SHARD_COUNT; i++) {
            int seed = 0x6d2b79f5 ^ (0x9e3779b9 * (i + 1));
            if (seed == 0) {
                seed = 1;
            }
            shards[i] = new Shard<K, V>(seed);
        }
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new NullPointerException();
        }
    }

    private Shard<K, V> shardFor(K key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return shards[hash & (SHARD_COUNT - 1)];
    }

    /*
     * Returns the first node whose key is at least key. If predecessors is
     * non-null, fills it with the predecessor at every active level.
     * The caller must hold the shard lock.
     */
    private Node<K, V> find(
            Shard<K, V> shard, K key, Node<K, V>[] predecessors) {
        Node<K, V> current = shard.head;
        for (int level = shard.levels - 1; level >= 0; level--) {
            Node<K, V> next = current.next[level];
            while (next != null && next.key.compareTo(key) < 0) {
                current = next;
                next = current.next[level];
            }
            if (predecessors != null) {
                predecessors[level] = current;
            }
        }
        return current.next[0];
    }

    @SuppressWarnings("unchecked")
    private Node<K, V>[] newPredecessors() {
        return (Node<K, V>[]) new Node<?, ?>[MAX_LEVEL];
    }

    public V get(K key) {
        requireNonNull(key);
        Shard<K, V> shard = shardFor(key);
        synchronized (shard.lock) {
            Node<K, V> node = find(shard, key, null);
            return node != null && node.key.compareTo(key) == 0
                    ? node.value : null;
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
        requireNonNull(key);
        requireNonNull(value);
        Shard<K, V> shard = shardFor(key);
        synchronized (shard.lock) {
            Node<K, V>[] predecessors = newPredecessors();
            Node<K, V> node = find(shard, key, predecessors);
            if (node != null && node.key.compareTo(key) == 0) {
                V old = node.value;
                if (!onlyIfAbsent) {
                    node.value = value;
                }
                return old;
            }

            int nodeLevels = shard.randomLevel();
            if (nodeLevels > shard.levels) {
                for (int i = shard.levels; i < nodeLevels; i++) {
                    predecessors[i] = shard.head;
                }
                shard.levels = nodeLevels;
            }

            Node<K, V> inserted = new Node<K, V>(key, value, nodeLevels);
            for (int i = 0; i < nodeLevels; i++) {
                inserted.next[i] = predecessors[i].next[i];
                predecessors[i].next[i] = inserted;
            }
            shard.count++;
            return null;
        }
    }

    public V remove(K key) {
        requireNonNull(key);
        Shard<K, V> shard = shardFor(key);
        synchronized (shard.lock) {
            Node<K, V>[] predecessors = newPredecessors();
            Node<K, V> node = find(shard, key, predecessors);
            if (node == null || node.key.compareTo(key) != 0) {
                return null;
            }
            unlink(shard, node, predecessors);
            return node.value;
        }
    }

    public boolean remove(K key, V value) {
        requireNonNull(key);
        requireNonNull(value);
        Shard<K, V> shard = shardFor(key);
        synchronized (shard.lock) {
            Node<K, V>[] predecessors = newPredecessors();
            Node<K, V> node = find(shard, key, predecessors);
            if (node == null || node.key.compareTo(key) != 0
                    || !value.equals(node.value)) {
                return false;
            }
            unlink(shard, node, predecessors);
            return true;
        }
    }

    private void unlink(
            Shard<K, V> shard, Node<K, V> node,
            Node<K, V>[] predecessors) {
        for (int i = 0; i < node.next.length; i++) {
            predecessors[i].next[i] = node.next[i];
        }
        while (shard.levels > 1
                && shard.head.next[shard.levels - 1] == null) {
            shard.levels--;
        }
        shard.count--;
    }

    public V replace(K key, V value) {
        requireNonNull(key);
        requireNonNull(value);
        Shard<K, V> shard = shardFor(key);
        synchronized (shard.lock) {
            Node<K, V> node = find(shard, key, null);
            if (node == null || node.key.compareTo(key) != 0) {
                return null;
            }
            V old = node.value;
            node.value = value;
            return old;
        }
    }

    public boolean replace(K key, V oldValue, V newValue) {
        requireNonNull(key);
        requireNonNull(oldValue);
        requireNonNull(newValue);
        Shard<K, V> shard = shardFor(key);
        synchronized (shard.lock) {
            Node<K, V> node = find(shard, key, null);
            if (node == null || node.key.compareTo(key) != 0
                    || !oldValue.equals(node.value)) {
                return false;
            }
            node.value = newValue;
            return true;
        }
    }

    private <T> T withAllLocks(int index, Action<T> action) {
        if (index == SHARD_COUNT) {
            return action.run();
        }
        synchronized (shards[index].lock) {
            return withAllLocks(index + 1, action);
        }
    }

    private long countLocked() {
        long total = 0;
        for (int i = 0; i < SHARD_COUNT; i++) {
            total += shards[i].count;
        }
        return total;
    }

    public long mappingCount() {
        return withAllLocks(0, new Action<Long>() {
            public Long run() {
                return countLocked();
            }
        });
    }

    public int size() {
        long count = mappingCount();
        return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    public boolean isEmpty() {
        return mappingCount() == 0;
    }

    public void clear() {
        withAllLocks(0, new Action<Object>() {
            public Object run() {
                for (int i = 0; i < SHARD_COUNT; i++) {
                    Shard<K, V> shard = shards[i];
                    for (int level = 0; level < MAX_LEVEL; level++) {
                        shard.head.next[level] = null;
                    }
                    shard.levels = 1;
                    shard.count = 0;
                }
                return null;
            }
        });
    }

    /*
     * Returns an atomic, ascending-key snapshot. The returned array and its
     * entries are detached from subsequent map updates.
     */
    public Entry<K, V>[] snapshot() {
        return withAllLocks(0, new Action<Entry<K, V>[]>() {
            @SuppressWarnings("unchecked")
            public Entry<K, V>[] run() {
                long count = countLocked();
                if (count > Integer.MAX_VALUE) {
                    throw new IllegalStateException("Snapshot is too large");
                }

                Entry<K, V>[] result =
                        (Entry<K, V>[]) new Entry<?, ?>[(int) count];
                Node<K, V>[] current =
                        (Node<K, V>[]) new Node<?, ?>[SHARD_COUNT];
                for (int i = 0; i < SHARD_COUNT; i++) {
                    current[i] = shards[i].head.next[0];
                }

                for (int out = 0; out < result.length; out++) {
                    int smallest = -1;
                    for (int i = 0; i < SHARD_COUNT; i++) {
                        if (current[i] != null
                                && (smallest < 0
                                || current[i].key.compareTo(
                                        current[smallest].key) < 0)) {
                            smallest = i;
                        }
                    }
                    Node<K, V> node = current[smallest];
                    result[out] = new Entry<K, V>(node.key, node.value);
                    current[smallest] = node.next[0];
                }
                return result;
            }
        });
    }

    public Entry<K, V> firstEntry() {
        return extremeEntry(true);
    }

    public Entry<K, V> lastEntry() {
        return extremeEntry(false);
    }

    private Entry<K, V> extremeEntry(final boolean first) {
        return withAllLocks(0, new Action<Entry<K, V>>() {
            public Entry<K, V> run() {
                Node<K, V> best = null;
                for (int i = 0; i < SHARD_COUNT; i++) {
                    Shard<K, V> shard = shards[i];
                    Node<K, V> candidate;
                    if (first) {
                        candidate = shard.head.next[0];
                    } else {
                        candidate = shard.head;
                        for (int level = shard.levels - 1;
                                level >= 0; level--) {
                            while (candidate.next[level] != null) {
                                candidate = candidate.next[level];
                            }
                        }
                        if (candidate == shard.head) {
                            candidate = null;
                        }
                    }
                    if (candidate != null
                            && (best == null
                            || (first
                            ? candidate.key.compareTo(best.key) < 0
                            : candidate.key.compareTo(best.key) > 0))) {
                        best = candidate;
                    }
                }
                return best == null ? null
                        : new Entry<K, V>(best.key, best.value);
            }
        });
    }

    public Entry<K, V> lowerEntry(K key) {
        return neighbor(key, false, false);
    }

    public Entry<K, V> floorEntry(K key) {
        return neighbor(key, false, true);
    }

    public Entry<K, V> ceilingEntry(K key) {
        return neighbor(key, true, true);
    }

    public Entry<K, V> higherEntry(K key) {
        return neighbor(key, true, false);
    }

    private Entry<K, V> neighbor(
            final K key, final boolean ascending, final boolean inclusive) {
        requireNonNull(key);
        return withAllLocks(0, new Action<Entry<K, V>>() {
            public Entry<K, V> run() {
                Node<K, V> best = null;
                for (int i = 0; i < SHARD_COUNT; i++) {
                    Shard<K, V> shard = shards[i];
                    Node<K, V> current = shard.head;
                    for (int level = shard.levels - 1;
                            level >= 0; level--) {
                        Node<K, V> next = current.next[level];
                        while (next != null) {
                            int comparison = next.key.compareTo(key);
                            boolean advance = ascending
                                    ? comparison < 0
                                        || (!inclusive && comparison == 0)
                                    : comparison < 0
                                        || (inclusive && comparison == 0);
                            if (!advance) {
                                break;
                            }
                            current = next;
                            next = current.next[level];
                        }
                    }

                    Node<K, V> candidate = ascending
                            ? current.next[0]
                            : (current == shard.head ? null : current);
                    if (candidate != null
                            && (best == null
                            || (ascending
                            ? candidate.key.compareTo(best.key) < 0
                            : candidate.key.compareTo(best.key) > 0))) {
                        best = candidate;
                    }
                }
                return best == null ? null
                        : new Entry<K, V>(best.key, best.value);
            }
        });
    }
}
