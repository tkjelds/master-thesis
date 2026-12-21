/**
 * An unbounded, thread-safe deque that does not permit null elements.
 *
 * Insertion fails with NullPointerException for null and may fail with
 * OutOfMemoryError if allocation is impossible. Poll and peek operations
 * return null when empty. Remove and get operations throw
 * IllegalStateException when empty.
 *
 * Operations do not wait for elements or capacity. They may wait to acquire
 * intrinsic locks; lock acquisition is not guaranteed to be fair.
 *
 * Each end normally uses its own lock. When an end is empty, an operation
 * acquires both locks and, if necessary, transfers approximately half the
 * elements from the other end. Snapshot and size operations also acquire
 * both locks. All public operations are linearizable.
 *
 * End operations take amortized O(1) time; an individual operation can take
 * O(n) time when it transfers elements. toArray takes O(n) time and space.
 */
@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Object firstLock = new Object();
    private final Object lastLock = new Object();

    /*
     * firstHead runs from the front toward the middle.
     * lastHead runs from the back toward the middle.
     */
    private Node<E> firstHead;
    private Node<E> lastHead;
    private long firstCount;
    private long lastCount;

    public ConcurrentDeque() {
    }

    public void addFirst(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        Node<E> node = new Node<E>(element);
        synchronized (firstLock) {
            node.next = firstHead;
            firstHead = node;
            firstCount++;
        }
    }

    public void addLast(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        Node<E> node = new Node<E>(element);
        synchronized (lastLock) {
            node.next = lastHead;
            lastHead = node;
            lastCount++;
        }
    }

    public boolean offerFirst(E element) {
        addFirst(element);
        return true;
    }

    public boolean offerLast(E element) {
        addLast(element);
        return true;
    }

    public E pollFirst() {
        synchronized (firstLock) {
            if (firstHead != null) {
                return unlinkFirst();
            }
        }

        synchronized (firstLock) {
            synchronized (lastLock) {
                if (firstHead == null) {
                    if (lastHead == null) {
                        return null;
                    }
                    refillFirst();
                }
                return unlinkFirst();
            }
        }
    }

    public E pollLast() {
        synchronized (lastLock) {
            if (lastHead != null) {
                return unlinkLast();
            }
        }

        synchronized (firstLock) {
            synchronized (lastLock) {
                if (lastHead == null) {
                    if (firstHead == null) {
                        return null;
                    }
                    refillLast();
                }
                return unlinkLast();
            }
        }
    }

    public E peekFirst() {
        synchronized (firstLock) {
            if (firstHead != null) {
                return firstHead.value;
            }
        }

        synchronized (firstLock) {
            synchronized (lastLock) {
                if (firstHead == null) {
                    if (lastHead == null) {
                        return null;
                    }
                    refillFirst();
                }
                return firstHead.value;
            }
        }
    }

    public E peekLast() {
        synchronized (lastLock) {
            if (lastHead != null) {
                return lastHead.value;
            }
        }

        synchronized (firstLock) {
            synchronized (lastLock) {
                if (lastHead == null) {
                    if (firstHead == null) {
                        return null;
                    }
                    refillLast();
                }
                return lastHead.value;
            }
        }
    }

    public E removeFirst() {
        E value = pollFirst();
        if (value == null) {
            throw new IllegalStateException("deque is empty");
        }
        return value;
    }

    public E removeLast() {
        E value = pollLast();
        if (value == null) {
            throw new IllegalStateException("deque is empty");
        }
        return value;
    }

    public E getFirst() {
        E value = peekFirst();
        if (value == null) {
            throw new IllegalStateException("deque is empty");
        }
        return value;
    }

    public E getLast() {
        E value = peekLast();
        if (value == null) {
            throw new IllegalStateException("deque is empty");
        }
        return value;
    }

    public boolean isEmpty() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                return firstHead == null && lastHead == null;
            }
        }
    }

    /**
     * Returns the number of elements, capped at Integer.MAX_VALUE.
     */
    public int size() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                long count = firstCount + lastCount;
                return count > Integer.MAX_VALUE
                        ? Integer.MAX_VALUE : (int) count;
            }
        }
    }

    public long longSize() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                return firstCount + lastCount;
            }
        }
    }

    public void clear() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                firstHead = null;
                lastHead = null;
                firstCount = 0;
                lastCount = 0;
            }
        }
    }

    /**
     * Returns a consistent snapshot ordered from first to last.
     *
     * @throws IllegalStateException if the snapshot cannot be indexed by int
     */
    public Object[] toArray() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                long count = firstCount + lastCount;
                if (count > Integer.MAX_VALUE) {
                    throw new IllegalStateException("deque is too large for an array");
                }

                Object[] result = new Object[(int) count];
                int index = 0;
                for (Node<E> node = firstHead; node != null; node = node.next) {
                    result[index++] = node.value;
                }

                index = result.length - 1;
                for (Node<E> node = lastHead; node != null; node = node.next) {
                    result[index--] = node.value;
                }
                return result;
            }
        }
    }

    // Caller holds firstLock and firstHead is non-null.
    private E unlinkFirst() {
        Node<E> node = firstHead;
        firstHead = node.next;
        node.next = null;
        firstCount--;
        return node.value;
    }

    // Caller holds lastLock and lastHead is non-null.
    private E unlinkLast() {
        Node<E> node = lastHead;
        lastHead = node.next;
        node.next = null;
        lastCount--;
        return node.value;
    }

    // Caller holds both locks; firstHead is null and lastHead is non-null.
    private void refillFirst() {
        long keep = lastCount / 2;
        Node<E> moved;

        if (keep == 0) {
            moved = lastHead;
            lastHead = null;
        } else {
            Node<E> tail = lastHead;
            for (long i = 1; i < keep; i++) {
                tail = tail.next;
            }
            moved = tail.next;
            tail.next = null;
        }

        firstHead = reverse(moved);
        firstCount = lastCount - keep;
        lastCount = keep;
    }

    // Caller holds both locks; lastHead is null and firstHead is non-null.
    private void refillLast() {
        long keep = firstCount / 2;
        Node<E> moved;

        if (keep == 0) {
            moved = firstHead;
            firstHead = null;
        } else {
            Node<E> tail = firstHead;
            for (long i = 1; i < keep; i++) {
                tail = tail.next;
            }
            moved = tail.next;
            tail.next = null;
        }

        lastHead = reverse(moved);
        lastCount = firstCount - keep;
        firstCount = keep;
    }

    private Node<E> reverse(Node<E> head) {
        Node<E> result = null;
        while (head != null) {
            Node<E> next = head.next;
            head.next = result;
            result = head;
            head = next;
        }
        return result;
    }
}
