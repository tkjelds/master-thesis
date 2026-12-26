@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue {
    @interface ThreadSafe {}

    public static final class Result {
        public final int value;

        private Result(int value) {
            this.value = value;
        }
    }

    private static final class Node {
        final int value;
        volatile Node next;

        // Protected by this node's intrinsic monitor.
        boolean locked;

        Node(int value) {
            this.value = value;
        }
    }

    private final Node head = new Node(0);

    private static void lock(Node node) throws InterruptedException {
        synchronized (node) {
            while (node.locked) {
                node.wait();
            }
            node.locked = true;
        }
    }

    private static void unlock(Node node) {
        synchronized (node) {
            node.locked = false;
            node.notifyAll();
        }
    }

    /*
     * Inserts a value. The queue is unbounded. Lock contention may block;
     * interruption while waiting leaves the queue unchanged.
     *
     * Time: O(n).
     */
    public void add(int value) throws InterruptedException {
        Node added = new Node(value);
        Node current = head;

        lock(current);
        try {
            while (true) {
                Node next = current.next;
                if (next == null || next.value > value) {
                    added.next = next;
                    current.next = added;
                    return;
                }

                lock(next);
                unlock(current);
                current = next;
            }
        } finally {
            unlock(current);
        }
    }

    /*
     * Removes and returns the minimum, or returns null if empty.
     * It does not wait for an element, but may block on lock contention.
     * Interruption while waiting leaves the queue unchanged.
     *
     * Time: O(1), excluding lock contention.
     */
    public Result poll() throws InterruptedException {
        lock(head);
        try {
            Node first = head.next;
            if (first == null) {
                return null;
            }

            lock(first);
            try {
                Result result = new Result(first.value);
                head.next = first.next;
                return result;
            } finally {
                unlock(first);
            }
        } finally {
            unlock(head);
        }
    }

    /*
     * Returns the minimum without removing it, or null if empty.
     * Time: O(1).
     */
    public Result peek() {
        Node first = head.next;
        return first == null ? null : new Result(first.value);
    }

    /*
     * Returns whether the queue is empty at the instant of the read.
     * Time: O(1).
     */
    public boolean isEmpty() {
        return head.next == null;
    }
}
