@ThreadSafeMap.ThreadSafe
public class ThreadSafeMap<K, V> {
    @interface ThreadSafe {}

    private final Node<K, V>[] table;
    private static final int INITIAL_CAPACITY = 16;

    @SuppressWarnings("unchecked")
    public ThreadSafeMap() {
        table = new Node[INITIAL_CAPACITY];
    }

    private static class Node<K, V> {
        final K key;
        V value;
        Node<K, V> next;

        Node(K key, V value) {
            this.key = key;
            this.value = value;
        }
    }

    public V get(K key) {
        int index = getIndex(key);
        Node<K, V> node = table[index];
        while (node != null) {
            if (node.key.equals(key)) {
                return node.value;
            }
            node = node.next;
        }
        return null;
    }

    public V put(K key, V value) {
        int index = getIndex(key);
        synchronized (table[index]) {
            Node<K, V> node = table[index];
            while (node != null) {
                if (node.key.equals(key)) {
                    V oldValue = node.value;
                    node.value = value;
                    return oldValue;
                }
                node = node.next;
            }
            Node<K, V> newNode = new Node<>(key, value);
            newNode.next = table[index];
            table[index] = newNode;
        }
        return null;
    }

    public V remove(K key) {
        int index = getIndex(key);
        synchronized (table[index]) {
            Node<K, V> node = table[index];
            Node<K, V> prev = null;
            while (node != null) {
                if (node.key.equals(key)) {
                    V value = node.value;
                    if (prev == null) {
                        table[index] = node.next;
                    } else {
                        prev.next = node.next;
                    }
                    return value;
                }
                prev = node;
                node = node.next;
            }
        }
        return null;
    }

    private int getIndex(K key) {
        return Math.abs(key.hashCode()) % table.length;
    }
}
