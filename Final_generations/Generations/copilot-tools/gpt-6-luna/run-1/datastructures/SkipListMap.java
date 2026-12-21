@SkipListMap.ThreadSafe
public final class SkipListMap<K extends Comparable<? super K>, V> {
    @interface ThreadSafe {}

    private static final int SHARD_COUNT = 16;
    private static final int MAX_LEVEL = 16;

    private final Shard<K, V>[] shards;

    @SuppressWarnings("unchecked")
    public SkipListMap() {
        shards = (Shard<K, V>[]) new Shard[SHARD_COUNT];
        for (int i = 0; i < SHARD_COUNT; i++) {
            shards[i] = new Shard<K, V>(i + 1);
        }
    }

    public V get(K key) {
        requireKey(key);
        Shard<K, V> shard = shardFor(key);
        synchronized (shard) {
            Node<K, V> node = shard.find(key);
            return node == null ? null : node.value;
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);
        Shard<K, V> shard = shardFor(key);
        synchronized (shard) {
            return shard.find(key) != null;
        }
    }

    public V put(K key, V value) {
        requireKey(key);
        Shard<K, V> shard = shardFor(key);
        synchronized (shard) {
            @SuppressWarnings("unchecked")
            Node<K, V>[] update = (Node<K, V>[]) new Node[MAX_LEVEL];

            Node<K, V> current = shard.head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                Node<K, V> next = current.next[level];
                while (next != null && next.key.compareTo(key) < 0) {
                    current = next;
                    next = current.next[level];
                }
                update[level] = current;
            }

            Node<K, V> existing = update[0].next[0];
            if (existing != null && existing.key.compareTo(key) == 0) {
                V previous = existing.value;
                existing.value = value;
                return previous;
            }

            int level = shard.nextLevel();
            Node<K, V> inserted = new Node<K, V>(key, value, level);
            for (int i = 0; i < level; i++) {
                inserted.next[i] = update[i].next[i];
                update[i].next[i] = inserted;
            }
            shard.size++;
            return null;
        }
    }

    public V remove(K key) {
        requireKey(key);
        Shard<K, V> shard = shardFor(key);
        synchronized (shard) {
            @SuppressWarnings("unchecked")
            Node<K, V>[] update = (Node<K, V>[]) new Node[MAX_LEVEL];

            Node<K, V> current = shard.head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                Node<K, V> next = current.next[level];
                while (next != null && next.key.compareTo(key) < 0) {
                    current = next;
                    next = current.next[level];
                }
                update[level] = current;
            }

            Node<K, V> existing = update[0].next[0];
            if (existing == null || existing.key.compareTo(key) != 0) {
                return null;
            }

            for (int i = 0; i < existing.next.length; i++) {
                update[i].next[i] = existing.next[i];
            }
            shard.size--;
            return existing.value;
        }
    }

    public int size() {
        return sizeLocked(0);
    }

    private int sizeLocked(int index) {
        if (index == SHARD_COUNT) {
            int total = 0;
            for (int i = 0; i < SHARD_COUNT; i++) {
                total += shards[i].size;
            }
            return total;
        }
        synchronized (shards[index]) {
            return sizeLocked(index + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearLocked(0);
    }

    private void clearLocked(int index) {
        if (index == SHARD_COUNT) {
            for (int i = 0; i < SHARD_COUNT; i++) {
                Shard<K, V> shard = shards[i];
                shard.head = new Node<K, V>(null, null, MAX_LEVEL);
                shard.size = 0;
            }
            return;
        }
        synchronized (shards[index]) {
            clearLocked(index + 1);
        }
    }

    private Shard<K, V> shardFor(K key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return shards[hash & (SHARD_COUNT - 1)];
    }

    private static void requireKey(Object key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private static final class Shard<K extends Comparable<? super K>, V> {
        private Node<K, V> head;
        private int size;
        private int randomState;

        private Shard(int seed) {
            head = new Node<K, V>(null, null, MAX_LEVEL);
            randomState = seed;
        }

        private Node<K, V> find(K key) {
            Node<K, V> current = head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                Node<K, V> next = current.next[level];
                while (next != null && next.key.compareTo(key) < 0) {
                    current = next;
                    next = current.next[level];
                }
            }
            Node<K, V> candidate = current.next[0];
            return candidate != null && candidate.key.compareTo(key) == 0
                    ? candidate : null;
        }

        private int nextLevel() {
            int value = randomState;
            value ^= value << 13;
            value ^= value >>> 17;
            value ^= value << 5;
            randomState = value == 0 ? 1 : value;

            int level = 1;
            while (level < MAX_LEVEL && (value & 1) == 0) {
                level++;
                value >>>= 1;
            }
            return level;
        }
    }

    private static final class Node<K, V> {
        private final K key;
        private V value;
        private final Node<K, V>[] next;

        @SuppressWarnings("unchecked")
        private Node(K key, V value, int level) {
            this.key = key;
            this.value = value;
            next = (Node<K, V>[]) new Node[level];
        }
    }
}
