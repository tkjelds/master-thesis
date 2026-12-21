@SkipListMap.ThreadSafe
class SkipListMap<K extends Comparable<K>, V> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 32;
    private Node head;
    private int level;

    public SkipListMap() {
        head = new Node(null, null, MAX_LEVEL);
        level = 1;
    }

    private class Node {
        K key;
        V value;
        Node[] next;

        public Node(K key, V value, int level) {
            this.key = key;
            this.value = value;
            this.next = new Node[level];
        }
    }

    public V put(K key, V value) {
        synchronized (head) {
            Node[] update = new Node[MAX_LEVEL];
            Node current = head;

            for (int i = level - 1; i >= 0; i--) {
                while (current.next[i] != null && current.next[i].key.compareTo(key) < 0) {
                    current = current.next[i];
                }
                update[i] = current;
            }

            if (current.next[0] != null && current.next[0].key.equals(key)) {
                V oldValue = current.next[0].value;
                current.next[0].value = value;
                return oldValue;
            }

            Node newNode = new Node(key, value, randomLevel());
            for (int i = 0; i < newNode.level; i++) {
                newNode.next[i] = update[i].next[i];
                update[i].next[i] = newNode;
            }

            if (newNode.level > level) {
                for (int i = level; i < newNode.level; i++) {
                    update[i].next[i] = newNode;
                }
                level = newNode.level;
            }

            return null;
        }
    }

    public V get(K key) {
        synchronized (head) {
            Node current = head;

            for (int i = level - 1; i >= 0; i--) {
                while (current.next[i] != null && current.next[i].key.compareTo(key) < 0) {
                    current = current.next[i];
                }
            }

            if (current.next[0] != null && current.next[0].key.equals(key)) {
                return current.next[0].value;
            }

            return null;
        }
    }

    public V remove(K key) {
        synchronized (head) {
            Node[] update = new Node[MAX_LEVEL];
            Node current = head;

            for (int i = level - 1; i >= 0; i--) {
                while (current.next[i] != null && current.next[i].key.compareTo(key) < 0) {
                    current = current.next[i];
                }
                update[i] = current;
            }

            if (current.next[0] != null && current.next[0].key.equals(key)) {
                V oldValue = current.next[0].value;
                for (int i = 0; i < current.next[0].level; i++) {
                    update[i].next[i] = current.next[0].next[i];
                }

                while (level > 1 && head.next[level - 1] == null) {
                    level--;
                }

                return oldValue;
            }

            return null;
        }
    }

    private int randomLevel() {
        int level = 1;
        while (level < MAX_LEVEL && Math.random() < 0.5) {
            level++;
        }
        return level;
    }
}
