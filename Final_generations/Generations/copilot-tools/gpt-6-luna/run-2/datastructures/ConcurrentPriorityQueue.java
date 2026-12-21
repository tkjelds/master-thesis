@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final int DEFAULT_SHARD_COUNT = 16;
    private static final int INITIAL_CAPACITY = 8;

    private final Shard[] shards;

    private final class Shard {
        final Object monitor = new Object();
        Object[] elements = new Object[INITIAL_CAPACITY];
        int size;
    }

    public ConcurrentPriorityQueue() {
        this(DEFAULT_SHARD_COUNT);
    }

    public ConcurrentPriorityQueue(int shardCount) {
        if (shardCount <= 0) {
            throw new IllegalArgumentException("shardCount must be positive");
        }
        shards = new ConcurrentPriorityQueue.Shard[shardCount];
        for (int i = 0; i < shardCount; i++) {
            shards[i] = new Shard();
        }
    }

    public boolean offer(E value) {
        if (value == null) {
            throw new NullPointerException("value must not be null");
        }

        Shard shard = shardForCurrentThread();
        synchronized (shard.monitor) {
            ensureCapacity(shard);
            int index = shard.size++;
            while (index > 0) {
                int parent = (index - 1) / 2;
                E parentValue = valueAt(shard, parent);
                if (value.compareTo(parentValue) >= 0) {
                    break;
                }
                shard.elements[index] = parentValue;
                index = parent;
            }
            shard.elements[index] = value;
        }
        return true;
    }

    public boolean add(E value) {
        return offer(value);
    }

    public E peek() {
        return peekWithAllLocks(0);
    }

    public E poll() {
        return pollWithAllLocks(0);
    }

    public E element() {
        E value = peek();
        if (value == null) {
            throw new IllegalStateException("queue is empty");
        }
        return value;
    }

    public E remove() {
        E value = poll();
        if (value == null) {
            throw new IllegalStateException("queue is empty");
        }
        return value;
    }

    public int size() {
        long count = sizeWithAllLocks(0);
        if (count > Integer.MAX_VALUE) {
            throw new IllegalStateException("queue size exceeds the int range");
        }
        return (int) count;
    }

    public boolean isEmpty() {
        return peek() == null;
    }

    public void clear() {
        clearWithAllLocks(0);
    }

    private Shard shardForCurrentThread() {
        long threadId = Thread.currentThread().getId();
        return shards[(int) (threadId % shards.length)];
    }

    private void ensureCapacity(Shard shard) {
        if (shard.size < shard.elements.length) {
            return;
        }
        int oldCapacity = shard.elements.length;
        int newCapacity = oldCapacity + oldCapacity / 2 + 1;
        if (newCapacity <= oldCapacity) {
            throw new OutOfMemoryError("queue shard capacity overflow");
        }
        Object[] expanded = new Object[newCapacity];
        System.arraycopy(shard.elements, 0, expanded, 0, shard.size);
        shard.elements = expanded;
    }

    @SuppressWarnings("unchecked")
    private E valueAt(Shard shard, int index) {
        return (E) shard.elements[index];
    }

    private E peekWithAllLocks(int index) {
        if (index < shards.length) {
            synchronized (shards[index].monitor) {
                return peekWithAllLocks(index + 1);
            }
        }

        E minimum = null;
        for (Shard shard : shards) {
            if (shard.size > 0) {
                E candidate = valueAt(shard, 0);
                if (minimum == null || candidate.compareTo(minimum) < 0) {
                    minimum = candidate;
                }
            }
        }
        return minimum;
    }

    private E pollWithAllLocks(int index) {
        if (index < shards.length) {
            synchronized (shards[index].monitor) {
                return pollWithAllLocks(index + 1);
            }
        }

        Shard minimumShard = null;
        E minimum = null;
        for (Shard shard : shards) {
            if (shard.size > 0) {
                E candidate = valueAt(shard, 0);
                if (minimum == null || candidate.compareTo(minimum) < 0) {
                    minimum = candidate;
                    minimumShard = shard;
                }
            }
        }
        if (minimumShard != null) {
            removeMinimum(minimumShard);
        }
        return minimum;
    }

    private long sizeWithAllLocks(int index) {
        if (index < shards.length) {
            synchronized (shards[index].monitor) {
                return sizeWithAllLocks(index + 1);
            }
        }

        long count = 0;
        for (Shard shard : shards) {
            count += shard.size;
        }
        return count;
    }

    private void clearWithAllLocks(int index) {
        if (index < shards.length) {
            synchronized (shards[index].monitor) {
                clearWithAllLocks(index + 1);
            }
            return;
        }

        for (Shard shard : shards) {
            for (int i = 0; i < shard.size; i++) {
                shard.elements[i] = null;
            }
            shard.size = 0;
        }
    }

    private void removeMinimum(Shard shard) {
        int lastIndex = --shard.size;
        Object last = shard.elements[lastIndex];
        shard.elements[lastIndex] = null;
        if (lastIndex == 0) {
            return;
        }

        int index = 0;
        int half = shard.size / 2;
        while (index < half) {
            int child = index * 2 + 1;
            int right = child + 1;
            if (right < shard.size
                    && valueAt(shard, right).compareTo(valueAt(shard, child)) < 0) {
                child = right;
            }
            E childValue = valueAt(shard, child);
            @SuppressWarnings("unchecked")
            E lastValue = (E) last;
            if (lastValue.compareTo(childValue) <= 0) {
                break;
            }
            shard.elements[index] = childValue;
            index = child;
        }
        shard.elements[index] = last;
    }
}
