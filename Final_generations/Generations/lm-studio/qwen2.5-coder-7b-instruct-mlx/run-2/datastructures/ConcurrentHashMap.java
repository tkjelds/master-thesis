@ConcurrentHashMap.ThreadSafe
public class ConcurrentHashMap<K, V> {
    @interface ThreadSafe {}

    private final Node<K, V>[] table;
    private int size;

    public ConcurrentHashMap() {
        this.table = (Node<K, V>[]) new Node<?, ?>[16];
        this.size = 0;
    }

    public V put(K key, V value) {
        synchronized (this) {
            int index = hash(key);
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
            size++;
            return null;
        }
    }

    public V get(K key) {
        synchronized (this) {
            int index = hash(key);
            Node<K, V> node = table[index];
            while (node != null) {
                if (node.key.equals(key)) {
                    return node.value;
                }
                node = node.next;
            }
            return null;
        }
    }

    public V remove(K key) {
        synchronized (this) {
            int index = hash(key);
            Node<K, V> node = table[index];
            Node<K, V> prev = null;
            while (node != null) {
                if (node.key.equals(key)) {
                    V oldValue = node.value;
                    if (prev == null) {
                        table[index] = node.next;
                    } else {
                        prev.next = node.next;
                    }
                    size--;
                    return oldValue;
                }
                prev = node;
                node = node.next;
            }
            return null;
        }
    }

    public int size() {
        synchronized (this) {
            return size;
        }
    }

    private static final int hash(Object key) {
        int h;
        return (key == null) ? 0 : (h = key.hashCode()) ^ (h >>> 16);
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
}
