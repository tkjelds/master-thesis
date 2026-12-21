@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue<E> {
    @interface ThreadSafe {}

    /**
     * Must define a stable, transitive ordering and be safe for concurrent calls.
     * It must not call operations on this queue.
     */
    public interface Comparator<T> {
        int compare(T left, T right);
    }

    private static final int SHARD_COUNT = 16;
    private static final int MAX_ARRAY_SIZE = Integer.MAX_VALUE - 8;
    private static final int PEEK = 0;
    private static final int POLL = 1;
    private static final int SIZE = 2;
    private static final int CLEAR = 3;

    private static final class Shard {
        Object[] heap;
        int size;
    }

    private static final class Result {
        Object value;
        long size;
    }

    private final Comparator<? super E> comparator;
    private final Shard[] shards;

    public ConcurrentPriorityQueue(Comparator<? super E> comparator) {
        if (comparator == null) {
            throw new NullPointerException("comparator");
        }
        this.comparator = comparator;
        this.shards = new Shard[SHARD_COUNT];
        for (int i = 0; i < shards.length; i++) {
            shards[i] = new Shard();
        }
    }

    /**
     * Inserts a non-null value. Values must not be modified in a way that
     * changes their ordering while they are in the queue.
     */
    public boolean offer(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        int hash = value.hashCode();
        hash ^= hash >>> 16;
        Shard shard = shards[hash & (SHARD_COUNT - 1)];

        synchronized (shard) {
            int index = shard.size;
            if (index == MAX_ARRAY_SIZE) {
                throw new IllegalStateException("shard capacity exceeded");
            }

            int destination = index;
            while (destination > 0) {
                int parent = (destination - 1) >>> 1;
                if (comparator.compare(value, element(shard.heap, parent)) >= 0) {
                    break;
                }
                destination = parent;
            }

            ensureCapacity(shard, index + 1);
            while (index > destination) {
                int parent = (index - 1) >>> 1;
                shard.heap[index] = shard.heap[parent];
                index = parent;
            }
            shard.heap[destination] = value;
            shard.size++;
        }
        return true;
    }

    /** Returns the least value, or null if the queue is empty. */
    public E peek() {
        Result result = new Result();
        withAllShards(0, PEEK, result);
        return cast(result.value);
    }

    /** Removes and returns the least value, or null if the queue is empty. */
    public E poll() {
        Result result = new Result();
        withAllShards(0, POLL, result);
        return cast(result.value);
    }

    /** Returns an exact size at one instant during this call. */
    public long size() {
        Result result = new Result();
        withAllShards(0, SIZE, result);
        return result.size;
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        withAllShards(0, CLEAR, new Result());
    }

    private void withAllShards(int index, int operation, Result result) {
        if (index < shards.length) {
            synchronized (shards[index]) {
                withAllShards(index + 1, operation, result);
            }
            return;
        }

        if (operation == CLEAR) {
            for (int i = 0; i < shards.length; i++) {
                shards[i].heap = null;
                shards[i].size = 0;
            }
        } else if (operation == SIZE) {
            for (int i = 0; i < shards.length; i++) {
                result.size += shards[i].size;
            }
        } else {
            Shard minimum = null;
            for (int i = 0; i < shards.length; i++) {
                Shard shard = shards[i];
                if (shard.size != 0 &&
                    (minimum == null ||
                     comparator.compare(element(shard.heap, 0),
                                        element(minimum.heap, 0)) < 0)) {
                    minimum = shard;
                }
            }
            if (minimum != null) {
                result.value = minimum.heap[0];
                if (operation == POLL) {
                    removeMinimum(minimum);
                }
            }
        }
    }

    private void removeMinimum(Shard shard) {
        int last = shard.size - 1;
        if (last == 0) {
            shard.heap[0] = null;
            shard.size = 0;
            return;
        }

        E replacement = element(shard.heap, last);
        int[] path = new int[32];
        int pathLength = 0;
        int index = 0;

        while (index < last / 2) {
            int left = index * 2 + 1;
            int right = left + 1;
            int child = left;
            if (right < last &&
                comparator.compare(element(shard.heap, right),
                                   element(shard.heap, left)) < 0) {
                child = right;
            }
            if (comparator.compare(replacement, element(shard.heap, child)) <= 0) {
                break;
            }
            path[pathLength++] = child;
            index = child;
        }

        index = 0;
        for (int i = 0; i < pathLength; i++) {
            int child = path[i];
            shard.heap[index] = shard.heap[child];
            index = child;
        }
        shard.heap[index] = replacement;
        shard.heap[last] = null;
        shard.size = last;
    }

    private void ensureCapacity(Shard shard, int required) {
        int oldCapacity = shard.heap == null ? 0 : shard.heap.length;
        if (oldCapacity >= required) {
            return;
        }

        long grown = oldCapacity == 0 ? 8L : (long) oldCapacity * 2;
        int capacity = (int) (grown > MAX_ARRAY_SIZE ? MAX_ARRAY_SIZE : grown);
        if (capacity < required) {
            capacity = required;
        }

        Object[] replacement = new Object[capacity];
        for (int i = 0; i < shard.size; i++) {
            replacement[i] = shard.heap[i];
        }
        shard.heap = replacement;
    }

    @SuppressWarnings("unchecked")
    private E element(Object[] heap, int index) {
        return (E) heap[index];
    }

    @SuppressWarnings("unchecked")
    private E cast(Object value) {
        return (E) value;
    }
}
