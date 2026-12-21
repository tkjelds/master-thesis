@ConcurrentDictionary.ThreadSafe
public class ConcurrentDictionary {
    @interface ThreadSafe {}

    private final Entry[] buckets;
    private final static int DEFAULT_CAPACITY = 16;

    public ConcurrentDictionary() {
        this(DEFAULT_CAPACITY);
    }

    public ConcurrentDictionary(int capacity) {
        buckets = new Entry[capacity];
        for (int i = 0; i < capacity; i++) {
            buckets[i] = new Entry();
        }
    }

    public void put(String key, String value) {
        int index = hash(key);
        synchronized (getLock(index)) {
            Entry entry = buckets[index];
            Node node = entry.head;
            while (node != null) {
                if (key.equals(node.key)) {
                    node.value = value;
                    return;
                }
                node = node.next;
            }
            Node newNode = new Node(key, value);
            newNode.next = entry.head;
            entry.head = newNode;
        }
    }

    public String get(String key) {
        int index = hash(key);
        synchronized (getLock(index)) {
            Entry entry = buckets[index];
            Node node = entry.head;
            while (node != null) {
                if (key.equals(node.key)) {
                    return node.value;
                }
                node = node.next;
            }
            return null;
        }
    }

    public void remove(String key) {
        int index = hash(key);
        synchronized (getLock(index)) {
            Entry entry = buckets[index];
            Node node = entry.head;
            Node prev = null;
            while (node != null) {
                if (key.equals(node.key)) {
                    if (prev == null) {
                        entry.head = node.next;
                    } else {
                        prev.next = node.next;
                    }
                    return;
                }
                prev = node;
                node = node.next;
            }
        }
    }

    private int hash(String key) {
        return key.hashCode() % buckets.length;
    }

    private Object getLock(int index) {
        return new Object();
    }

    private static class Entry {
        Node head;
    }

    private static class Node {
        String key;
        String value;
        Node next;

        Node(String key, String value) {
            this.key = key;
            this.value = value;
        }
    }
}
