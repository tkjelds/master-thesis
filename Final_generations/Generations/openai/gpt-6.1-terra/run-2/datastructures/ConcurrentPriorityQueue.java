/**
 * An unbounded, thread-safe min-priority queue of int values.
 *
 * Equal values are inserted after existing equal values. poll and peek return
 * null when the queue is empty. Operations may wait for node locks and are
 * interruptible while waiting. No fairness guarantee is made.
 *
 * offer takes O(n) time; poll and peek take O(1) time, excluding lock waits.
 */
@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue {
    @interface ThreadSafe {}

    public static final class Entry {
        public final int value;

        private Entry(int value) {
            this.value = value;
        }
    }

    private static final class Node {
        final Entry entry;
        Node next;
        private boolean locked;

        Node(Entry entry) {
            this.entry = entry;
        }

        void lock() throws InterruptedException {
            synchronized (this) {
                while (locked) {
                    wait();
                }
                locked = true;
            }
        }

        void unlock() {
            synchronized (this) {
                locked = false;
                notifyAll();
            }
        }
    }

    private final Node head;
    private final Node tail;

    public ConcurrentPriorityQueue() {
        tail = new Node(null);
        head = new Node(null);
        head.next = tail;
    }

    public void offer(int value) throws InterruptedException {
        Node inserted = new Node(new Entry(value));
        Node previous = head;

        previous.lock();
        try {
            for (;;) {
                Node current = previous.next;
                current.lock();

                boolean retainCurrent = false;
                try {
                    if (current == tail || current.entry.value > value) {
                        inserted.next = current;
                        previous.next = inserted;
                        return;
                    }

                    previous.unlock();
                    previous = current;
                    retainCurrent = true;
                } finally {
                    if (!retainCurrent) {
                        current.unlock();
                    }
                }
            }
        } finally {
            previous.unlock();
        }
    }

    public Entry poll() throws InterruptedException {
        head.lock();
        try {
            Node first = head.next;
            if (first == tail) {
                return null;
            }

            first.lock();
            try {
                head.next = first.next;
                return first.entry;
            } finally {
                first.unlock();
            }
        } finally {
            head.unlock();
        }
    }

    public Entry peek() throws InterruptedException {
        head.lock();
        try {
            Node first = head.next;
            return first == tail ? null : first.entry;
        } finally {
            head.unlock();
        }
    }
}
