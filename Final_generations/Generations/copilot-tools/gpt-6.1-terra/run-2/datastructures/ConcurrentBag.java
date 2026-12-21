@ConcurrentBag.ThreadSafe
public final class ConcurrentBag<E> {
    @interface ThreadSafe {}

    private static final int SHARD_COUNT = 32;

    private static final class Node<T> {
        final T value;
        final Node<T> next;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    private static final class Shard<T> {
        Node<T> head;
        long size;
    }

    private final Shard<E>[] shards;
    private volatile int removalProbe;

    @SuppressWarnings("unchecked")
    public ConcurrentBag() {
        shards = (Shard<E>[]) new Shard<?>[SHARD_COUNT];
        for (int i = 0; i < shards.length; i++) {
            shards[i] = new Shard<E>();
        }
    }

    // Null is reserved as the result of removing from an empty bag.
    public void add(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        int hash = value.hashCode();
        hash ^= hash >>> 16;
        Shard<E> shard = shards[hash & (SHARD_COUNT - 1)];
        synchronized (shard) {
            shard.head = new Node<E>(value, shard.head);
            shard.size++;
        }
    }

    // Returns null immediately if the bag is empty.
    public E remove() {
        int start = removalProbe;
        removalProbe = (start + 1) & (SHARD_COUNT - 1);

        for (int i = 0; i < SHARD_COUNT; i++) {
            Shard<E> shard = shards[(start + i) & (SHARD_COUNT - 1)];
            synchronized (shard) {
                if (shard.head != null) {
                    return removeHead(shard);
                }
            }
        }

        // A simultaneous view is needed before reporting an empty bag.
        return removeWithAllLocks(0);
    }

    public long size() {
        return sizeWithAllLocks(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    // Returns a point-in-time snapshot in unspecified order.
    public Object[] snapshot() {
        return snapshotWithAllLocks(0);
    }

    private E removeHead(Shard<E> shard) {
        Node<E> node = shard.head;
        shard.head = node.next;
        shard.size--;
        return node.value;
    }

    private E removeWithAllLocks(int index) {
        if (index == SHARD_COUNT) {
            for (int i = 0; i < SHARD_COUNT; i++) {
                if (shards[i].head != null) {
                    return removeHead(shards[i]);
                }
            }
            return null;
        }
        synchronized (shards[index]) {
            return removeWithAllLocks(index + 1);
        }
    }

    private long sizeWithAllLocks(int index) {
        if (index == SHARD_COUNT) {
            return lockedSize();
        }
        synchronized (shards[index]) {
            return sizeWithAllLocks(index + 1);
        }
    }

    private Object[] snapshotWithAllLocks(int index) {
        if (index == SHARD_COUNT) {
            long size = lockedSize();
            if (size > 2147483647L) {
                throw new IllegalStateException("Bag is too large for an array");
            }
            Object[] result = new Object[(int) size];
            int position = 0;
            for (int i = 0; i < SHARD_COUNT; i++) {
                for (Node<E> node = shards[i].head; node != null; node = node.next) {
                    result[position++] = node.value;
                }
            }
            return result;
        }
        synchronized (shards[index]) {
            return snapshotWithAllLocks(index + 1);
        }
    }

    private long lockedSize() {
        long total = 0;
        for (int i = 0; i < SHARD_COUNT; i++) {
            total += shards[i].size;
        }
        return total;
    }
}
