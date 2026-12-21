@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue {
    @interface ThreadSafe {}

    /*
     * An unbounded min-priority queue of int values.
     * poll() and peek() throw IllegalStateException when the queue is empty.
     * Operations that wait for a node lock preserve the thread's interrupt status.
     */

    private static final class Node {
        final int value;
        Node next;

        // Accessed only while synchronized on this node.
        boolean locked;

        Node(int value) {
            this.value = value;
        }
    }

    private final Node head = new Node(0);

    private static void lock(Node node) {
        boolean interrupted = false;

        synchronized (node) {
            while (node.locked) {
                try {
                    node.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            node.locked = true;
        }

        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void unlock(Node node) {
        synchronized (node) {
            node.locked = false;
            node.notifyAll();
        }
    }

    /*
     * Inserts a value in ascending order. Traversal uses hand-over-hand
     * node locks, so operations at different positions can proceed concurrently.
     * Takes O(n) time, excluding contention.
     */
    public void add(int value) {
        Node inserted = new Node(value);
        Node predecessor = head;

        lock(predecessor);
        try {
            while (true) {
                Node current = predecessor.next;

                if (current == null || current.value > value) {
                    inserted.next = current;
                    predecessor.next = inserted;
                    return;
                }

                lock(current);
                unlock(predecessor);
                predecessor = current;
            }
        } finally {
            unlock(predecessor);
        }
    }

    /*
     * Removes and returns the smallest value.
     * Takes O(1) time, excluding contention.
     */
    public int poll() {
        lock(head);
        try {
            Node first = head.next;
            if (first == null) {
                throw new IllegalStateException("Priority queue is empty");
            }

            lock(first);
            try {
                head.next = first.next;
                return first.value;
            } finally {
                unlock(first);
            }
        } finally {
            unlock(head);
        }
    }

    /*
     * Returns the smallest value without removing it.
     * Takes O(1) time, excluding contention.
     */
    public int peek() {
        lock(head);
        try {
            Node first = head.next;
            if (first == null) {
                throw new IllegalStateException("Priority queue is empty");
            }
            return first.value;
        } finally {
            unlock(head);
        }
    }

    public boolean isEmpty() {
        lock(head);
        try {
            return head.next == null;
        } finally {
            unlock(head);
        }
    }
}
