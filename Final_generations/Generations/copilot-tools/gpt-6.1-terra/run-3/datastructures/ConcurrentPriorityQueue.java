@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private static final class Node<T> {
        final T value;
        final int stripe;
        volatile Node<T> next;
        volatile boolean removed;

        Node(T value, int stripe) {
            this.value = value;
            this.stripe = stripe;
        }
    }

    private final Node<E> head = new Node<E>(null, 0);
    private final Object[] stripeLocks = new Object[STRIPE_COUNT];
    private final long[] counts = new long[STRIPE_COUNT];

    public ConcurrentPriorityQueue() {
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripeLocks[i] = new Object();
        }
    }

    public boolean offer(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        int stripe = System.identityHashCode(Thread.currentThread())
                & (STRIPE_COUNT - 1);
        Node<E> inserted = new Node<E>(value, stripe);

        for (;;) {
            Node<E> predecessor = head;
            Node<E> current = predecessor.next;

            while (current != null && current.value.compareTo(value) <= 0) {
                predecessor = current;
                current = current.next;
            }

            synchronized (predecessor) {
                if (!predecessor.removed && predecessor.next == current) {
                    synchronized (stripeLocks[stripe]) {
                        inserted.next = current;
                        predecessor.next = inserted;
                        counts[stripe]++;
                    }
                    return true;
                }
            }
        }
    }

    public boolean add(E value) {
        return offer(value);
    }

    public E peek() {
        Node<E> first = head.next;
        return first == null ? null : first.value;
    }

    public E poll() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            synchronized (first) {
                synchronized (stripeLocks[first.stripe]) {
                    first.removed = true;
                    head.next = first.next;
                    counts[first.stripe]--;
                }
            }
            return first.value;
        }
    }

    public boolean isEmpty() {
        return head.next == null;
    }

    public int size() {
        return sizeWithLocks(0);
    }

    private int sizeWithLocks(int index) {
        if (index == STRIPE_COUNT) {
            long total = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                total += counts[i];
                if (total >= Integer.MAX_VALUE) {
                    return Integer.MAX_VALUE;
                }
            }
            return (int) total;
        }

        synchronized (stripeLocks[index]) {
            return sizeWithLocks(index + 1);
        }
    }
}
