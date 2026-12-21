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
        volatile boolean removed;

        private boolean locked;

        @SuppressWarnings("unchecked")
        Node(T value, int topLevel) {
            this.value = value;
            this.topLevel = topLevel;
            this.links = (Link<T>[]) new Link<?>[topLevel + 1];
            for (int i = 0; i <= topLevel; i++) {
                links[i] = new Link<T>();
            }
        }

        void lock() {
            boolean interrupted = false;
            synchronized (this) {
                while (locked) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                locked = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void unlock() {
            synchronized (this) {
                locked = false;
                notifyAll();
            }
        }

        void awaitPublishedOrRemoved() {
            boolean interrupted = false;
            synchronized (this) {
                while (!fullyLinked && !marked) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                while (marked && !removed) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void awaitRemoval() {
            boolean interrupted = false;
            synchronized (this) {
                while (!removed) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void signalStateChange() {
            synchronized (this) {
                notifyAll();
            }
        }
    }

    private final Node<E> head = new Node<E>(null, MAX_LEVEL);
    private final Object countLock = new Object();
    private final Object randomLock = new Object();
    private long count;
    private long randomState = 0x9E3779B97F4A7C15L;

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

    private int find(E value, Node<E>[] predecessors, Node<E>[] successors) {
        int foundLevel = -1;
        Node<E> predecessor = head;

        for (int level = MAX_LEVEL; level >= 0; level--) {
            Node<E> current = predecessor.links[level].next;
            while (current != null) {
                int comparison = current.value.compareTo(value);
                if (comparison >= 0) {
                    if (comparison == 0 && foundLevel == -1) {
                        foundLevel = level;
                    }
                    break;
                }
                predecessor = current;
                current = predecessor.links[level].next;
            }
            predecessors[level] = predecessor;
            successors[level] = current;
        }
        return foundLevel;
    }

    @SuppressWarnings("unchecked")
    private Node<E>[] newNodeArray() {
        return (Node<E>[]) new Node<?>[MAX_LEVEL + 1];
    }

    private void unlockAll(Node<E>[] locked, int count) {
        for (int i = count - 1; i >= 0; i--) {
            locked[i].unlock();
        }
    }

    public boolean add(E value) {
        if (value == null) {
            throw new NullPointerException();
        }

        int topLevel = randomLevel();
        Node<E>[] predecessors = newNodeArray();
        Node<E>[] successors = newNodeArray();
        Node<E>[] locked = newNodeArray();

        for (;;) {
            int found = find(value, predecessors, successors);
            if (found >= 0) {
                Node<E> existing = successors[found];
                existing.awaitPublishedOrRemoved();
                if (!existing.marked) {
                    return false;
                }
                continue;
            }

            int lockedCount = 0;
            Node<E> previous = null;
            Node<E> waitFor = null;
            boolean valid = true;

            try {
                for (int level = 0; level <= topLevel; level++) {
                    Node<E> predecessor = predecessors[level];
                    if (predecessor != previous) {
                        predecessor.lock();
                        locked[lockedCount++] = predecessor;
                        previous = predecessor;
                    }

                    Node<E> successor = successors[level];
                    if (predecessor.marked) {
                        waitFor = predecessor;
                        valid = false;
                        break;
                    }
                    if (predecessor.links[level].next != successor) {
                        valid = false;
                        break;
                    }
                    if (successor != null && successor.marked) {
                        waitFor = successor;
                        valid = false;
                        break;
                    }
                }

                if (valid) {
                    Node<E> node = new Node<E>(value, topLevel);
                    for (int level = 0; level <= topLevel; level++) {
                        node.links[level].next = successors[level];
                    }
                    for (int level = 0; level <= topLevel; level++) {
                        predecessors[level].links[level].next = node;
                    }

                    synchronized (countLock) {
                        count++;
                        node.fullyLinked = true;
                    }
                    node.signalStateChange();
                    return true;
                }
            } finally {
                unlockAll(locked, lockedCount);
            }

            if (waitFor != null) {
                waitFor.awaitRemoval();
            }
        }
    }

    public boolean remove(E value) {
        if (value == null) {
            throw new NullPointerException();
        }

        Node<E>[] predecessors = newNodeArray();
        Node<E>[] successors = newNodeArray();
        Node<E>[] locked = newNodeArray();

        for (;;) {
            int found = find(value, predecessors, successors);
            if (found < 0) {
                return false;
            }

            Node<E> victim = successors[found];
            victim.awaitPublishedOrRemoved();
            if (victim.marked) {
                continue;
            }

            victim.lock();
            int lockedCount = 0;
            Node<E> waitFor = null;
            boolean valid = true;

            try {
                if (victim.marked) {
                    waitFor = victim;
                    valid = false;
                } else {
                    Node<E> previous = null;
                    for (int level = 0; level <= victim.topLevel; level++) {
                        Node<E> predecessor = predecessors[level];
                        if (predecessor != previous) {
                            predecessor.lock();
                            locked[lockedCount++] = predecessor;
                            previous = predecessor;
                        }

                        if (predecessor.marked) {
                            waitFor = predecessor;
                            valid = false;
                            break;
                        }
                        if (predecessor.links[level].next != victim) {
                            valid = false;
                            break;
                        }
                    }
                }

                if (valid) {
                    synchronized (countLock) {
                        count--;
                        victim.marked = true;
                    }

                    for (int level = victim.topLevel; level >= 0; level--) {
                        predecessors[level].links[level].next =
                                victim.links[level].next;
                    }
                    victim.removed = true;
                    victim.signalStateChange();
                    return true;
                }
            } finally {
                unlockAll(locked, lockedCount);
                victim.unlock();
            }

            if (waitFor != null) {
                waitFor.awaitRemoval();
            }
        }
    }

    public boolean contains(E value) {
        if (value == null) {
            throw new NullPointerException();
        }

        Node<E>[] predecessors = newNodeArray();
        Node<E>[] successors = newNodeArray();
        int found = find(value, predecessors, successors);
        if (found < 0) {
            return false;
        }
        Node<E> node = successors[found];
        return node.fullyLinked && !node.marked;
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
