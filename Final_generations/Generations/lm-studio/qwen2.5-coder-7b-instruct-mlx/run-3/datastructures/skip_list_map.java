@SkipListNode.ThreadSafe
class SkipListNode<K extends Comparable<K>, V> {
    @interface ThreadSafe {}

    K key;
    V value;
    SkipListNode<K, V>[] forward;

    @SuppressWarnings("unchecked")
    public SkipListNode(K key, V value, int level) {
        this.key = key;
        this.value = value;
        this.forward = new SkipListNode[level + 1];
    }
}

@SkipListMap.ThreadSafe
class SkipListMap<K extends Comparable<K>, V> {
    @interface ThreadSafe {}

    private static final double P = 0.5;
    private int level;
    private SkipListNode<K, V> header;

    @SuppressWarnings("unchecked")
    public SkipListMap() {
        level = 1;
        header = new SkipListNode<>(null, null, level);
    }

    @SuppressWarnings("unchecked")
    public V get(K key) {
        synchronized (header) {
            SkipListNode<K, V> current = header;
            for (int i = level; i >= 0; i--) {
                while (current.forward[i] != null && current.forward[i].key.compareTo(key) < 0) {
                    current = current.forward[i];
                }
            }
            if (current.forward[0] != null && current.forward[0].key.compareTo(key) == 0) {
                return current.forward[0].value;
            }
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    public V put(K key, V value) {
        synchronized (header) {
            SkipListNode<K, V>[] update = new SkipListNode[level + 1];
            SkipListNode<K, V> current = header;
            for (int i = level; i >= 0; i--) {
                while (current.forward[i] != null && current.forward[i].key.compareTo(key) < 0) {
                    current = current.forward[i];
                }
                update[i] = current;
            }
            if (current.forward[0] != null && current.forward[0].key.compareTo(key) == 0) {
                V oldValue = current.forward[0].value;
                current.forward[0].value = value;
                return oldValue;
            }

            int newLevel = randomLevel();
            if (newLevel > level) {
                for (int i = level + 1; i <= newLevel; i++) {
                    update[i] = header;
                }
                level = newLevel;
            }

            SkipListNode<K, V> newNode = new SkipListNode<>(key, value, newLevel);
            for (int i = 0; i <= newLevel; i++) {
                newNode.forward[i] = update[i].forward[i];
                update[i].forward[i] = newNode;
            }
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    public V remove(K key) {
        synchronized (header) {
            SkipListNode<K, V>[] update = new SkipListNode[level + 1];
            SkipListNode<K, V> current = header;
            for (int i = level; i >= 0; i--) {
                while (current.forward[i] != null && current.forward[i].key.compareTo(key) < 0) {
                    current = current.forward[i];
                }
                update[i] = current;
            }

            if (current.forward[0] != null && current.forward[0].key.compareTo(key) == 0) {
                V oldValue = current.forward[0].value;
                for (int i = 0; i <= level; i++) {
                    if (update[i].forward[i] != current.forward[i]) {
                        break;
                    }
                    update[i].forward[i] = current.forward[i].forward[i];
                }

                while (level > 0 && header.forward[level] == null) {
                    level--;
                }

                return oldValue;
            }
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private int randomLevel() {
        int level = 1;
        while (level < level && Math.random() < P) {
            level++;
        }
        return level;
    }

    @SuppressWarnings("unchecked")
    public boolean containsKey(K key) {
        return get(key) != null;
    }

    @SuppressWarnings("unchecked")
    public int size() {
        synchronized (header) {
            int size = 0;
            SkipListNode<K, V> current = header.forward[0];
            while (current != null) {
                size++;
                current = current.forward[0];
            }
            return size;
        }
    }

    @SuppressWarnings("unchecked")
    public boolean isEmpty() {
        synchronized (header) {
            return size() == 0;
        }
    }

    @SuppressWarnings("unchecked")
    public void clear() {
        synchronized (header) {
            for (int i = 0; i <= level; i++) {
                header.forward[i] = null;
            }
            level = 1;
        }
    }

    @SuppressWarnings("unchecked")
    public K firstKey() {
        synchronized (header) {
            SkipListNode<K, V> current = header.forward[0];
            if (current == null) {
                throw new NoSuchElementException();
            }
            return current.key;
        }
    }

    @SuppressWarnings("unchecked")
    public K lastKey() {
        synchronized (header) {
            SkipListNode<K, V> current = header;
            while (current.forward[0] != null) {
                current = current.forward[0];
            }
            if (current == header) {
                throw new NoSuchElementException();
            }
            return current.key;
        }
    }

    @SuppressWarnings("unchecked")
    public Set<K> keySet() {
        synchronized (header) {
            Set<K> set = new HashSet<>();
            SkipListNode<K, V> current = header.forward[0];
            while (current != null) {
                set.add(current.key);
                current = current.forward[0];
            }
            return set;
        }
    }

    @SuppressWarnings("unchecked")
    public Collection<V> values() {
        synchronized (header) {
            Collection<V> collection = new ArrayList<>();
            SkipListNode<K, V> current = header.forward[0];
            while (current != null) {
                collection.add(current.value);
                current = current.forward[0];
            }
            return collection;
        }
    }

    @SuppressWarnings("unchecked")
    public Set<Map.Entry<K, V>> entrySet() {
        synchronized (header) {
            Set<Map.Entry<K, V>> set = new HashSet<>();
            SkipListNode<K, V> current = header.forward[0];
            while (current != null) {
                set.add(new AbstractMap.SimpleEntry<>(current.key, current.value));
                current = current.forward[0];
            }
            return set;
        }
    }
}
