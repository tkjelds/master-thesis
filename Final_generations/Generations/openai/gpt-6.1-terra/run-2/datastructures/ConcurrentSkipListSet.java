@ConcurrentSkipListSet.ThreadSafe
public final class ConcurrentSkipListSet<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 32;
    private static final int RANDOM_STRIPES = 32;

    private static final class Link<T> {
        volatile Node<T> next;
    }

    private static final class Node<T> {
        final T key;
        final Link<T>[] links;
        volatile boolean fullyLinked;
        volatile boolean marked;

        @SuppressWarnings("unchecked")
        Node(T key, int height) {
            this.key = key;
            this.links = (Link<T>[]) new Link<?>[height];
            for (int i = 0; i < height; i++) {
                links[i] = new Link<T>();
            }
        }
    }

    private static final class RandomState {
        int value;

        RandomState(int value) {
            this.value = value;
        }
    }

    private final Node<E> head = new Node<E>(null, MAX_LEVEL);
    private final RandomState[] randomStates = new RandomState[RANDOM_STRIPES];
    private final Object countLock = new Object();
    private long count;

    public ConcurrentSkipListSet() {
        head.fullyLinked = true;
        for (int i = 0; i < RANDOM_STRIPES; i++) {
            randomStates[i] = new RandomState(0x9e3779b9 ^ (i * 0x6d2b79f5));
        }
    }

    private int randomHeight(E key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        RandomState state = randomStates[hash & (RANDOM_STRIPES - 1)];
        int bits;
        synchronized (state) {
            int x = state.value;
            x ^= x << 13;
            x ^= x >>> 17;
            x ^= x << 5;
            state.value = x;
            bits = x;
        }

        int height = 1;
        while (height < MAX_LEVEL && (bits & 1) != 0) {
            height++;
            bits >>>= 1;
        }
        return height;
    }

    @SuppressWarnings("unchecked")
    private Node<E>[] newNodeArray() {
        return (Node<E>[]) new Node<?>[MAX_LEVEL];
    }

    /*
     * Finds predecessors and successors at every level. The returned node, if
     * any, has a key equal to the search key according to compareTo.
     */
    private Node<E> find(E key, Node<E>[] predecessors, Node<E>[] successors) {
        Node<E> found = null;
        Node<E> predecessor = head;

        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<E> current = predecessor.links[level].next;
            while (current != null && current.key.compareTo(key) < 0) {
                predecessor = current;
                current = predecessor.links[level].next;
            }
            if (found == null && current != null
                    && current.key.compareTo(key) == 0) {
                found = current;
            }
            predecessors[level] = predecessor;
            successors[level] = current;
        }
        return found;
    }

    public boolean contains(E key) {
        if (key == null) {
            throw new NullPointerException();
        }

        Node<E> predecessor = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<E> current = predecessor.links[level].next;
            while (current != null && current.key.compareTo(key) < 0) {
                predecessor = current;
                current = predecessor.links[level].next;
            }
            if (current != null && current.key.compareTo(key) == 0) {
                return current.fullyLinked && !current.marked;
            }
        }
        return false;
    }

    public boolean add(E key) {
        if (key == null) {
            throw new NullPointerException();
        }

        int height = randomHeight(key);
        Node<E>[] predecessors = newNodeArray();
        Node<E>[] successors = newNodeArray();

        for (;;) {
            Node<E> found = find(key, predecessors, successors);
            if (found != null) {
                if (found.fullyLinked && !found.marked) {
                    return false;
                }

                /*
                 * An incompletely linked node is owned by its inserter, and a
                 * marked node is owned by its remover until it is unlinked.
                 */
                synchronized (found) {
                    // Wait by acquiring the node's monitor.
                }
                continue;
            }

            AddAttempt attempt = new AddAttempt(
                    predecessors, successors, new Node<E>(key, height));
            attempt.lockPredecessors(height - 1, null);
            if (attempt.added) {
                return true;
            }
            if (attempt.markedSuccessor != null) {
                synchronized (attempt.markedSuccessor) {
                    // Its remover finishes unlinking before releasing it.
                }
            }
        }
    }

    private final class AddAttempt {
        final Node<E>[] predecessors;
        final Node<E>[] successors;
        final Node<E> node;
        boolean added;
        Node<E> markedSuccessor;

        AddAttempt(Node<E>[] predecessors, Node<E>[] successors, Node<E> node) {
            this.predecessors = predecessors;
            this.successors = successors;
            this.node = node;
        }

        void lockPredecessors(int level, Node<E> lastLocked) {
            if (level < 0) {
                insertIfValid();
                return;
            }

            Node<E> predecessor = predecessors[level];
            if (predecessor == lastLocked) {
                lockPredecessors(level - 1, lastLocked);
            } else {
                synchronized (predecessor) {
                    lockPredecessors(level - 1, predecessor);
                }
            }
        }

        void insertIfValid() {
            for (int level = 0; level < node.links.length; level++) {
                Node<E> predecessor = predecessors[level];
                Node<E> successor = successors[level];
                if (predecessor.marked
                        || predecessor.links[level].next != successor) {
                    return;
                }
                if (successor != null && successor.marked) {
                    markedSuccessor = successor;
                    return;
                }
            }

            synchronized (node) {
                for (int level = 0; level < node.links.length; level++) {
                    node.links[level].next = successors[level];
                }
                for (int level = 0; level < node.links.length; level++) {
                    predecessors[level].links[level].next = node;
                }
                synchronized (countLock) {
                    count++;
                    node.fullyLinked = true;
                }
                added = true;
            }
        }
    }

    public boolean remove(E key) {
        if (key == null) {
            throw new NullPointerException();
        }

        Node<E>[] predecessors = newNodeArray();
        Node<E>[] successors = newNodeArray();

        for (;;) {
            Node<E> victim = find(key, predecessors, successors);
            if (victim == null || !victim.fullyLinked || victim.marked) {
                return false;
            }

            RemoveAttempt attempt = new RemoveAttempt(predecessors, victim);
            attempt.lockPredecessors(victim.links.length - 1, null);
            if (attempt.removed) {
                return true;
            }
            if (victim.marked) {
                return false;
            }
        }
    }

    private final class RemoveAttempt {
        final Node<E>[] predecessors;
        final Node<E> victim;
        boolean removed;

        RemoveAttempt(Node<E>[] predecessors, Node<E> victim) {
            this.predecessors = predecessors;
            this.victim = victim;
        }

        void lockPredecessors(int level, Node<E> lastLocked) {
            if (level < 0) {
                removeIfValid();
                return;
            }

            Node<E> predecessor = predecessors[level];
            if (predecessor == lastLocked) {
                lockPredecessors(level - 1, lastLocked);
            } else {
                synchronized (predecessor) {
                    lockPredecessors(level - 1, predecessor);
                }
            }
        }

        void removeIfValid() {
            for (int level = 0; level < victim.links.length; level++) {
                Node<E> predecessor = predecessors[level];
                if (predecessor.marked
                        || predecessor.links[level].next != victim) {
                    return;
                }
            }

            synchronized (victim) {
                if (victim.marked || !victim.fullyLinked) {
                    return;
                }
                synchronized (countLock) {
                    victim.marked = true;
                    count--;
                }
                for (int level = victim.links.length - 1; level >= 0; level--) {
                    predecessors[level].links[level].next =
                            victim.links[level].next;
                }
                removed = true;
            }
        }
    }

    public int size() {
        synchronized (countLock) {
            return count >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
        }
    }

    public boolean isEmpty() {
        synchronized (countLock) {
            return count == 0;
        }
    }
}
