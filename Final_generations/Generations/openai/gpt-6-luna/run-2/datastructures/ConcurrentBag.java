@ConcurrentBag.ThreadSafe
public class ConcurrentBag<E> {
    @interface ThreadSafe {}

    private static final int DEFAULT_SHARD_COUNT = 32;
    private static final int INITIAL_CAPACITY = 4;
    private static final int MAX_ARRAY_SIZE = Integer.MAX_VALUE - 8;

    private static final class Shard {
        final Object lock = new Object();
        Object[] elements = new Object[INITIAL_CAPACITY];
        int size;
    }

    private final Shard[] shards;

    public ConcurrentBag() {
        this(DEFAULT_SHARD_COUNT);
    }

    public ConcurrentBag(int shardCount) {
        if (shardCount <= 0) {
            throw new IllegalArgumentException("shardCount must be positive");
        }

        shards = new Shard[shardCount];
        for (int i = 0; i < shardCount; i++) {
            shards[i] = new Shard();
        }
    }

    /**
     * Adds one occurrence of the element. Null elements are allowed.
     */
    public boolean add(E element) {
        Shard shard = shardFor(element);
        synchronized (shard.lock) {
            if (shard.size == shard.elements.length) {
                grow(shard);
            }
            shard.elements[shard.size++] = element;
            return true;
        }
    }

    /**
     * Removes one occurrence equal to the given element, if present.
     */
    public boolean remove(E element) {
        Shard shard = shardFor(element);
        synchronized (shard.lock) {
            for (int i = 0; i < shard.size; i++) {
                if (elementsEqual(element, shard.elements[i])) {
                    int last = --shard.size;
                    shard.elements[i] = shard.elements[last];
                    shard.elements[last] = null;
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Returns whether at least one occurrence equal to the given element exists.
     */
    public boolean contains(E element) {
        Shard shard = shardFor(element);
        synchronized (shard.lock) {
            for (int i = 0; i < shard.size; i++) {
                if (elementsEqual(element, shard.elements[i])) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Returns the number of elements in the bag at one instant.
     */
    public int size() {
        return withAllLocks(0, 0L);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Returns an independent array containing a consistent snapshot of the bag.
     */
    public Object[] toArray() {
        synchronized (shards[0].lock) {
            return snapshotWithFirstLockHeld(1);
        }
    }

    private Object[] snapshotWithFirstLockHeld(int index) {
        if (index == shards.length) {
            int total = 0;
            for (Shard shard : shards) {
                total += shard.size;
            }

            Object[] result = new Object[total];
            int position = 0;
            for (Shard shard : shards) {
                System.arraycopy(shard.elements, 0, result, position, shard.size);
                position += shard.size;
            }
            return result;
        }

        synchronized (shards[index].lock) {
            return snapshotWithFirstLockHeld(index + 1);
        }
    }

    private int withAllLocks(int index, long total) {
        if (index == shards.length) {
            return (int) total;
        }

        synchronized (shards[index].lock) {
            return withAllLocks(index + 1, total + shards[index].size);
        }
    }

    private Shard shardFor(Object element) {
        int hash = element == null ? 0 : element.hashCode();
        hash ^= hash >>> 16;
        return shards[(hash & 0x7fffffff) % shards.length];
    }

    private static boolean elementsEqual(Object requested, Object stored) {
        return requested == null ? stored == null : requested.equals(stored);
    }

    private static void grow(Shard shard) {
        int oldCapacity = shard.elements.length;
        if (oldCapacity >= MAX_ARRAY_SIZE) {
            throw new IllegalStateException("Bag shard is too large");
        }

        int newCapacity = oldCapacity <= MAX_ARRAY_SIZE / 2
                ? oldCapacity * 2
                : MAX_ARRAY_SIZE;
        Object[] replacement = new Object[newCapacity];
        System.arraycopy(shard.elements, 0, replacement, 0, shard.size);
        shard.elements = replacement;
    }
}
