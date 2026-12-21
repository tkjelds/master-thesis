@ConcurrentSkipListMap.ThreadSafe
public final class ConcurrentSkipListMap<K extends Comparable<K>, V> {
    @interface ThreadSafe {}

    private static final int SHARD_COUNT = 32;
    private static final int MAX_LEVEL = 16;

    private final Shard<K, V>[] shards;

    private interface Task<R> {
        R run();
    }

    public static final class Entry<K, V> {
        public final K key;
        public final V value;

        private Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }
    }

    @SuppressWarnings("unchecked")
    public ConcurrentSkipListMap() {
        shards = (Shard<K, V>[]) new Shard[SHARD_COUNT];
        for (int i = 0; i < SHARD_COUNT; i++) {
            shards[i] = new Shard<K, V>(i);
        }
    }

    private void requireKey(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private int shardIndex(Object key) {
        int hash = key.hashCode();
        hash ^= (hash >>> 16);
        return hash & (SHARD_COUNT - 1);
    }

    public V get(K key) {
        requireKey(key);
        return shards[shardIndex(key)].get(key);
    }

    public boolean containsKey(K key) {
        requireKey(key);
        return shards[shardIndex(key)].containsKey(key);
    }

    public V put(K key, V value) {
        requireKey(key);
        return shards[shardIndex(key)].put(key, value);
    }

    public V putIfAbsent(K key, V value) {
        requireKey(key);
        return shards[shardIndex(key)].putIfAbsent(key, value);
    }

    public V remove(K key) {
        requireKey(key);
        return shards[shardIndex(key)].remove(key);
    }

    public boolean remove(K key, V value) {
        requireKey(key);
        return shards[shardIndex(key)].remove(key, value);
    }

    public V replace(K key, V value) {
        requireKey(key);
        return shards[shardIndex(key)].replace(key, value);
    }

    public boolean replace(K key, V oldValue, V newValue) {
        requireKey(key);
        return shards[shardIndex(key)].replace(key, oldValue, newValue);
    }

    public boolean containsValue(V value) {
        return withAllLocks(0, new Task<Boolean>() {
            public Boolean run() {
                for (int i = 0; i < SHARD_COUNT; i++) {
                    Node<K, V> node = shards[i].head.next[0];
                    while (node != null) {
                        if (sameValue(node.value, value)) {
                            return true;
                        }
                        node = node.next[0];
                    }
                }
                return false;
            }
        });
    }

    public int size() {
        return withAllLocks(0, new Task<Integer>() {
            public Integer run() {
                int total = 0;
                for (int i = 0; i < SHARD_COUNT; i++) {
                    total += shards[i].count;
                }
                return total;
            }
        });
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        withAllLocks(0, new Task<Boolean>() {
            public Boolean run() {
                for (int i = 0; i < SHARD_COUNT; i++) {
                    shards[i].clearWhileLocked();
                }
                return Boolean.TRUE;
            }
        });
    }

    public K firstKey() {
        return withAllLocks(0, new Task<K>() {
            public K run() {
                K result = null;
                for (int i = 0; i < SHARD_COUNT; i++) {
                    Node<K, V> node = shards[i].head.next[0];
                    if (node != null && (result == null || node.key.compareTo(result) < 0)) {
                        result = node.key;
                    }
                }
                return result;
            }
        });
    }

    public K lastKey() {
        return withAllLocks(0, new Task<K>() {
            public K run() {
                K result = null;
                for (int i = 0; i < SHARD_COUNT; i++) {
                    Node<K, V> node = shards[i].head.next[0];
                    while (node != null) {
                        if (result == null || node.key.compareTo(result) > 0) {
                            result = node.key;
                        }
                        node = node.next[0];
                    }
                }
                return result;
            }
        });
    }

    /**
     * Returns a point-in-time snapshot sorted by natural key order.
     */
    @SuppressWarnings("unchecked")
    public Entry<K, V>[] snapshot() {
        return withAllLocks(0, new Task<Entry<K, V>[]>() {
            public Entry<K, V>[] run() {
                int total = 0;
                for (int i = 0; i < SHARD_COUNT; i++) {
                    total += shards[i].count;
                }

                Entry<K, V>[] result = (Entry<K, V>[]) new Entry[total];
                int position = 0;
                for (int i = 0; i < SHARD_COUNT; i++) {
                    Node<K, V> node = shards[i].head.next[0];
                    while (node != null) {
                        result[position++] = new Entry<K, V>(node.key, node.value);
                        node = node.next[0];
                    }
                }

                for (int i = 1; i < result.length; i++) {
                    Entry<K, V> entry = result[i];
                    int j = i - 1;
                    while (j >= 0 && result[j].key.compareTo(entry.key) > 0) {
                        result[j + 1] = result[j];
                        j--;
                    }
                    result[j + 1] = entry;
                }
                return result;
            }
        });
    }

    private <R> R withAllLocks(final int index, final Task<R> task) {
        if (index == SHARD_COUNT) {
            return task.run();
        }
        synchronized (shards[index].monitor) {
            return withAllLocks(index + 1, task);
        }
    }

    private static boolean sameValue(Object first, Object second) {
        return first == second || (first != null && first.equals(second));
    }

    private static final class Node<K, V> {
        final K key;
        volatile V value;
        final Node<K, V>[] next;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int level) {
            this.key = key;
            this.value = value;
            this.next = (Node<K, V>[]) new Node[level];
        }
    }

    private static final class Shard<K extends Comparable<K>, V> {
        final Object monitor = new Object();
        final Node<K, V> head = new Node<K, V>(null, null, MAX_LEVEL);
        int count;
        long randomState;

        Shard(int index) {
            randomState = 0x9E3779B97F4A7C15L ^ (index * 0xD1B54A32D192ED03L);
        }

        V get(K key) {
            synchronized (monitor) {
                Node<K, V> node = lowerBound(key);
                while (node != null && node.key.compareTo(key) == 0) {
                    if (node.key.equals(key)) {
                        return node.value;
                    }
                    node = node.next[0];
                }
                return null;
            }
        }

        boolean containsKey(K key) {
            synchronized (monitor) {
                Node<K, V> node = lowerBound(key);
                while (node != null && node.key.compareTo(key) == 0) {
                    if (node.key.equals(key)) {
                        return true;
                    }
                    node = node.next[0];
                }
                return false;
            }
        }

        V put(K key, V value) {
            synchronized (monitor) {
                Node<K, V> existing = findEqual(key);
                if (existing != null) {
                    V previous = existing.value;
                    existing.value = value;
                    return previous;
                }

                Node<K, V>[] update = findPredecessors(key);
                int level = randomLevel();
                Node<K, V> inserted = new Node<K, V>(key, value, level);
                for (int i = 0; i < level; i++) {
                    inserted.next[i] = update[i].next[i];
                    update[i].next[i] = inserted;
                }
                count++;
                return null;
            }
        }

        V putIfAbsent(K key, V value) {
            synchronized (monitor) {
                Node<K, V> existing = findEqual(key);
                if (existing != null) {
                    if (existing.value == null) {
                        existing.value = value;
                    } else {
                        return existing.value;
                    }
                } else {
                    Node<K, V>[] update = findPredecessors(key);
                    int level = randomLevel();
                    Node<K, V> inserted = new Node<K, V>(key, value, level);
                    for (int i = 0; i < level; i++) {
                        inserted.next[i] = update[i].next[i];
                        update[i].next[i] = inserted;
                    }
                    count++;
                }
                return null;
            }
        }

        V remove(K key) {
            synchronized (monitor) {
                Node<K, V> existing = findEqual(key);
                if (existing == null) {
                    return null;
                }
                V previous = existing.value;
                unlink(existing);
                return previous;
            }
        }

        boolean remove(K key, V value) {
            synchronized (monitor) {
                Node<K, V> existing = findEqual(key);
                if (existing == null || !sameValue(existing.value, value)) {
                    return false;
                }
                unlink(existing);
                return true;
            }
        }

        V replace(K key, V value) {
            synchronized (monitor) {
                Node<K, V> existing = findEqual(key);
                if (existing == null) {
                    return null;
                }
                V previous = existing.value;
                existing.value = value;
                return previous;
            }
        }

        boolean replace(K key, V oldValue, V newValue) {
            synchronized (monitor) {
                Node<K, V> existing = findEqual(key);
                if (existing == null || !sameValue(existing.value, oldValue)) {
                    return false;
                }
                existing.value = newValue;
                return true;
            }
        }

        private Node<K, V> findEqual(K key) {
            Node<K, V> node = lowerBound(key);
            while (node != null && node.key.compareTo(key) == 0) {
                if (node.key.equals(key)) {
                    return node;
                }
                node = node.next[0];
            }
            return null;
        }

        private Node<K, V> lowerBound(K key) {
            Node<K, V> current = head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                while (current.next[level] != null
                        && current.next[level].key.compareTo(key) < 0) {
                    current = current.next[level];
                }
            }
            return current.next[0];
        }

        @SuppressWarnings("unchecked")
        private Node<K, V>[] findPredecessors(K key) {
            Node<K, V>[] update = (Node<K, V>[]) new Node[MAX_LEVEL];
            Node<K, V> current = head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                while (current.next[level] != null
                        && current.next[level].key.compareTo(key) < 0) {
                    current = current.next[level];
                }
                update[level] = current;
            }
            return update;
        }

        private void unlink(Node<K, V> target) {
            Node<K, V> current = head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                while (current.next[level] != null
                        && current.next[level] != target
                        && current.next[level].key.compareTo(target.key) < 0) {
                    current = current.next[level];
                }
                if (current.next[level] == target) {
                    current.next[level] = target.next[level];
                }
            }
            count--;
        }

        private int randomLevel() {
            randomState ^= (randomState << 13);
            randomState ^= (randomState >>> 7);
            randomState ^= (randomState << 17);

            int level = 1;
            long bits = randomState;
            while (level < MAX_LEVEL && (bits & 1L) != 0L) {
                level++;
                bits >>>= 1;
            }
            return level;
        }

        void clearWhileLocked() {
            for (int i = 0; i < MAX_LEVEL; i++) {
                head.next[i] = null;
            }
            count = 0;
        }
    }
}
