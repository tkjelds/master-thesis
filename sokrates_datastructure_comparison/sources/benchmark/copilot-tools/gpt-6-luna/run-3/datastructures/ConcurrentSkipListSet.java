@ConcurrentSkipListSet.ThreadSafe
public class ConcurrentSkipListSet<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 16;

    private final Node head = new Node(null, MAX_LEVEL);

    private final class Link {
        volatile Node next;
    }

    private final class Node {
        final E value;
        final Object[] links;
        volatile boolean marked;
        volatile boolean fullyLinked;

        Node(E value, int height) {
            this.value = value;
            this.links = new Object[height];
            for (int i = 0; i < height; i++) {
                this.links[i] = new Link();
            }
        }

        Node next(int level) {
            return ((Link) links[level]).next;
        }

        void setNext(int level, Node next) {
            ((Link) links[level]).next = next;
        }

        int height() {
            return links.length;
        }
    }

    public ConcurrentSkipListSet() {
        head.fullyLinked = true;
    }

    public boolean add(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        int height = heightFor(value);
        Node inserted = new Node(value, height);
        Object[] predecessors = new Object[MAX_LEVEL];
        Object[] successors = new Object[MAX_LEVEL];

        for (;;) {
            find(value, predecessors, successors);
            int result = addWithLocks(predecessors, successors, inserted, 0, height - 1);
            if (result == 1) {
                return true;
            }
            if (result == 0) {
                return false;
            }
        }
    }

    public boolean remove(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        Object[] predecessors = new Object[MAX_LEVEL];
        Object[] successors = new Object[MAX_LEVEL];

        for (;;) {
            find(value, predecessors, successors);
            Node target = (Node) successors[0];

            if (target == null || compare(target.value, value) != 0) {
                return false;
            }
            if (target.marked) {
                return false;
            }
            if (!target.fullyLinked) {
                continue;
            }

            int result = removeWithLocks(predecessors, target, 0, target.height() - 1);
            if (result == 1) {
                return true;
            }
            if (result == 0) {
                return false;
            }
        }
    }

    public boolean contains(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        Node current = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node next = current.next(level);
            while (next != null && compare(next.value, value) < 0) {
                current = next;
                next = current.next(level);
            }
        }

        Node candidate = current.next(0);
        return candidate != null
                && compare(candidate.value, value) == 0
                && candidate.fullyLinked
                && !candidate.marked;
    }

    public boolean isEmpty() {
        Node first = head.next(0);
        while (first != null && (first.marked || !first.fullyLinked)) {
            first = first.next(0);
        }
        return first == null;
    }

    public int size() {
        int count = 0;
        Node current = head.next(0);
        while (current != null) {
            if (current.fullyLinked && !current.marked && count < Integer.MAX_VALUE) {
                count++;
            }
            current = current.next(0);
        }
        return count;
    }

    private int addWithLocks(Object[] predecessors, Object[] successors,
                             Node inserted, int level, int top) {
        if (level > top) {
            for (int i = 0; i <= top; i++) {
                Node predecessor = (Node) predecessors[i];
                if (predecessor.marked || predecessor.next(i) != successors[i]) {
                    return -1;
                }
            }

            Node successor = (Node) successors[0];
            if (successor != null && compare(successor.value, inserted.value) == 0
                    && !successor.marked) {
                return successor.fullyLinked ? 0 : -1;
            }

            for (int i = 0; i <= top; i++) {
                inserted.setNext(i, (Node) successors[i]);
            }
            for (int i = 0; i <= top; i++) {
                ((Node) predecessors[i]).setNext(i, inserted);
            }

            synchronized (inserted) {
                inserted.fullyLinked = true;
            }
            return 1;
        }

        Node predecessor = (Node) predecessors[level];
        synchronized (predecessor) {
            return addWithLocks(predecessors, successors, inserted, level + 1, top);
        }
    }

    private int removeWithLocks(Object[] predecessors, Node target, int level, int top) {
        if (level > top) {
            for (int i = 0; i <= top; i++) {
                Node predecessor = (Node) predecessors[i];
                if (predecessor.marked || predecessor.next(i) != target) {
                    return -1;
                }
            }

            synchronized (target) {
                if (target.marked || !target.fullyLinked) {
                    return 0;
                }
                target.marked = true;
            }

            for (int i = 0; i <= top; i++) {
                Node predecessor = (Node) predecessors[i];
                predecessor.setNext(i, target.next(i));
            }
            return 1;
        }

        Node predecessor = (Node) predecessors[level];
        synchronized (predecessor) {
            return removeWithLocks(predecessors, target, level + 1, top);
        }
    }

    private void find(E value, Object[] predecessors, Object[] successors) {
        Node current = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node next = current.next(level);
            while (next != null && compare(next.value, value) < 0) {
                current = next;
                next = current.next(level);
            }
            predecessors[level] = current;
            successors[level] = next;
        }
    }

    private int compare(E left, E right) {
        return left.compareTo(right);
    }

    private int heightFor(E value) {
        int hash = value.hashCode();
        hash ^= hash >>> 16;
        hash *= 0x7feb352d;
        hash ^= hash >>> 15;
        hash *= 0x846ca68b;
        hash ^= hash >>> 16;
        int height = Integer.numberOfTrailingZeros(hash) + 1;
        return height < MAX_LEVEL ? height : MAX_LEVEL;
    }
}
