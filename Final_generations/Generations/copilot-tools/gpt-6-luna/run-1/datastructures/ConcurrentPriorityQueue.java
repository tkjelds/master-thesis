@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue {
    @interface ThreadSafe {}

    private static final int SHARD_COUNT = 16;

    private final Shard[] shards = new Shard[SHARD_COUNT];

    public ConcurrentPriorityQueue() {
        for (int i = 0; i < SHARD_COUNT; i++) {
            shards[i] = new Shard();
        }
    }

    public boolean offer(int priority) {
        Shard shard = shards[shardIndex(priority)];
        synchronized (shard) {
            Node node = new Node(priority);
            if (shard.head == null || priority < shard.head.priority) {
                node.next = shard.head;
                shard.head = node;
            } else {
                Node current = shard.head;
                while (current.next != null && current.next.priority <= priority) {
                    current = current.next;
                }
                node.next = current.next;
                current.next = node;
            }
            shard.size++;
        }
        return true;
    }

    public boolean tryPoll(int[] result) {
        validateResult(result);
        return pollWithAllShards(0, result);
    }

    public boolean tryPeek(int[] result) {
        validateResult(result);
        return peekWithAllShards(0, result);
    }

    public boolean isEmpty() {
        return isEmptyWithAllShards(0);
    }

    public long size() {
        return sizeWithAllShards(0);
    }

    private boolean pollWithAllShards(int index, int[] result) {
        if (index == SHARD_COUNT) {
            int minimumShard = -1;
            int minimum = 0;

            for (int i = 0; i < SHARD_COUNT; i++) {
                Node head = shards[i].head;
                if (head != null && (minimumShard == -1 || head.priority < minimum)) {
                    minimum = head.priority;
                    minimumShard = i;
                }
            }

            if (minimumShard == -1) {
                return false;
            }

            Shard shard = shards[minimumShard];
            result[0] = shard.head.priority;
            shard.head = shard.head.next;
            shard.size--;
            return true;
        }

        synchronized (shards[index]) {
            return pollWithAllShards(index + 1, result);
        }
    }

    private boolean peekWithAllShards(int index, int[] result) {
        if (index == SHARD_COUNT) {
            boolean found = false;
            int minimum = 0;

            for (int i = 0; i < SHARD_COUNT; i++) {
                Node head = shards[i].head;
                if (head != null && (!found || head.priority < minimum)) {
                    minimum = head.priority;
                    found = true;
                }
            }

            if (found) {
                result[0] = minimum;
            }
            return found;
        }

        synchronized (shards[index]) {
            return peekWithAllShards(index + 1, result);
        }
    }

    private boolean isEmptyWithAllShards(int index) {
        if (index == SHARD_COUNT) {
            for (int i = 0; i < SHARD_COUNT; i++) {
                if (shards[i].head != null) {
                    return false;
                }
            }
            return true;
        }

        synchronized (shards[index]) {
            return isEmptyWithAllShards(index + 1);
        }
    }

    private long sizeWithAllShards(int index) {
        if (index == SHARD_COUNT) {
            long total = 0;
            for (int i = 0; i < SHARD_COUNT; i++) {
                total += shards[i].size;
            }
            return total;
        }

        synchronized (shards[index]) {
            return sizeWithAllShards(index + 1);
        }
    }

    private static int shardIndex(int priority) {
        return (priority ^ (priority >>> 16)) & (SHARD_COUNT - 1);
    }

    private static void validateResult(int[] result) {
        if (result == null || result.length == 0) {
            throw new IllegalArgumentException("result must contain at least one element");
        }
    }

    private static final class Shard {
        private Node head;
        private long size;
    }

    private static final class Node {
        private final int priority;
        private Node next;

        private Node(int priority) {
            this.priority = priority;
        }
    }
}
