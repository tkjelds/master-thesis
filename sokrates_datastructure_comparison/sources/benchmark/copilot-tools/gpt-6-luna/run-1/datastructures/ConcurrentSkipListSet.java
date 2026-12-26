@ConcurrentSkipListSet.ThreadSafe
public final class ConcurrentSkipListSet<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 24;

    private static final class Node<T> {
        final T value;
        final int topLevel;
        final Node<T>[] next;
        volatile boolean marked;

        @SuppressWarnings("unchecked")
        Node(T value, int topLevel) {
            this.value = value;
            this.topLevel = topLevel;
            this.next = (Node<T>[]) new Node<?>[topLevel + 1];
        }
    }

    private final Node<E> head = new Node<E>(null, MAX_LEVEL);
    private volatile int randomState = 0x6D2B79F5;

    public ConcurrentSkipListSet() {
    }

    public boolean add(E value) {
        requireNonNull(value);

        @SuppressWarnings("unchecked")
        Node<E>[] predecessors = (Node<E>[]) new Node<?>[MAX_LEVEL + 1];
        @SuppressWarnings("unchecked")
        Node<E>[] successors = (Node<E>[]) new Node<?>[MAX_LEVEL + 1];

        for (;;) {
            findWindow(value, predecessors, successors);
            Node<E> successor = successors[0];

            if (successor != null && compare(successor.value, value) == 0) {
                if (!successor.marked) {
                    return false;
                }
                continue;
            }

            Node<E> node = new Node<E>(value, randomLevel());
            boolean inserted = false;

            synchronized (node) {
                Node<E> predecessor = predecessors[0];
                synchronized (predecessor) {
                    if (!predecessor.marked
                            && predecessor.next[0] == successor
                            && (successor == null || !successor.marked)) {
                        node.next[0] = successor;
                        predecessor.next[0] = node;
                        inserted = true;
                    }
                }
            }

            if (!inserted) {
                continue;
            }

            for (int level = 1; level <= node.topLevel; level++) {
                for (;;) {
                    if (node.marked) {
                        break;
                    }

                    findWindow(value, predecessors, successors);
                    Node<E> predecessor = predecessors[level];
                    Node<E> next = successors[level];
                    boolean linked = false;

                    synchronized (node) {
                        if (node.marked) {
                            break;
                        }
                        synchronized (predecessor) {
                            if (!predecessor.marked
                                    && predecessor.next[level] == next
                                    && (next == null || !next.marked)) {
                                node.next[level] = next;
                                predecessor.next[level] = node;
                                linked = true;
                            }
                        }
                    }

                    if (linked) {
                        break;
                    }
                }
            }
            return true;
        }
    }

    public boolean remove(E value) {
        requireNonNull(value);

        @SuppressWarnings("unchecked")
        Node<E>[] predecessors = (Node<E>[]) new Node<?>[MAX_LEVEL + 1];
        @SuppressWarnings("unchecked")
        Node<E>[] successors = (Node<E>[]) new Node<?>[MAX_LEVEL + 1];

        for (;;) {
            findWindow(value, predecessors, successors);
            Node<E> candidate = successors[0];

            if (candidate == null || compare(candidate.value, value) != 0) {
                return false;
            }

            synchronized (candidate) {
                if (candidate.marked) {
                    continue;
                }
                candidate.marked = true;
            }

            findWindow(value, predecessors, successors);
            return true;
        }
    }

    public boolean contains(E value) {
        requireNonNull(value);

        @SuppressWarnings("unchecked")
        Node<E>[] predecessors = (Node<E>[]) new Node<?>[MAX_LEVEL + 1];
        @SuppressWarnings("unchecked")
        Node<E>[] successors = (Node<E>[]) new Node<?>[MAX_LEVEL + 1];

        findWindow(value, predecessors, successors);
        Node<E> candidate = successors[0];
        return candidate != null
                && compare(candidate.value, value) == 0
                && !candidate.marked;
    }

    private void findWindow(E value, Node<E>[] predecessors, Node<E>[] successors) {
        restart:
        for (;;) {
            Node<E> predecessor = head;

            for (int level = MAX_LEVEL; level >= 0; level--) {
                if (predecessor.marked) {
                    continue restart;
                }

                Node<E> current = next(predecessor, level);
                while (current != null) {
                    if (current.marked) {
                        Node<E> after = next(current, level);
                        synchronized (predecessor) {
                            if (predecessor.marked
                                    || predecessor.next[level] != current) {
                                continue restart;
                            }
                            predecessor.next[level] = after;
                        }
                        current = next(predecessor, level);
                        continue;
                    }

                    if (compare(current.value, value) < 0) {
                        predecessor = current;
                        current = next(predecessor, level);
                    } else {
                        break;
                    }
                }

                if (predecessor.marked) {
                    continue restart;
                }
                predecessors[level] = predecessor;
                successors[level] = current;
            }
            return;
        }
    }

    private Node<E> next(Node<E> node, int level) {
        synchronized (node) {
            return node.next[level];
        }
    }

    private int randomLevel() {
        int value = randomState;
        value ^= value << 13;
        value ^= value >>> 17;
        value ^= value << 5;
        if (value == 0) {
            value = 0x6D2B79F5;
        }
        randomState = value;

        int level = 0;
        while (level < MAX_LEVEL && (value & 1) != 0) {
            level++;
            value >>>= 1;
        }
        return level;
    }

    private int compare(E left, E right) {
        return left.compareTo(right);
    }

    private void requireNonNull(E value) {
        if (value == null) {
            throw new NullPointerException("null elements are not supported");
        }
    }
}
