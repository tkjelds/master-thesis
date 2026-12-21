@SkipListMap.ThreadSafe
public class SkipListMap<K extends Comparable<K>, V> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 32;
    private Node<K, V> head;

    public SkipListMap() {
        this.head = new Node<>(Integer.MIN_VALUE, null, MAX_LEVEL);
    }

    public V put(K key, V value) {
        synchronized (head) {
            Node<K, V> update[] = new Node[MAX_LEVEL];
            Node<K, V> current = head;

            for (int i = MAX_LEVEL - 1; i >= 0; i--) {
                while (current.forward[i] != null && current.forward[i].key.compareTo(key) < 0) {
                    current = current.forward[i];
                }
                update[i] = current;
            }

            Node<K, V> node = current.forward[0];
            if (node == null || !node.key.equals(key)) {
                int randomLevel = getRandomLevel();
                if (randomLevel > current.level) {
                    for (int i = current.level + 1; i < randomLevel; i++) {
                        update[i] = head;
                    }
                }

                node = new Node<>(key, value, randomLevel);
                for (int i = 0; i < node.level; i++) {
                    node.forward[i] = update[i].forward[i];
                    update[i].forward[i] = node;
                }

                return null;
            } else {
                V oldValue = node.value;
                node.value = value;
                return oldValue;
            }
        }
    }

    public V get(K key) {
        synchronized (head) {
            Node<K, V> current = head;
            for (int i = MAX_LEVEL - 1; i >= 0; i--) {
                while (current.forward[i] != null && current.forward[i].key.compareTo(key) < 0) {
                    current = current.forward[i];
                }
            }

            Node<K, V> node = current.forward[0];
            if (node != null && node.key.equals(key)) {
                return node.value;
            } else {
                return null;
            }
        }
    }

    public V remove(K key) {
        synchronized (head) {
            Node<K, V> update[] = new Node[MAX_LEVEL];
            Node<K, V> current = head;

            for (int i = MAX_LEVEL - 1; i >= 0; i--) {
                while (current.forward[i] != null && current.forward[i].key.compareTo(key) < 0) {
                    current = current.forward[i];
                }
                update[i] = current;
            }

            Node<K, V> node = current.forward[0];
            if (node != null && node.key.equals(key)) {
                for (int i = 0; i < node.level; i++) {
                    update[i].forward[i] = node.forward[i];
                }

                V oldValue = node.value;
                while (head.level > 1 && head.forward[MAX_LEVEL - 1] == null) {
                    MAX_LEVEL--;
                }

                return oldValue;
            } else {
                return null;
            }
        }
    }

    private int getRandomLevel() {
        int level = 1;
        while (level < MAX_LEVEL && Math.random() < 0.5) {
            level++;
        }
        return level;
    }

    private static class Node<K, V> {
        K key;
        V value;
        int level;
        Node<K, V>[] forward;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int level) {
            this.key = key;
            this.value = value;
            this.level = level;
            this.forward = new Node[level];
        }
    }
}
