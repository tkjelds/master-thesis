@SkipListSet.ThreadSafe
public final class SkipListSet<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 24;

    private final Node head = new Node(null, MAX_LEVEL);
    private volatile int randomSeed = 0x6D2B79F5;

    private final class Node {
        final E value;
        final Node[] next;
        volatile boolean marked;

        Node(E value, int level) {
            this.value = value;
            this.next = new SkipListSet.Node[level + 1];
        }

        int level() {
            return next.length - 1;
        }
    }

    public boolean add(E value) {
        requireNonNull(value);
        int nodeLevel = chooseLevel(value);

        for (;;) {
            Node[] predecessors = new Node[MAX_LEVEL + 1];
            Node[] successors = new Node[MAX_LEVEL + 1];
            findPath(value, predecessors, successors);

            Node successor = successors[0];
            if (successor != null && compare(successor.value, value) == 0) {
                if (!successor.marked) {
                    return false;
                }
                continue;
            }

            Node node = new Node(value, nodeLevel);
            Node predecessor = predecessors[0];
            boolean inserted = false;

            synchronized (predecessor) {
                if (!predecessor.marked && predecessor.next[0] == successor
                        && (successor == null || !successor.marked)) {
                    node.next[0] = successor;
                    predecessor.next[0] = node;
                    inserted = true;
                }
            }

            if (!inserted) {
                continue;
            }

            for (int level = 1; level <= nodeLevel && !node.marked; level++) {
                for (;;) {
                    if (node.marked) {
                        break;
                    }

                    findPath(value, predecessors, successors);
                    predecessor = predecessors[level];
                    successor = successors[level];
                    boolean linked = false;

                    synchronized (predecessor) {
                        if (!predecessor.marked && !node.marked
                                && predecessor.next[level] == successor
                                && (successor == null || !successor.marked)) {
                            node.next[level] = successor;
                            predecessor.next[level] = node;
                            linked = true;
                        }
                    }

                    if (linked || node.marked) {
                        break;
                    }
                }
            }
            return true;
        }
    }

    public boolean remove(E value) {
        requireNonNull(value);

        for (;;) {
            Node[] predecessors = new Node[MAX_LEVEL + 1];
            Node[] successors = new Node[MAX_LEVEL + 1];
            findPath(value, predecessors, successors);

            Node target = successors[0];
            if (target == null || compare(target.value, value) != 0) {
                return false;
            }

            synchronized (target) {
                if (target.marked) {
                    continue;
                }
                target.marked = true;
            }

            for (int level = target.level(); level >= 0; level--) {
                unlinkMarkedAtLevel(target, level);
            }
            return true;
        }
    }

    public boolean contains(E value) {
        requireNonNull(value);

        Node[] predecessors = new Node[MAX_LEVEL + 1];
        Node[] successors = new Node[MAX_LEVEL + 1];
        findPath(value, predecessors, successors);

        Node candidate = successors[0];
        return candidate != null
                && compare(candidate.value, value) == 0
                && !candidate.marked;
    }

    public boolean isEmpty() {
        Node current = head.next[0];
        while (current != null) {
            if (!current.marked) {
                return false;
            }
            current = current.next[0];
        }
        return true;
    }

    /**
     * Returns a weakly consistent count. Concurrent modifications may be
     * observed at different points during the traversal.
     */
    public int size() {
        int count = 0;
        Node current = head.next[0];
        while (current != null) {
            if (!current.marked) {
                count++;
            }
            current = current.next[0];
        }
        return count;
    }

    private void findPath(E value, Node[] predecessors, Node[] successors) {
        restart:
        for (;;) {
            Node current = head;

            for (int level = MAX_LEVEL; level >= 0; level--) {
                for (;;) {
                    if (current.marked) {
                        continue restart;
                    }

                    Node next = current.next[level];
                    if (next == null) {
                        predecessors[level] = current;
                        successors[level] = null;
                        break;
                    }

                    if (next.marked) {
                        synchronized (current) {
                            if (!current.marked && current.next[level] == next) {
                                current.next[level] = next.next[level];
                            }
                        }
                        continue;
                    }

                    int order = compare(next.value, value);
                    if (order < 0) {
                        current = next;
                    } else {
                        predecessors[level] = current;
                        successors[level] = next;
                        break;
                    }
                }
            }
            return;
        }
    }

    private void unlinkMarkedAtLevel(Node target, int level) {
        for (;;) {
            Node predecessor = head;

            while (predecessor != null) {
                if (predecessor.marked) {
                    break;
                }

                Node next = predecessor.next[level];
                if (next == target) {
                    synchronized (predecessor) {
                        if (!predecessor.marked && predecessor.next[level] == target) {
                            predecessor.next[level] = target.next[level];
                        }
                    }
                    return;
                }

                if (next == null || compare(next.value, target.value) >= 0) {
                    return;
                }

                if (next.marked) {
                    synchronized (predecessor) {
                        if (!predecessor.marked && predecessor.next[level] == next) {
                            predecessor.next[level] = next.next[level];
                        }
                    }
                } else {
                    predecessor = next;
                }
            }
        }
    }

    private int chooseLevel(E value) {
        int x = value.hashCode();
        x ^= x >>> 16;
        x *= 0x7FEB352D;
        x ^= x >>> 15;
        x *= 0x846CA68B;
        x ^= x >>> 16;

        int level = 0;
        while (level < MAX_LEVEL && (x & 1) != 0) {
            level++;
            x >>>= 1;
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
