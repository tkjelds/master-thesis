@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E item;
        volatile Node<E> prev;
        volatile Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private volatile Node<E> head;
    private volatile Node<E> tail;

    // Null elements are not permitted. This deque is unbounded.
    public void addFirst(E item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Node<E> node = new Node<E>(item);
        synchronized (headLock) {
            if (head == null) {
                synchronized (tailLock) {
                    head = node;
                    tail = node;
                }
            } else {
                node.next = head;
                head.prev = node;
                head = node;
            }
        }
    }

    public void addLast(E item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Node<E> node = new Node<E>(item);
        synchronized (tailLock) {
            if (tail != null) {
                linkLast(node);
                return;
            }
        }
        synchronized (headLock) {
            synchronized (tailLock) {
                linkLast(node);
            }
        }
    }

    private void linkLast(Node<E> node) {
        Node<E> last = tail;
        if (last == null) {
            head = node;
            tail = node;
        } else {
            node.prev = last;
            last.next = node;
            tail = node;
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

    // Polling an empty deque returns null.
    public E pollFirst() {
        synchronized (headLock) {
            Node<E> first = head;
            if (first == null) {
                return null;
            }
            Node<E> next = first.next;
            // Small deques require both locks to coordinate opposite removals.
            if (next == null || next.next == null) {
                synchronized (tailLock) {
                    return unlinkFirst();
                }
            }
            return unlinkFirst();
        }
    }

    public E pollLast() {
        synchronized (tailLock) {
            Node<E> last = tail;
            if (last == null) {
                return null;
            }
            Node<E> prev = last.prev;
            if (prev != null && prev.prev != null) {
                return unlinkLast();
            }
        }
        // Acquire both locks in the same order used by all other operations.
        synchronized (headLock) {
            synchronized (tailLock) {
                if (tail == null) {
                    return null;
                }
                return unlinkLast();
            }
        }
    }

    private E unlinkFirst() {
        Node<E> first = head;
        Node<E> next = first.next;
        if (next == null) {
            head = null;
            tail = null;
        } else {
            next.prev = null;
            head = next;
        }
        return first.item;
    }

    private E unlinkLast() {
        Node<E> last = tail;
        Node<E> prev = last.prev;
        if (prev == null) {
            head = null;
            tail = null;
        } else {
            prev.next = null;
            tail = prev;
        }
        return last.item;
    }

    public E peekFirst() {
        synchronized (headLock) {
            return head == null ? null : head.item;
        }
    }

    public E peekLast() {
        synchronized (tailLock) {
            return tail == null ? null : tail.item;
        }
    }

    // The throwing variants report an empty deque with IllegalStateException.
    public E removeFirst() {
        E item = pollFirst();
        if (item == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return item;
    }

    public E removeLast() {
        E item = pollLast();
        if (item == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return item;
    }

    public E getFirst() {
        E item = peekFirst();
        if (item == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return item;
    }

    public E getLast() {
        E item = peekLast();
        if (item == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return item;
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head == null;
        }
    }

    // Returns a consistent count, saturated at Integer.MAX_VALUE.
    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                for (Node<E> node = head; node != null; node = node.next) {
                    if (count == Integer.MAX_VALUE) {
                        return count;
                    }
                    count++;
                }
                return count;
            }
        }
    }

    public void clear() {
        synchronized (headLock) {
            synchronized (tailLock) {
                head = null;
                tail = null;
            }
        }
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
}
