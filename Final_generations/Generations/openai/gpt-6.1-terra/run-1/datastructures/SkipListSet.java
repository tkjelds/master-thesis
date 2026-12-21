@SkipListSet.ThreadSafe
public final class SkipListSet<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 31;

    private static final class Link<T> {
        volatile Node<T> next;
    }

    private static final class Node<T> {
        final T value;
        final int topLevel;
        final Link<T>[] links;
        volatile boolean fullyLinked;
        volatile boolean marked;

        @SuppressWarnings("unchecked")
        Node(T value, int topLevel) {
            this.value = value;
            this.topLevel = topLevel;
            this.links = (Link<T>[]) new Link<?>[topLevel + 1];
            for (int i = 0; i <= topLevel; i++) {
                links[i] = new Link<T>();
            }
        }
    }

    private static final class Search<T> {
        final Node<T>[] predecessors;
        final Node<T>[] successors;
        Node<T> waitFor;

        @SuppressWarnings("unchecked")
        Search() {
            predecessors = (Node<T>[]) new Node<?>[MAX_LEVEL + 1];
            successors = (Node<T>[]) new Node<?>[MAX_LEVEL + 1];
        }
    }

    private final Node<E> head;
    private final Node<E> tail;
    private final Object countLock = new Object();
    private final Object randomLock = new Object();
    private long count;
    private long randomState = 0x6a09e667f3bcc909L;

    public SkipListSet() {
        head = new Node<E>(null, MAX_LEVEL);
        tail = new Node<E>(null, MAX_LEVEL);
        head.fullyLinked = true;
        tail.fullyLinked = true;
        for (int i = 0; i <= MAX_LEVEL; i++) {
            head.links[i].next = tail;
        }
    }

    private int randomLevel() {
        synchronized (randomLock) {
            long x = randomState;
            x ^= x << 13;
            x ^= x >>> 7;
            x ^= x << 17;
            randomState = x;

            int level = 0;
            while (level < MAX_LEVEL && (x & 1L) != 0L) {
                level++;
                x >>>= 1;
            }
            return level;
        }
    }

    private Node<E> find(E value, Search<E> search) {
        Node<E> predecessor = head;
        for (int level = MAX_LEVEL; level >= 0; level--) {
            Node<E> current = predecessor.links[level].next;
            while (current != tail && current.value.compareTo(value) < 0) {
                predecessor = current;
                current = predecessor.links[level].next;
            }
            search.predecessors[level] = predecessor;
            search.successors[level] = current;
        }

        Node<E> candidate = search.successors[0];
        if (candidate != tail && candidate.value.compareTo(value) == 0) {
            return candidate;
        }
        return null;
    }

    private void requireValue(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    public boolean contains(E value) {
        requireValue(value);
        Search<E> search = new Search<E>();
        Node<E> node = find(value, search);
        return node != null && node.fullyLinked && !node.marked;
    }

    public boolean add(E value) {
        requireValue(value);
        Search<E> search = new Search<E>();
        Node<E> newNode = null;

        for (;;) {
            Node<E> existing = find(value, search);
            if (existing != null) {
                if (existing.fullyLinked && !existing.marked) {
                    return false;
                }

                // An insertion or removal holds this monitor until its
                // physical changes are complete.
                synchronized (existing) {
                    // Recheck by searching again after the monitor is released.
                }
                continue;
            }

            if (newNode == null) {
                newNode = new Node<E>(value, randomLevel());
            }

            search.waitFor = null;
            boolean inserted;
            synchronized (newNode) {
                inserted = lockForAdd(search, newNode, 0, null);
            }
            if (inserted) {
                return true;
            }
            awaitRemoval(search.waitFor);
        }
    }

    /*
     * Predecessors are acquired from level zero upward. Their keys are
     * nonincreasing in that order, so all multi-node acquisitions use the
     * same descending-key order.
     */
    private boolean lockForAdd(
            Search<E> search, Node<E> newNode, int level, Node<E> lastLocked) {
        if (level > newNode.topLevel) {
            for (int i = 0; i <= newNode.topLevel; i++) {
                Node<E> predecessor = search.predecessors[i];
                Node<E> successor = search.successors[i];
                if (predecessor.marked) {
                    search.waitFor = predecessor;
                    return false;
                }
                if (successor.marked) {
                    search.waitFor = successor;
                    return false;
                }
                if (predecessor.links[i].next != successor) {
                    return false;
                }
            }

            for (int i = 0; i <= newNode.topLevel; i++) {
                newNode.links[i].next = search.successors[i];
            }
            for (int i = 0; i <= newNode.topLevel; i++) {
                search.predecessors[i].links[i].next = newNode;
            }
            synchronized (countLock) {
                newNode.fullyLinked = true;
                count++;
            }
            return true;
        }

        Node<E> predecessor = search.predecessors[level];
        if (predecessor == lastLocked) {
            return lockForAdd(search, newNode, level + 1, lastLocked);
        }
        synchronized (predecessor) {
            return lockForAdd(search, newNode, level + 1, predecessor);
        }
    }

    public boolean remove(E value) {
        requireValue(value);
        Search<E> search = new Search<E>();
        Node<E> victim = find(value, search);
        if (victim == null || !victim.fullyLinked || victim.marked) {
            return false;
        }

        synchronized (victim) {
            if (!victim.fullyLinked || victim.marked) {
                return false;
            }

            synchronized (countLock) {
                victim.marked = true;
                count--;
            }

            for (;;) {
                find(value, search);
                search.waitFor = null;
                if (lockForRemove(search, victim, 0, null)) {
                    return true;
                }
                awaitRemoval(search.waitFor);
            }
        }
    }

    private boolean lockForRemove(
            Search<E> search, Node<E> victim, int level, Node<E> lastLocked) {
        if (level > victim.topLevel) {
            for (int i = 0; i <= victim.topLevel; i++) {
                Node<E> predecessor = search.predecessors[i];
                if (predecessor.marked) {
                    search.waitFor = predecessor;
                    return false;
                }
                if (predecessor.links[i].next != victim) {
                    return false;
                }
            }

            for (int i = victim.topLevel; i >= 0; i--) {
                search.predecessors[i].links[i].next = victim.links[i].next;
            }
            return true;
        }

        Node<E> predecessor = search.predecessors[level];
        if (predecessor == lastLocked) {
            return lockForRemove(search, victim, level + 1, lastLocked);
        }
        synchronized (predecessor) {
            return lockForRemove(search, victim, level + 1, predecessor);
        }
    }

    private void awaitRemoval(Node<E> node) {
        if (node != null) {
            synchronized (node) {
                // A marked node's remover holds its monitor until unlinking.
            }
        }
    }

    /*
     * Returns the number of elements, capped at Integer.MAX_VALUE.
     * The count is observed atomically with insertion and removal.
     */
    public int size() {
        synchronized (countLock) {
            return count >= 2147483647L ? 2147483647 : (int) count;
        }
    }

    public boolean isEmpty() {
        synchronized (countLock) {
            return count == 0L;
        }
    }
}
