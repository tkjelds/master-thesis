@ConcurrentBag.ThreadSafe
public final class ConcurrentBag<E> {
    @interface ThreadSafe {}

    private static final int SHARD_COUNT = 16;

    private final Object[] locks = new Object[SHARD_COUNT];
    private final Node<E>[] heads;
    private final int[] shardSizes = new int[SHARD_COUNT];

    @SuppressWarnings("unchecked")
    public ConcurrentBag() {
        heads = (Node<E>[]) new Node<?>[SHARD_COUNT];
        for (int i = 0; i < SHARD_COUNT; i++) {
            locks[i] = new Object();
        }
    }

    public void add(E value) {
        requireNonNull(value);
        int shard = shardFor(value);
        synchronized (locks[shard]) {
            heads[shard] = new Node<E>(value, heads[shard]);
            shardSizes[shard]++;
        }
    }

    public boolean remove(E value) {
        requireNonNull(value);
        int shard = shardFor(value);
        synchronized (locks[shard]) {
            Node<E> previous = null;
            Node<E> current = heads[shard];

            while (current != null) {
                if (current.value.equals(value)) {
                    if (previous == null) {
                        heads[shard] = current.next;
                    } else {
                        previous.next = current.next;
                    }
                    shardSizes[shard]--;
                    return true;
                }
                previous = current;
                current = current.next;
            }
            return false;
        }
    }

    public boolean contains(E value) {
        requireNonNull(value);
        int shard = shardFor(value);
        synchronized (locks[shard]) {
            for (Node<E> current = heads[shard]; current != null; current = current.next) {
                if (current.value.equals(value)) {
                    return true;
                }
            }
            return false;
        }
    }

    public int size() {
        return sizeLocked(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public Object[] snapshot() {
        return snapshotLocked(0);
    }

    public void clear() {
        clearLocked(0);
    }

    private int sizeLocked(int shard) {
        if (shard == SHARD_COUNT) {
            int total = 0;
            for (int count : shardSizes) {
                total += count;
            }
            return total;
        }
        synchronized (locks[shard]) {
            return sizeLocked(shard + 1);
        }
    }

    private Object[] snapshotLocked(int shard) {
        if (shard == SHARD_COUNT) {
            int total = 0;
            for (int count : shardSizes) {
                total += count;
            }

            Object[] result = new Object[total];
            int index = 0;
            for (Node<E> head : heads) {
                for (Node<E> current = head; current != null; current = current.next) {
                    result[index++] = current.value;
                }
            }
            return result;
        }
        synchronized (locks[shard]) {
            return snapshotLocked(shard + 1);
        }
    }

    private void clearLocked(int shard) {
        if (shard == SHARD_COUNT) {
            return;
        }
        synchronized (locks[shard]) {
            clearLocked(shard + 1);
            heads[shard] = null;
            shardSizes[shard] = 0;
        }
    }

    private static int shardFor(Object value) {
        int hash = value.hashCode();
        hash ^= hash >>> 16;
        return hash & (SHARD_COUNT - 1);
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    private static final class Node<T> {
        private final T value;
        private Node<T> next;

        private Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }
}
