/**
 * An unbounded, thread-safe deque. Null elements are not permitted.
 *
 * Poll and peek operations return null when empty; remove and get operations
 * throw IllegalStateException. Operations do not wait for elements, although
 * they may wait to acquire an intrinsic lock. No fairness is guaranteed.
 *
 * Each end normally uses its own lock. When an end is empty, both locks are
 * acquired in front-to-back order and elements may be redistributed.
 * Redistribution takes O(n); other end operations take O(1).
 */
@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E item;
        Node<E> next;

        Node(E item, Node<E> next) {
            this.item = item;
            this.next = next;
        }
    }

    private final Object frontLock = new Object();
    private final Object backLock = new Object();
    private Node<E> front;
    private Node<E> back;
    private long frontSize;
    private long backSize;

    public void addFirst(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }
        synchronized (frontLock) {
            front = new Node<E>(element, front);
            frontSize++;
        }
    }

    public void addLast(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }
        synchronized (backLock) {
            back = new Node<E>(element, back);
            backSize++;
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
        return first(true);
    }

    public E pollLast() {
        return last(true);
    }

    public E peekFirst() {
        return first(false);
    }

    public E peekLast() {
        return last(false);
    }

    public E removeFirst() {
        E element = pollFirst();
        if (element == null) {
            throw new IllegalStateException("deque is empty");
        }
        return element;
    }

    public E removeLast() {
        E element = pollLast();
        if (element == null) {
            throw new IllegalStateException("deque is empty");
        }
        return element;
    }

    public E getFirst() {
        E element = peekFirst();
        if (element == null) {
            throw new IllegalStateException("deque is empty");
        }
        return element;
    }

    public E getLast() {
        E element = peekLast();
        if (element == null) {
            throw new IllegalStateException("deque is empty");
        }
        return element;
    }

    /** Returns the number of elements, capped at Integer.MAX_VALUE. */
    public int size() {
        synchronized (frontLock) {
            synchronized (backLock) {
                long total = frontSize + backSize;
                return total >= 2147483647L ? 2147483647 : (int) total;
            }
        }
    }

    public boolean isEmpty() {
        synchronized (frontLock) {
            synchronized (backLock) {
                return front == null && back == null;
            }
        }
    }

    public void clear() {
        synchronized (frontLock) {
            synchronized (backLock) {
                front = null;
                back = null;
                frontSize = 0;
                backSize = 0;
            }
        }
    }

    private E first(boolean remove) {
        synchronized (frontLock) {
            if (front != null) {
                return takeFront(remove);
            }
        }
        synchronized (frontLock) {
            synchronized (backLock) {
                if (front == null && back != null) {
                    moveToFront();
                }
                return front == null ? null : takeFront(remove);
            }
        }
    }

    private E last(boolean remove) {
        synchronized (backLock) {
            if (back != null) {
                return takeBack(remove);
            }
        }
        synchronized (frontLock) {
            synchronized (backLock) {
                if (back == null && front != null) {
                    moveToBack();
                }
                return back == null ? null : takeBack(remove);
            }
        }
    }

    private E takeFront(boolean remove) {
        E element = front.item;
        if (remove) {
            front = front.next;
            frontSize--;
        }
        return element;
    }

    private E takeBack(boolean remove) {
        E element = back.item;
        if (remove) {
            back = back.next;
            backSize--;
        }
        return element;
    }

    // Both locks are held. Keep the back half in place and reverse the rest.
    private void moveToFront() {
        long keep = backSize / 2;
        Node<E> moved;
        if (keep == 0) {
            moved = back;
            back = null;
        } else {
            Node<E> end = back;
            for (long i = 1; i < keep; i++) {
                end = end.next;
            }
            moved = end.next;
            end.next = null;
        }
        front = reverse(moved);
        frontSize = backSize - keep;
        backSize = keep;
    }

    // Both locks are held. Keep the front half in place and reverse the rest.
    private void moveToBack() {
        long keep = frontSize / 2;
        Node<E> moved;
        if (keep == 0) {
            moved = front;
            front = null;
        } else {
            Node<E> end = front;
            for (long i = 1; i < keep; i++) {
                end = end.next;
            }
            moved = end.next;
            end.next = null;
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
