@DelayQueue.ThreadSafe
public final class DelayQueue<E> {
    @interface ThreadSafe {}

    private static final long MAX_DELAY_NANOS = Long.MAX_VALUE >>> 1;

    private static final class NodeLock {
        private boolean locked;

        void lock() {
            boolean interrupted = false;
            synchronized (this) {
                while (locked) {
                    try {
                        wait();
                    } catch (InterruptedException exception) {
                        interrupted = true;
                    }
                }
                locked = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void unlock() {
            synchronized (this) {
                locked = false;
                notifyAll();
            }
        }
    }

    private static final class Node<T> {
        final T value;
        final long deadline;
        final NodeLock lock = new NodeLock();
        volatile Node<T> next;

        Node(T value, long deadline) {
            this.value = value;
            this.deadline = deadline;
        }
    }

    private final Node<E> head = new Node<E>(null, 0L);
    private final Object wakeMonitor = new Object();

    public boolean offer(E element, long delayNanos) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        long delay = delayNanos <= 0L ? 0L : Math.min(delayNanos, MAX_DELAY_NANOS);
        Node<E> inserted = new Node<E>(element, System.nanoTime() + delay);
        Node<E> previous = head;
        previous.lock.lock();

        Node<E> current = previous.next;
        if (current != null) {
            current.lock.lock();
        }

        while (current != null) {
            if (inserted.deadline - current.deadline < 0L) {
                inserted.next = current;
                previous.next = inserted;
                current.lock.unlock();
                previous.lock.unlock();
                signalWaiters();
                return true;
            }

            Node<E> next = current.next;
            if (next != null) {
                next.lock.lock();
            }
            previous.lock.unlock();
            previous = current;
            current = next;
        }

        previous.next = inserted;
        previous.lock.unlock();
        signalWaiters();
        return true;
    }

    public void put(E element, long delayNanos) {
        offer(element, delayNanos);
    }

    public E poll() {
        Node<E> first = head.next;
        if (first == null) {
            return null;
        }

        head.lock.lock();
        first = head.next;
        if (first == null) {
            head.lock.unlock();
            return null;
        }

        first.lock.lock();
        if (first.deadline - System.nanoTime() > 0L) {
            first.lock.unlock();
            head.lock.unlock();
            return null;
        }

        head.next = first.next;
        first.lock.unlock();
        head.lock.unlock();
        signalWaiters();
        return first.value;
    }

    public E peek() {
        head.lock.lock();
        Node<E> first = head.next;
        if (first == null) {
            head.lock.unlock();
            return null;
        }

        first.lock.lock();
        E value = first.value;
        first.lock.unlock();
        head.lock.unlock();
        return value;
    }

    public E take() throws InterruptedException {
        while (true) {
            Node<E> first;
            long remaining;

            synchronized (wakeMonitor) {
                first = firstNode();
                if (first == null) {
                    wakeMonitor.wait();
                    continue;
                }

                remaining = first.deadline - System.nanoTime();
                if (remaining > 0L) {
                    long millis = remaining / 1_000_000L;
                    int nanos = (int) (remaining % 1_000_000L);
                    wakeMonitor.wait(millis, nanos);
                    continue;
                }
            }

            E value = poll();
            if (value != null) {
                return value;
            }
        }
    }

    private Node<E> firstNode() {
        head.lock.lock();
        Node<E> first = head.next;
        if (first != null) {
            first.lock.lock();
            first.lock.unlock();
        }
        head.lock.unlock();
        return first;
    }

    private void signalWaiters() {
        synchronized (wakeMonitor) {
            wakeMonitor.notifyAll();
        }
    }
}
