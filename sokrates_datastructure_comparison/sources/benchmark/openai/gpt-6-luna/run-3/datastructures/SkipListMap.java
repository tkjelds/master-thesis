@SkipListMap.ThreadSafe
public final class SkipListMap<K extends Comparable<K>, V> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 16;

    private static final class Node {
        final Object key;
        volatile Object value;
        volatile boolean deleted;
        final Node[] next;

        Node(Object key, Object value, int level) {
            this.key = key;
            this.value = value;
            this.next = new Node[level];
        }
    }

    private final Node head = new Node(null, null, MAX_LEVEL);
    private final Object countMonitor = new Object();
    private volatile int count;

    public SkipListMap() {
    }

    private int compare(Node node, K key) {
        return ((K) node.key).compareTo(key);
    }

    private void checkKey(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private int levelFor(K key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        hash *= 0x7feb352d;
        hash ^= hash >>> 15;

        int level = 1;
        while (level < MAX_LEVEL && (hash & 1) == 0) {
            level++;
            hash >>>= 1;
        }
        return level;
    }

    private Node findNode(K key) {
        Node current = head.next[0];
        while (current != null) {
            int comparison = compare(current, key);
            if (comparison >= 0) {
                return comparison == 0 ? current : null;
            }
            current = current.next[0];
        }
        return null;
    }

    private Node findPredecessor(K key) {
        Node current = head;
        Node next = current.next[0];

        while (next != null && compare(next, key) < 0) {
            current = next;
            next = current.next[0];
        }
        return current;
    }

    private void unlinkDeleted(Node target) {
        for (;;) {
            Node predecessor = head;
            Node next = predecessor.next[0];

            while (next != null && next != target) {
                predecessor = next;
                next = predecessor.next[0];
            }

            if (next == null) {
                return;
            }

            synchronized (predecessor) {
                synchronized (target) {
                    if (predecessor.next[0] == target && target.deleted) {
                        predecessor.next[0] = target.next[0];
                        return;
                    }
                }
            }
        }
    }

    private void addUpperLevels(Node node) {
        for (int level = 1; level < node.next.length; level++) {
            for (;;) {
                Node predecessor = head;
                Node current = head.next[0];

                while (current != null && compare(current, (K) node.key) < 0) {
                    if (!current.deleted && current.next.length > level) {
                        predecessor = current;
                    }
                    current = current.next[0];
                }

                if (predecessor.deleted) {
                    continue;
                }

                synchronized (predecessor) {
                    if (predecessor.deleted) {
                        continue;
                    }

                    Node next = predecessor.next[level];
                    if (next != null && compare(next, (K) node.key) < 0) {
                        continue;
                    }
                    if (next != null && compare(next, (K) node.key) == 0) {
                        break;
                    }

                    node.next[level] = next;
                    predecessor.next[level] = node;
                    break;
                }
            }
        }
    }

    private void removeUpperLevels(Node target) {
        for (int level = 1; level < target.next.length; level++) {
            Node predecessor = head;
            Node current = predecessor.next[level];

            while (current != null && compare(current, (K) target.key) < 0) {
                predecessor = current;
                current = current.next[level];
            }

            if (current == target) {
                synchronized (predecessor) {
                    if (predecessor.next[level] == target) {
                        predecessor.next[level] = target.next[level];
                    }
                }
            }
        }
    }

    public V get(K key) {
        checkKey(key);
        Node node = findNode(key);
        if (node == null || node.deleted) {
            return null;
        }
        return (V) node.value;
    }

    public boolean containsKey(K key) {
        checkKey(key);
        Node node = findNode(key);
        return node != null && !node.deleted;
    }

    public V put(K key, V value) {
        checkKey(key);

        for (;;) {
            Node existing = findNode(key);
            if (existing != null) {
                synchronized (existing) {
                    if (existing.deleted) {
                        // The removed node will be unlinked before this key can be reinserted.
                    } else {
                        V previous = (V) existing.value;
                        existing.value = value;
                        return previous;
                    }
                }

                unlinkDeleted(existing);
                continue;
            }

            Node predecessor = findPredecessor(key);
            Node successor = predecessor.next[0];
            Node inserted = new Node(key, value, levelFor(key));

            synchronized (predecessor) {
                if (predecessor.deleted || predecessor.next[0] != successor) {
                    continue;
                }

                if (successor != null && compare(successor, key) == 0) {
                    continue;
                }

                synchronized (countMonitor) {
                    inserted.next[0] = successor;
                    predecessor.next[0] = inserted;
                    count++;
                }
            }

            addUpperLevels(inserted);
            return null;
        }
    }

    public V putIfAbsent(K key, V value) {
        checkKey(key);

        for (;;) {
            Node existing = findNode(key);
            if (existing != null) {
                synchronized (existing) {
                    if (!existing.deleted && existing.value != null) {
                        return (V) existing.value;
                    }
                    if (!existing.deleted) {
                        existing.value = value;
                        return null;
                    }
                }

                unlinkDeleted(existing);
                continue;
            }

            Node predecessor = findPredecessor(key);
            Node successor = predecessor.next[0];
            Node inserted = new Node(key, value, levelFor(key));

            synchronized (predecessor) {
                if (predecessor.deleted || predecessor.next[0] != successor) {
                    continue;
                }
                if (successor != null && compare(successor, key) == 0) {
                    continue;
                }

                synchronized (countMonitor) {
                    inserted.next[0] = successor;
                    predecessor.next[0] = inserted;
                    count++;
                }
            }

            addUpperLevels(inserted);
            return null;
        }
    }

    public V remove(K key) {
        checkKey(key);

        for (;;) {
            Node node = findNode(key);
            if (node == null) {
                return null;
            }

            V previous;
            synchronized (node) {
                if (node.deleted) {
                    previous = null;
                } else {
                    synchronized (countMonitor) {
                        previous = (V) node.value;
                        node.deleted = true;
                        count--;
                    }
                }
            }

            if (node.deleted) {
                unlinkDeleted(node);
                removeUpperLevels(node);
                return previous;
            }
        }
    }

    public boolean replace(K key, V value) {
        checkKey(key);

        Node node = findNode(key);
        if (node == null) {
            return false;
        }

        synchronized (node) {
            if (node.deleted) {
                return false;
            }
            node.value = value;
            return true;
        }
    }

    public V replace(K key, V value, boolean returnPrevious) {
        checkKey(key);

        Node node = findNode(key);
        if (node == null) {
            return null;
        }

        synchronized (node) {
            if (node.deleted) {
                return null;
            }
            V previous = (V) node.value;
            node.value = value;
            return returnPrevious ? previous : null;
        }
    }

    public int size() {
        synchronized (countMonitor) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }
}
