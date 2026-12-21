@SkipListMap.ThreadSafe
public final class SkipListMap<K extends Comparable<? super K>, V> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 31;

    private static final class Link<K, V> {
        volatile Node<K, V> next;
    }

    private static final class Node<K, V> {
        final K key;
        volatile V value;
        final Link<K, V>[] links;
        volatile boolean fullyLinked;
        volatile boolean marked;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int topLevel) {
            this.key = key;
            this.value = value;
            links = (Link<K, V>[]) new Link<?, ?>[topLevel + 1];
            for (int i = 0; i < links.length; i++) {
                links[i] = new Link<K, V>();
            }
        }
    }

    private final Node<K, V> head = new Node<K, V>(null, null, MAX_LEVEL);
    private final Object countLock = new Object();
    private final Object randomLock = new Object();
    private long count;
    private long randomState = System.nanoTime() ^ 0x9e3779b97f4a7c15L;

    public SkipListMap() {
        head.fullyLinked = true;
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

    @SuppressWarnings("unchecked")
    private Node<K, V>[] nodeArray() {
        return (Node<K, V>[]) new Node<?, ?>[MAX_LEVEL + 1];
    }

    private int randomLevel() {
        synchronized (randomLock) {
            randomState += 0x9e3779b97f4a7c15L;
            long bits = randomState;
            bits = (bits ^ (bits >>> 30)) * 0xbf58476d1ce4e5b9L;
            bits = (bits ^ (bits >>> 27)) * 0x94d049bb133111ebL;
            bits ^= bits >>> 31;
            int level = 0;
            while (level < MAX_LEVEL && (bits & 1L) != 0) {
                level++;
                bits >>>= 1;
            }
            return level;
        }
    }

    private void awaitReady(Node<K, V> node) {
        boolean interrupted = false;
        synchronized (node) {
            while (!node.fullyLinked && !node.marked) {
                try {
                    node.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void find(K key, Node<K, V>[] preds, Node<K, V>[] succs) {
        retry:
        for (;;) {
            Node<K, V> pred = head;
            for (int level = MAX_LEVEL; level >= 0; level--) {
                Node<K, V> current = pred.links[level].next;
                while (current != null) {
                    if (!current.fullyLinked || current.marked) {
                        awaitReady(current);
                        continue retry;
                    }
                    if (current.key.compareTo(key) >= 0) {
                        break;
                    }
                    pred = current;
                    current = pred.links[level].next;
                }
                preds[level] = pred;
                succs[level] = current;
            }
            return;
        }
    }

    public V get(K key) {
        requireKey(key);
        Node<K, V>[] preds = nodeArray();
        Node<K, V>[] succs = nodeArray();
        find(key, preds, succs);
        Node<K, V> node = succs[0];
        if (node == null || node.key.compareTo(key) != 0 || node.marked) {
            return null;
        }
        return node.value;
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    public V put(K key, V value) {
        return putInternal(key, value, false);
    }

    public V putIfAbsent(K key, V value) {
        return putInternal(key, value, true);
    }

    private V putInternal(K key, V value, boolean onlyIfAbsent) {
        requireKey(key);
        requireValue(value);
        Node<K, V>[] preds = nodeArray();
        Node<K, V>[] succs = nodeArray();
        int topLevel = -1;
        for (;;) {
            find(key, preds, succs);
            Node<K, V> existing = succs[0];
            if (existing != null && existing.key.compareTo(key) == 0) {
                synchronized (existing) {
                    if (!existing.marked) {
                        V previous = existing.value;
                        if (!onlyIfAbsent) {
                            existing.value = value;
                        }
                        return previous;
                    }
                }
                continue;
            }
            if (topLevel < 0) {
                topLevel = randomLevel();
            }
            Node<K, V> node = new Node<K, V>(key, value, topLevel);
            if (link(node, preds, succs, 0)) {
                return null;
            }
        }
    }

    private boolean link(Node<K, V> node, Node<K, V>[] preds,
                         Node<K, V>[] succs, int level) {
        if (level == node.links.length) {
            for (int i = 0; i < node.links.length; i++) {
                node.links[i].next = succs[i];
            }
            for (int i = 0; i < node.links.length; i++) {
                preds[i].links[i].next = node;
            }
            synchronized (node) {
                synchronized (countLock) {
                    node.fullyLinked = true;
                    count++;
                }
                node.notifyAll();
            }
            return true;
        }
        Node<K, V> pred = preds[level];
        synchronized (pred) {
            Node<K, V> succ = succs[level];
            if (pred.marked || (succ != null && succ.marked)
                    || pred.links[level].next != succ) {
                return false;
            }
            return link(node, preds, succs, level + 1);
        }
    }

    public V remove(K key) {
        requireKey(key);
        Node<K, V>[] preds = nodeArray();
        Node<K, V>[] succs = nodeArray();
        for (;;) {
            find(key, preds, succs);
            Node<K, V> node = succs[0];
            if (node == null || node.key.compareTo(key) != 0) {
                return null;
            }
            synchronized (node) {
                if (node.marked) {
                    continue;
                }
                V previous = node.value;
                if (unlink(node, preds, succs, 0)) {
                    return previous;
                }
            }
        }
    }

    private boolean unlink(Node<K, V> node, Node<K, V>[] preds,
                           Node<K, V>[] succs, int level) {
        if (level == node.links.length) {
            synchronized (countLock) {
                node.marked = true;
                count--;
            }
            for (int i = node.links.length - 1; i >= 0; i--) {
                preds[i].links[i].next = node.links[i].next;
            }
            return true;
        }
        Node<K, V> pred = preds[level];
        synchronized (pred) {
            if (pred.marked || succs[level] != node
                    || pred.links[level].next != node) {
                return false;
            }
            return unlink(node, preds, succs, level + 1);
        }
    }

    public int size() {
        synchronized (countLock) {
            return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
        }
    }

    public boolean isEmpty() {
        synchronized (countLock) {
            return count == 0;
        }
    }
}
