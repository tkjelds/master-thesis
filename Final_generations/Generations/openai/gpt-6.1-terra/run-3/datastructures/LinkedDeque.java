@LinkedDeque.ThreadSafe
public class LinkedDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T item;
        volatile Node<T> prev;
        volatile Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    private final Object leftLock = new Object();
    private final Object rightLock = new Object();
    private final Node<E> head = new Node<E>(null);
    private final Node<E> tail = new Node<E>(null);

    // Each counter is accessed only while holding its corresponding end lock.
    private long leftChanges;
    private long rightChanges;

    public LinkedDeque() {
        head.next = tail;
        tail.prev = head;
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException("null elements are not supported");
        }
    }

    private void linkFirst(E item) {
        Node<E> first = head.next;
        Node<E> node = new Node<E>(item);
        node.prev = head;
        node.next = first;
        first.prev = node;
        head.next = node;
        leftChanges++;
    }

    private void linkLast(E item) {
        Node<E> last = tail.prev;
        Node<E> node = new Node<E>(item);
        node.next = tail;
        node.prev = last;
        last.next = node;
        tail.prev = node;
        rightChanges++;
    }

    private E unlinkFirst() {
        Node<E> first = head.next;
        Node<E> next = first.next;
        head.next = next;
        next.prev = head;
        leftChanges--;
        return first.item;
    }

    private E unlinkLast() {
        Node<E> last = tail.prev;
        Node<E> prev = last.prev;
        tail.prev = prev;
        prev.next = tail;
        rightChanges--;
        return last.item;
    }

    public void addFirst(E item) {
        requireItem(item);
        synchronized (leftLock) {
            if (head.next == tail) {
                synchronized (rightLock) {
                    linkFirst(item);
                }
            } else {
                linkFirst(item);
            }
        }
    }

    public void addLast(E item) {
        requireItem(item);
        synchronized (rightLock) {
            if (tail.prev != head) {
                linkLast(item);
                return;
            }
        }

        // Acquire both locks in the same order whenever both are needed.
        synchronized (leftLock) {
            synchronized (rightLock) {
                linkLast(item);
            }
        }
    }

    public boolean offerFirst(E item) {
        addFirst(item);
        return true;
    }

    public boolean offerLast(E item) {
        addLast(item);
        return true;
    }

    public E pollFirst() {
        synchronized (leftLock) {
            Node<E> first = head.next;
            if (first == tail) {
                return null;
            }

            Node<E> second = first.next;
            if (second != tail && second.next != tail) {
                return unlinkFirst();
            }

            // Near the opposite end, exclude concurrent changes at that end.
            synchronized (rightLock) {
                return head.next == tail ? null : unlinkFirst();
            }
        }
    }

    public E pollLast() {
        synchronized (rightLock) {
            Node<E> last = tail.prev;
            if (last == head) {
                return null;
            }

            Node<E> second = last.prev;
            if (second != head && second.prev != head) {
                return unlinkLast();
            }
        }

        synchronized (leftLock) {
            synchronized (rightLock) {
                return tail.prev == head ? null : unlinkLast();
            }
        }
    }

    public E peekFirst() {
        synchronized (leftLock) {
            Node<E> first = head.next;
            return first == tail ? null : first.item;
        }
    }

    public E peekLast() {
        synchronized (rightLock) {
            Node<E> last = tail.prev;
            return last == head ? null : last.item;
        }
    }

    // Removing or inspecting a missing element with these methods throws
    // IllegalStateException; poll and peek return null instead.
    public E removeFirst() {
        E item = pollFirst();
        if (item == null) {
            throw new IllegalStateException("deque is empty");
        }
        return item;
    }

    public E removeLast() {
        E item = pollLast();
        if (item == null) {
            throw new IllegalStateException("deque is empty");
        }
        return item;
    }

    public E getFirst() {
        E item = peekFirst();
        if (item == null) {
            throw new IllegalStateException("deque is empty");
        }
        return item;
    }

    public E getLast() {
        E item = peekLast();
        if (item == null) {
            throw new IllegalStateException("deque is empty");
        }
        return item;
    }

    public boolean add(E item) {
        addLast(item);
        return true;
    }

    public boolean offer(E item) {
        return offerLast(item);
    }

    public E remove() {
        return removeFirst();
    }

    public E poll() {
        return pollFirst();
    }

    public E element() {
        return getFirst();
    }

    public E peek() {
        return peekFirst();
    }

    public void push(E item) {
        addFirst(item);
    }

    public E pop() {
        return removeFirst();
    }

    public int size() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                long count = leftChanges + rightChanges;
                return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
            }
        }
    }

    public boolean isEmpty() {
        synchronized (leftLock) {
            return head.next == tail;
        }
    }

    public void clear() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                head.next = tail;
                tail.prev = head;
                leftChanges = 0;
                rightChanges = 0;
            }
        }
    }

    public Object[] toArray() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                long count = leftChanges + rightChanges;
                if (count > Integer.MAX_VALUE) {
                    throw new OutOfMemoryError("deque is too large for an array");
                }
                Object[] result = new Object[(int) count];
                Node<E> node = head.next;
                for (int i = 0; i < result.length; i++) {
                    result[i] = node.item;
                    node = node.next;
                }
                return result;
            }
        }
    }
}
