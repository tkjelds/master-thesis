@ConcurrentSkipListMap.ThreadSafe
public final class ConcurrentSkipListMap<K extends Comparable<? super K>, V> {
    @interface ThreadSafe {}

    private static final int LEVELS = 32;

    private static final class Node<K, V> {
        final K key;
        V value;
        final Node<K, V>[] next;
        final boolean[] marked;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int levels) {
            this.key = key;
            this.value = value;
            this.next = (Node<K, V>[]) new Node<?, ?>[levels];
            this.marked = new boolean[levels];
        }
    }

    private final Node<K, V> head = new Node<K, V>(null, null, LEVELS);
    private final Object randomLock = new Object();
    private int randomState = 0x6d2b79f5;

    // Ordinary operations share the gate; whole-map operations take it exclusively.
    private final Object gate = new Object();
    private int active;
    private int waitingExclusive;
    private boolean exclusive;

    private void enter() {
        boolean interrupted = false;
        synchronized (gate) {
            while (exclusive || waitingExclusive != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            active++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leave() {
        synchronized (gate) {
            active--;
            if (active == 0) {
                gate.notifyAll();
            }
        }
    }

    private void enterExclusive() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingExclusive++;
            while (exclusive || active != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingExclusive--;
            exclusive = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveExclusive() {
        synchronized (gate) {
            exclusive = false;
            gate.notifyAll();
        }
    }

    private int randomLevel() {
        int x;
        synchronized (randomLock) {
            x = randomState;
            x ^= x << 13;
            x ^= x >>> 17;
            x ^= x << 5;
            randomState = x;
        }
        int level = 1;
        while (level < LEVELS && (x & 1) != 0) {
            level++;
            x >>>= 1;
        }
        return level;
    }

    private boolean link(Node<K, V> node, int level,
                         Node<K, V> expected, Node<K, V> update) {
        synchronized (node) {
            if (node.marked[level] || node.next[level] != expected) {
                return false;
            }
            node.next[level] = update;
            return true;
        }
    }

    @SuppressWarnings("unchecked")
    private Node<K, V>[] newPath() {
        return (Node<K, V>[]) new Node<?, ?>[LEVELS];
    }

    private boolean find(K key, Node<K, V>[] predecessors, Node<K, V>[] successors) {
        retry:
        for (;;) {
            Node<K, V> predecessor = head;
            for (int level = LEVELS - 1; level >= 0; level--) {
                Node<K, V> current;
                synchronized (predecessor) {
                    current = predecessor.next[level];
                }
                while (current != null) {
                    Node<K, V> next;
                    boolean deleted;
                    synchronized (current) {
                        next = current.next[level];
                        deleted = current.marked[level];
                    }
                    if (deleted) {
                        if (!link(predecessor, level, current, next)) {
                            continue retry;
                        }
                        current = next;
                    } else if (current.key.compareTo(key) < 0) {
                        predecessor = current;
                        current = next;
                    } else {
                        break;
                    }
                }
                predecessors[level] = predecessor;
                successors[level] = current;
            }
            return successors[0] != null && successors[0].key.compareTo(key) == 0;
        }
    }

    private void checkKey(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private void checkValue(V value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    public V get(K key) {
        checkKey(key);
        enter();
        try {
            Node<K, V>[] predecessors = newPath();
            Node<K, V>[] successors = newPath();
            for (;;) {
                if (!find(key, predecessors, successors)) {
                    return null;
                }
                Node<K, V> node = successors[0];
                synchronized (node) {
                    if (!node.marked[0]) {
                        return node.value;
                    }
                }
            }
        } finally {
            leave();
        }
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
        checkKey(key);
        checkValue(value);
        enter();
        try {
            Node<K, V>[] predecessors = newPath();
            Node<K, V>[] successors = newPath();
            Node<K, V> inserted = null;
            for (;;) {
                if (find(key, predecessors, successors)) {
                    Node<K, V> node = successors[0];
                    synchronized (node) {
                        if (!node.marked[0]) {
                            V old = node.value;
                            if (!onlyIfAbsent) {
                                node.value = value;
                            }
                            return old;
                        }
                    }
                } else {
                    if (inserted == null) {
                        inserted = new Node<K, V>(key, value, randomLevel());
                    }
                    for (int level = 0; level < inserted.next.length; level++) {
                        inserted.next[level] = successors[level];
                    }
                    if (!link(predecessors[0], 0, successors[0], inserted)) {
                        continue;
                    }
                    for (int level = 1; level < inserted.next.length; level++) {
                        for (;;) {
                            synchronized (inserted) {
                                if (inserted.marked[0]) {
                                    return null;
                                }
                                inserted.next[level] = successors[level];
                            }
                            if (link(predecessors[level], level, successors[level], inserted)) {
                                break;
                            }
                            find(key, predecessors, successors);
                        }
                    }
                    return null;
                }
            }
        } finally {
            leave();
        }
    }

    public V remove(K key) {
        checkKey(key);
        enter();
        try {
            Node<K, V>[] predecessors = newPath();
            Node<K, V>[] successors = newPath();
            for (;;) {
                if (!find(key, predecessors, successors)) {
                    return null;
                }
                Node<K, V> node = successors[0];
                V old;
                synchronized (node) {
                    if (node.marked[0]) {
                        continue;
                    }
                    old = node.value;
                    for (int level = 0; level < node.marked.length; level++) {
                        node.marked[level] = true;
                    }
                }
                find(key, predecessors, successors);
                return old;
            }
        } finally {
            leave();
        }
    }

    public int size() {
        enterExclusive();
        try {
            int count = 0;
            Node<K, V> node = head.next[0];
            while (node != null) {
                if (!node.marked[0] && count != Integer.MAX_VALUE) {
                    count++;
                }
                node = node.next[0];
            }
            return count;
        } finally {
            leaveExclusive();
        }
    }

    public boolean isEmpty() {
        enterExclusive();
        try {
            Node<K, V> node = head.next[0];
            while (node != null && node.marked[0]) {
                node = node.next[0];
            }
            return node == null;
        } finally {
            leaveExclusive();
        }
    }

    public void clear() {
        enterExclusive();
        try {
            for (int level = 0; level < LEVELS; level++) {
                head.next[level] = null;
            }
        } finally {
            leaveExclusive();
        }
    }
}
