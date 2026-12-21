// Keys must have a stable, transitive natural ordering and must not be null.
// The first key fixes a boundary; operations on opposite sides lock independently.
// The set is unbounded, and monitor acquisition may block without a fairness guarantee.
@SkipListSet.ThreadSafe
public final class SkipListSet<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 32;

    private static final class Node<T> {
        final T key;
        final Node<T>[] next;

        @SuppressWarnings("unchecked")
        Node(T key, int height) {
            this.key = key;
            this.next = (Node<T>[]) new Node<?>[height];
        }
    }

    private static final class Part<T> {
        final Node<T> head = new Node<T>(null, MAX_LEVEL);
        long count;
        int random;

        Part(int seed) {
            random = seed;
        }

        int nextHeight() {
            int x = random;
            x ^= x << 13;
            x ^= x >>> 17;
            x ^= x << 5;
            random = x;
            int height = 1;
            while (height < MAX_LEVEL && (x & 1) == 0) {
                height++;
                x >>>= 1;
            }
            return height;
        }
    }

    private final Object pivotLock = new Object();
    private volatile E pivot;
    private final Part<E> lower = new Part<E>(0x6d2b79f5);
    private final Part<E> upper = new Part<E>(0x9e3779b9);

    private E requireKey(E key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        return key;
    }

    private Part<E> partFor(E key, E boundary) {
        return key.compareTo(boundary) < 0 ? lower : upper;
    }

    public boolean add(E key) {
        requireKey(key);
        E boundary = pivot;
        if (boundary == null) {
            synchronized (pivotLock) {
                boundary = pivot;
                if (boundary == null) {
                    boundary = key;
                    pivot = boundary;
                }
            }
        }
        Part<E> part = partFor(key, boundary);
        synchronized (part) {
            @SuppressWarnings("unchecked")
            Node<E>[] predecessors = (Node<E>[]) new Node<?>[MAX_LEVEL];
            Node<E> current = part.head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                while (current.next[level] != null
                        && current.next[level].key.compareTo(key) < 0) {
                    current = current.next[level];
                }
                predecessors[level] = current;
            }
            Node<E> next = current.next[0];
            if (next != null && next.key.compareTo(key) == 0) {
                return false;
            }
            int height = part.nextHeight();
            Node<E> node = new Node<E>(key, height);
            for (int level = 0; level < height; level++) {
                node.next[level] = predecessors[level].next[level];
                predecessors[level].next[level] = node;
            }
            part.count++;
            return true;
        }
    }

    public boolean remove(E key) {
        requireKey(key);
        E boundary = pivot;
        if (boundary == null) {
            return false;
        }
        Part<E> part = partFor(key, boundary);
        synchronized (part) {
            @SuppressWarnings("unchecked")
            Node<E>[] predecessors = (Node<E>[]) new Node<?>[MAX_LEVEL];
            Node<E> current = part.head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                while (current.next[level] != null
                        && current.next[level].key.compareTo(key) < 0) {
                    current = current.next[level];
                }
                predecessors[level] = current;
            }
            Node<E> node = current.next[0];
            if (node == null || node.key.compareTo(key) != 0) {
                return false;
            }
            for (int level = 0; level < node.next.length; level++) {
                predecessors[level].next[level] = node.next[level];
            }
            part.count--;
            return true;
        }
    }

    public boolean contains(E key) {
        requireKey(key);
        E boundary = pivot;
        if (boundary == null) {
            return false;
        }
        Part<E> part = partFor(key, boundary);
        synchronized (part) {
            Node<E> current = part.head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                while (current.next[level] != null
                        && current.next[level].key.compareTo(key) < 0) {
                    current = current.next[level];
                }
            }
            current = current.next[0];
            return current != null && current.key.compareTo(key) == 0;
        }
    }

    public long size() {
        synchronized (lower) {
            synchronized (upper) {
                return lower.count + upper.count;
            }
        }
    }

    public boolean isEmpty() {
        synchronized (lower) {
            synchronized (upper) {
                return lower.count == 0 && upper.count == 0;
            }
        }
    }

    public void clear() {
        synchronized (lower) {
            synchronized (upper) {
                for (int level = 0; level < MAX_LEVEL; level++) {
                    lower.head.next[level] = null;
                    upper.head.next[level] = null;
                }
                lower.count = 0;
                upper.count = 0;
            }
        }
    }

    public Object[] toArray() {
        synchronized (lower) {
            synchronized (upper) {
                long count = lower.count + upper.count;
                if (count > Integer.MAX_VALUE) {
                    throw new IllegalStateException("set is too large for an array");
                }
                Object[] result = new Object[(int) count];
                int index = 0;
                for (Node<E> node = lower.head.next[0]; node != null; node = node.next[0]) {
                    result[index++] = node.key;
                }
                for (Node<E> node = upper.head.next[0]; node != null; node = node.next[0]) {
                    result[index++] = node.key;
                }
                return result;
            }
        }
    }
}
