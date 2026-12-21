/**
 * An unbounded, nonblocking-at-the-API deque. Null elements are rejected:
 * offer methods return false for null, and poll/peek methods return null
 * when the deque is empty. Monitor acquisition may block.
 */
@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}

    private static final class Lock {}

    private static final class Node<T> {
        final T value;
        Node<T> next;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    private final Lock frontLock = new Lock();
    private final Lock backLock = new Lock();

    // Each chain runs from its end toward the middle of the deque.
    private Node<E> front;
    private Node<E> back;
    private long frontSize;
    private long backSize;

    public boolean offerFirst(E value) {
        if (value == null) {
            return false;
        }
        synchronized (frontLock) {
            front = new Node<E>(value, front);
            frontSize++;
            return true;
        }
    }

    public boolean offerLast(E value) {
        if (value == null) {
            return false;
        }
        synchronized (backLock) {
            back = new Node<E>(value, back);
            backSize++;
            return true;
        }
    }

    public E pollFirst() {
        return first(true);
    }

    public E peekFirst() {
        return first(false);
    }

    public E pollLast() {
        return last(true);
    }

    public E peekLast() {
        return last(false);
    }

    public boolean isEmpty() {
        synchronized (frontLock) {
            synchronized (backLock) {
                return front == null && back == null;
            }
        }
    }

    public long size() {
        synchronized (frontLock) {
            synchronized (backLock) {
                return frontSize + backSize;
            }
        }
    }

    private E first(boolean remove) {
        synchronized (frontLock) {
            if (front != null) {
                return readFront(remove);
            }
        }

        synchronized (frontLock) {
            synchronized (backLock) {
                if (front == null) {
                    if (back == null) {
                        return null;
                    }
                    refillFront();
                }
                return readFront(remove);
            }
        }
    }

    private E last(boolean remove) {
        synchronized (backLock) {
            if (back != null) {
                return readBack(remove);
            }
        }

        synchronized (frontLock) {
            synchronized (backLock) {
                if (back == null) {
                    if (front == null) {
                        return null;
                    }
                    refillBack();
                }
                return readBack(remove);
            }
        }
    }

    // The corresponding end lock must be held.
    private E readFront(boolean remove) {
        E value = front.value;
        if (remove) {
            front = front.next;
            frontSize--;
        }
        return value;
    }

    private E readBack(boolean remove) {
        E value = back.value;
        if (remove) {
            back = back.next;
            backSize--;
        }
        return value;
    }

    // Both locks must be held, and the receiving chain must be empty.
    private void refillFront() {
        long keep = backSize / 2;
        Node<E> moved;
        if (keep == 0) {
            moved = back;
            back = null;
        } else {
            Node<E> tail = back;
            for (long i = 1; i < keep; i++) {
                tail = tail.next;
            }
            moved = tail.next;
            tail.next = null;
        }
        front = reverse(moved);
        frontSize = backSize - keep;
        backSize = keep;
    }

    private void refillBack() {
        long keep = frontSize / 2;
        Node<E> moved;
        if (keep == 0) {
            moved = front;
            front = null;
        } else {
            Node<E> tail = front;
            for (long i = 1; i < keep; i++) {
                tail = tail.next;
            }
            moved = tail.next;
            tail.next = null;
        }
        back = reverse(moved);
        backSize = frontSize - keep;
        frontSize = keep;
    }

    private Node<E> reverse(Node<E> node) {
        Node<E> result = null;
        while (node != null) {
            Node<E> next = node.next;
            node.next = result;
            result = node;
            node = next;
        }
        return result;
    }
}
