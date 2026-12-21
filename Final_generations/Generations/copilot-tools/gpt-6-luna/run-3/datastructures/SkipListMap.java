@SkipListMap.ThreadSafe
public class SkipListMap<K extends Comparable<K>, V> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 16;

    private static final class Node<K, V> {
        final K key;
        final Node<K, V>[] next;
        volatile V value;
        volatile boolean deleted;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int level) {
            this.key = key;
            this.value = value;
            this.next = (Node<K, V>[]) new Node[level + 1];
        }
    }

    private final Node<K, V> head = new Node<K, V>(null, null, MAX_LEVEL);
    private final Object sizeLock = new Object();
    private final Object randomLock = new Object();
    private int count;
    private int randomState = 0x6d2b79f5;

    private final class Result {
        final boolean retry;
        final V value;

        Result(boolean retry, V value) {
            this.retry = retry;
            this.value = value;
        }
    }

    public V get(K key) {
        requireKey(key);
        Node<K, V> current = head;

        while (true) {
            Node<K, V> next;
            synchronized (current) {
                if (current != head && current.deleted) {
                    current = head;
                    continue;
                }

                next = current.next[0];
                if (next == null || next.key.compareTo(key) > 0) {
                    return null;
                }
                if (next.key.compareTo(key) == 0) {
                    synchronized (next) {
                        return next.deleted ? null : next.value;
                    }
                }
            }
            current = next;
        }
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    public V put(K key, V value) {
        requireKey(key);
        if (value == null) {
            throw new NullPointerException("value");
        }

        int level = randomLevel();
        while (true) {
            Node<K, V>[][] positions = findPositions(key);
            Node<K, V>[] predecessors = positions[0];
            Node<K, V>[] successors = positions[1];
            Node<K, V>[] locked = orderedPredecessors(predecessors);
            Node<K, V> inserted = new Node<K, V>(key, value, level);

            Result result = putWithLocks(key, inserted, predecessors, successors, locked, 0);
            if (!result.retry) {
                return result.value;
            }
        }
    }

    public V remove(K key) {
        requireKey(key);

        while (true) {
            Node<K, V>[][] positions = findPositions(key);
            Node<K, V>[] predecessors = positions[0];
            Node<K, V>[] successors = positions[1];
            Node<K, V>[] locked = orderedPredecessors(predecessors);

            Result result = removeWithLocks(key, predecessors, successors, locked, 0);
            if (!result.retry) {
                return result.value;
            }
        }
    }

    public int size() {
        synchronized (sizeLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    private void requireKey(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private int randomLevel() {
        synchronized (randomLock) {
            int value = randomState;
            value ^= value << 13;
            value ^= value >>> 17;
            value ^= value << 5;
            randomState = value;

            int level = 0;
            while (level < MAX_LEVEL && (value & 1) == 0) {
                level++;
                value >>>= 1;
            }
            return level;
        }
    }

    @SuppressWarnings("unchecked")
    private Node<K, V>[][] findPositions(K key) {
        Node<K, V>[] predecessors = (Node<K, V>[]) new Node[MAX_LEVEL + 1];
        Node<K, V>[] successors = (Node<K, V>[]) new Node[MAX_LEVEL + 1];

        while (true) {
            Node<K, V> current = head;
            boolean restart = false;

            for (int level = MAX_LEVEL; level >= 0; level--) {
                while (true) {
                    Node<K, V> next;
                    synchronized (current) {
                        if (current != head && current.deleted) {
                            restart = true;
                            break;
                        }
                        next = current.next[level];
                    }

                    if (next != null && next.key.compareTo(key) < 0) {
                        current = next;
                    } else {
                        predecessors[level] = current;
                        successors[level] = next;
                        break;
                    }
                }
                if (restart) {
                    break;
                }
            }

            if (!restart) {
                return new Node[][] { predecessors, successors };
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Node<K, V>[] orderedPredecessors(Node<K, V>[] predecessors) {
        Node<K, V>[] ordered = (Node<K, V>[]) new Node[MAX_LEVEL + 1];
        int count = 0;
        Node<K, V> previous = null;

        for (int level = MAX_LEVEL; level >= 0; level--) {
            Node<K, V> predecessor = predecessors[level];
            if (predecessor != previous) {
                ordered[count++] = predecessor;
                previous = predecessor;
            }
        }

        Node<K, V>[] result = (Node<K, V>[]) new Node[count];
        for (int i = 0; i < count; i++) {
            result[i] = ordered[i];
        }
        return result;
    }

    private Result putWithLocks(
            K key,
            Node<K, V> inserted,
            Node<K, V>[] predecessors,
            Node<K, V>[] successors,
            Node<K, V>[] locked,
            int index) {
        if (index < locked.length) {
            synchronized (locked[index]) {
                return putWithLocks(key, inserted, predecessors, successors, locked, index + 1);
            }
        }

        if (!positionsValid(key, predecessors, successors)) {
            return new Result(true, null);
        }

        Node<K, V> existing = successors[0];
        if (existing != null && existing.key.compareTo(key) == 0) {
            synchronized (existing) {
                if (existing.deleted) {
                    return new Result(true, null);
                }
                V previous = existing.value;
                existing.value = inserted.value;
                return new Result(false, previous);
            }
        }

        for (int level = 0; level <= inserted.next.length - 1; level++) {
            inserted.next[level] = successors[level];
        }

        synchronized (sizeLock) {
            predecessors[0].next[0] = inserted;
            for (int level = 1; level < inserted.next.length; level++) {
                predecessors[level].next[level] = inserted;
            }
            count++;
        }
        return new Result(false, null);
    }

    private Result removeWithLocks(
            K key,
            Node<K, V>[] predecessors,
            Node<K, V>[] successors,
            Node<K, V>[] locked,
            int index) {
        if (index < locked.length) {
            synchronized (locked[index]) {
                return removeWithLocks(key, predecessors, successors, locked, index + 1);
            }
        }

        if (!positionsValid(key, predecessors, successors)) {
            return new Result(true, null);
        }

        Node<K, V> target = successors[0];
        if (target == null || target.key.compareTo(key) != 0) {
            return new Result(false, null);
        }

        synchronized (target) {
            if (target.deleted) {
                return new Result(true, null);
            }

            V previous = target.value;
            synchronized (sizeLock) {
                for (int level = 1; level < target.next.length; level++) {
                    predecessors[level].next[level] = target.next[level];
                }
                predecessors[0].next[0] = target.next[0];
                target.deleted = true;
                count--;
            }
            return new Result(false, previous);
        }
    }

    private boolean positionsValid(
            K key,
            Node<K, V>[] predecessors,
            Node<K, V>[] successors) {
        for (int level = 0; level <= MAX_LEVEL; level++) {
            Node<K, V> predecessor = predecessors[level];
            if (predecessor.deleted || predecessor.next[level] != successors[level]) {
                return false;
            }
            if (predecessor != head && predecessor.key.compareTo(key) >= 0) {
                return false;
            }
            Node<K, V> successor = successors[level];
            if (successor != null && successor.key.compareTo(key) < 0) {
                return false;
            }
        }
        return true;
    }
}
