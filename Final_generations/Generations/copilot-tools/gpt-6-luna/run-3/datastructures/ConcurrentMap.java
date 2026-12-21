@ConcurrentMap.ThreadSafe
public final class ConcurrentMap<K, V> {
    @interface ThreadSafe {}

    private static final int LOCK_COUNT = 64;
    private static final int MAX_CAPACITY = 1 << 30;

    private final Object[] locks = new Object[LOCK_COUNT];
    private final int[] stripeSizes = new int[LOCK_COUNT];
    private volatile Node<K, V>[] table;

    private static final class Node<K, V> {
        final int hash;
        final K key;
        final V value;
        Node<K, V> next;

        Node(int hash, K key, V value, Node<K, V> next) {
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    public ConcurrentMap() {
        this(16);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentMap(int initialCapacity) {
        if (initialCapacity <= 0) {
            throw new IllegalArgumentException("initialCapacity must be positive");
        }

        for (int i = 0; i < LOCK_COUNT; i++) {
            locks[i] = new Object();
        }

        int capacity = 16;
        while (capacity < initialCapacity && capacity < MAX_CAPACITY) {
            capacity <<= 1;
        }
        table = (Node<K, V>[]) new Node[capacity];
    }

    public V put(K key, V value) {
        requireKeyAndValue(key, value);
        int hash = spread(key.hashCode());
        int stripe = hash & (LOCK_COUNT - 1);
        boolean inserted = false;
        V previous = null;

        synchronized (locks[stripe]) {
            Node<K, V>[] currentTable = table;
            int index = hash & (currentTable.length - 1);
            for (Node<K, V> node = currentTable[index]; node != null; node = node.next) {
                if (node.hash == hash && node.key.equals(key)) {
                    previous = node.value;
                    currentTable[index] = new Node<>(hash, key, value, node.next);
                    return previous;
                }
            }

            currentTable[index] = new Node<>(hash, key, value, currentTable[index]);
            stripeSizes[stripe]++;
            inserted = true;
        }

        if (inserted) {
            resizeIfNeeded();
        }
        return previous;
    }

    public V putIfAbsent(K key, V value) {
        requireKeyAndValue(key, value);
        int hash = spread(key.hashCode());
        int stripe = hash & (LOCK_COUNT - 1);

        synchronized (locks[stripe]) {
            Node<K, V>[] currentTable = table;
            int index = hash & (currentTable.length - 1);
            for (Node<K, V> node = currentTable[index]; node != null; node = node.next) {
                if (node.hash == hash && node.key.equals(key)) {
                    return node.value;
                }
            }

            currentTable[index] = new Node<>(hash, key, value, currentTable[index]);
            stripeSizes[stripe]++;
        }

        resizeIfNeeded();
        return null;
    }

    public V get(K key) {
        requireKey(key);
        int hash = spread(key.hashCode());
        int stripe = hash & (LOCK_COUNT - 1);

        synchronized (locks[stripe]) {
            Node<K, V>[] currentTable = table;
            for (Node<K, V> node = currentTable[hash & (currentTable.length - 1)];
                 node != null; node = node.next) {
                if (node.hash == hash && node.key.equals(key)) {
                    return node.value;
                }
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);
        int hash = spread(key.hashCode());
        int stripe = hash & (LOCK_COUNT - 1);

        synchronized (locks[stripe]) {
            Node<K, V>[] currentTable = table;
            for (Node<K, V> node = currentTable[hash & (currentTable.length - 1)];
                 node != null; node = node.next) {
                if (node.hash == hash && node.key.equals(key)) {
                    return true;
                }
            }
            return false;
        }
    }

    public V remove(K key) {
        requireKey(key);
        int hash = spread(key.hashCode());
        int stripe = hash & (LOCK_COUNT - 1);

        synchronized (locks[stripe]) {
            Node<K, V>[] currentTable = table;
            int index = hash & (currentTable.length - 1);
            Node<K, V> previous = null;
            Node<K, V> node = currentTable[index];

            while (node != null) {
                if (node.hash == hash && node.key.equals(key)) {
                    if (previous == null) {
                        currentTable[index] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    stripeSizes[stripe]--;
                    return node.value;
                }
                previous = node;
                node = node.next;
            }
            return null;
        }
    }

    public boolean replace(K key, V oldValue, V newValue) {
        requireKeyAndValue(key, oldValue);
        requireValue(newValue);
        int hash = spread(key.hashCode());
        int stripe = hash & (LOCK_COUNT - 1);

        synchronized (locks[stripe]) {
            Node<K, V>[] currentTable = table;
            int index = hash & (currentTable.length - 1);
            for (Node<K, V> node = currentTable[index]; node != null; node = node.next) {
                if (node.hash == hash && node.key.equals(key)) {
                    if (node.value.equals(oldValue)) {
                        currentTable[index] = new Node<>(hash, key, newValue, node.next);
                        return true;
                    }
                    return false;
                }
            }
            return false;
        }
    }

    public V replace(K key, V value) {
        requireKeyAndValue(key, value);
        int hash = spread(key.hashCode());
        int stripe = hash & (LOCK_COUNT - 1);

        synchronized (locks[stripe]) {
            Node<K, V>[] currentTable = table;
            int index = hash & (currentTable.length - 1);
            for (Node<K, V> node = currentTable[index]; node != null; node = node.next) {
                if (node.hash == hash && node.key.equals(key)) {
                    V previous = node.value;
                    currentTable[index] = new Node<>(hash, key, value, node.next);
                    return previous;
                }
            }
            return null;
        }
    }

    public boolean containsValue(Object value) {
        requireValue(value);
        return containsValueWithLocks(0, value);
    }

    public int size() {
        return sizeWithLocks(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearWithLocks(0);
    }

    @SuppressWarnings("unchecked")
    private void resizeIfNeeded() {
        Node<K, V>[] currentTable = table;
        if (currentTable.length >= MAX_CAPACITY
                || approximateSize() <= currentTable.length - currentTable.length / 4) {
            return;
        }
        resizeWithLocks(0);
    }

    private int approximateSize() {
        int total = 0;
        for (int count : stripeSizes) {
            total += count;
        }
        return total;
    }

    @SuppressWarnings("unchecked")
    private void resizeWithLocks(int stripe) {
        synchronized (locks[stripe]) {
            if (stripe + 1 < LOCK_COUNT) {
                resizeWithLocks(stripe + 1);
                return;
            }

            Node<K, V>[] oldTable = table;
            if (oldTable.length >= MAX_CAPACITY
                    || approximateSize() <= oldTable.length - oldTable.length / 4) {
                return;
            }

            int newCapacity = oldTable.length << 1;
            Node<K, V>[] newTable = (Node<K, V>[]) new Node[newCapacity];
            for (Node<K, V> head : oldTable) {
                Node<K, V> node = head;
                while (node != null) {
                    Node<K, V> next = node.next;
                    int index = node.hash & (newCapacity - 1);
                    node.next = newTable[index];
                    newTable[index] = node;
                    node = next;
                }
            }
            table = newTable;
        }
    }

    private int sizeWithLocks(int stripe) {
        synchronized (locks[stripe]) {
            if (stripe + 1 < LOCK_COUNT) {
                return sizeWithLocks(stripe + 1);
            }

            int total = 0;
            for (int count : stripeSizes) {
                total += count;
            }
            return total;
        }
    }

    private boolean containsValueWithLocks(int stripe, Object value) {
        synchronized (locks[stripe]) {
            if (stripe + 1 < LOCK_COUNT) {
                return containsValueWithLocks(stripe + 1, value);
            }

            Node<K, V>[] currentTable = table;
            for (Node<K, V> head : currentTable) {
                for (Node<K, V> node = head; node != null; node = node.next) {
                    if (node.value.equals(value)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private void clearWithLocks(int stripe) {
        synchronized (locks[stripe]) {
            if (stripe + 1 < LOCK_COUNT) {
                clearWithLocks(stripe + 1);
                return;
            }

            table = (Node<K, V>[]) new Node[table.length];
            for (int i = 0; i < stripeSizes.length; i++) {
                stripeSizes[i] = 0;
            }
        }
    }

    private static int spread(int hash) {
        return hash ^ (hash >>> 16);
    }

    private static void requireKey(Object key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private static void requireValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    private static void requireKeyAndValue(Object key, Object value) {
        requireKey(key);
        requireValue(value);
    }
}
