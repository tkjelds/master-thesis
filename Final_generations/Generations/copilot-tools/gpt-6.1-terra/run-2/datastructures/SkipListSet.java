@SkipListSet.ThreadSafe
public final class SkipListSet {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 31;

    private static final class Link {
        volatile Node next;

        Link(Node next) {
            this.next = next;
        }
    }

    private static final class Node {
        final long key;
        final int topLevel;
        final Link[] links;
        volatile boolean fullyLinked;
        volatile boolean marked;

        Node(long key, int topLevel, Node successor) {
            this.key = key;
            this.topLevel = topLevel;
            this.links = new Link[topLevel + 1];
            for (int i = 0; i <= topLevel; i++) {
                links[i] = new Link(successor);
            }
        }
    }

    private final Node head;
    private final Node tail;
    private final Object randomLock = new Object();
    private long randomState = 0x9E3779B97F4A7C15L;

    public SkipListSet() {
        tail = new Node(2147483648L, MAX_LEVEL, null);
        head = new Node(-2147483649L, MAX_LEVEL, tail);
        head.fullyLinked = true;
        tail.fullyLinked = true;
    }

    private int randomLevel() {
        long bits;
        synchronized (randomLock) {
            long x = randomState;
            x ^= x << 13;
            x ^= x >>> 7;
            x ^= x << 17;
            randomState = x;
            bits = x;
        }

        int level = 0;
        while (level < MAX_LEVEL && (bits & 1L) != 0) {
            level++;
            bits >>>= 1;
        }
        return level;
    }

    private void find(int key, Node[] predecessors, Node[] successors) {
        Node predecessor = head;
        for (int level = MAX_LEVEL; level >= 0; level--) {
            Node current = predecessor.links[level].next;
            while (current.key < key) {
                predecessor = current;
                current = predecessor.links[level].next;
            }
            predecessors[level] = predecessor;
            successors[level] = current;
        }
    }

    public boolean contains(int key) {
        Node predecessor = head;
        for (int level = MAX_LEVEL; level >= 0; level--) {
            Node current = predecessor.links[level].next;
            while (current.key < key) {
                predecessor = current;
                current = predecessor.links[level].next;
            }
        }
        Node candidate = predecessor.links[0].next;
        return candidate.key == key && candidate.fullyLinked && !candidate.marked;
    }

    public boolean add(int key) {
        int topLevel = randomLevel();
        Node[] predecessors = new Node[MAX_LEVEL + 1];
        Node[] successors = new Node[MAX_LEVEL + 1];

        for (;;) {
            find(key, predecessors, successors);
            Node candidate = successors[0];

            if (candidate.key == key) {
                if (candidate.fullyLinked && !candidate.marked) {
                    return false;
                }
                synchronized (candidate) {
                    // Wait for an in-progress insertion or removal to finish.
                }
                continue;
            }

            Node[] locks = new Node[topLevel + 1];
            int lockCount = collectPredecessors(predecessors, topLevel, locks);
            Node node = new Node(key, topLevel, null);
            if (insertWithLocks(locks, lockCount, 0, predecessors, successors, node)) {
                return true;
            }
        }
    }

    public boolean remove(int key) {
        Node[] predecessors = new Node[MAX_LEVEL + 1];
        Node[] successors = new Node[MAX_LEVEL + 1];

        for (;;) {
            find(key, predecessors, successors);
            Node candidate = successors[0];

            if (candidate.key != key) {
                return false;
            }
            if (!candidate.fullyLinked || candidate.marked) {
                synchronized (candidate) {
                    // Wait for an in-progress insertion or removal to finish.
                }
                continue;
            }

            Node[] locks = new Node[candidate.topLevel + 2];
            int lockCount = collectPredecessors(
                    predecessors, candidate.topLevel, locks);
            locks[lockCount++] = candidate;

            if (removeWithLocks(locks, lockCount, 0, predecessors, candidate)) {
                return true;
            }
        }
    }

    private int collectPredecessors(Node[] predecessors, int topLevel, Node[] locks) {
        int count = 0;
        Node previous = null;
        for (int level = topLevel; level >= 0; level--) {
            Node predecessor = predecessors[level];
            if (predecessor != previous) {
                locks[count++] = predecessor;
                previous = predecessor;
            }
        }
        return count;
    }

    private boolean insertWithLocks(
            Node[] locks, int lockCount, int index,
            Node[] predecessors, Node[] successors, Node node) {
        if (index < lockCount) {
            synchronized (locks[index]) {
                return insertWithLocks(
                        locks, lockCount, index + 1, predecessors, successors, node);
            }
        }

        for (int level = 0; level <= node.topLevel; level++) {
            if (predecessors[level].marked || successors[level].marked
                    || predecessors[level].links[level].next != successors[level]) {
                return false;
            }
        }

        synchronized (node) {
            for (int level = 0; level <= node.topLevel; level++) {
                node.links[level].next = successors[level];
                predecessors[level].links[level].next = node;
            }
            node.fullyLinked = true;
        }
        return true;
    }

    private boolean removeWithLocks(
            Node[] locks, int lockCount, int index,
            Node[] predecessors, Node node) {
        if (index < lockCount) {
            synchronized (locks[index]) {
                return removeWithLocks(
                        locks, lockCount, index + 1, predecessors, node);
            }
        }

        if (node.marked || !node.fullyLinked) {
            return false;
        }
        for (int level = 0; level <= node.topLevel; level++) {
            if (predecessors[level].marked
                    || predecessors[level].links[level].next != node) {
                return false;
            }
        }

        node.marked = true;
        for (int level = node.topLevel; level >= 0; level--) {
            predecessors[level].links[level].next = node.links[level].next;
        }
        return true;
    }
}
