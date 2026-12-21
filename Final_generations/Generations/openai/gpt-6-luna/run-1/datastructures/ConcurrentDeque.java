@ConcurrentDeque.ThreadSafe
public class ConcurrentDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T item;
        Node<T> next;

        Node(T item, Node<T> next) {
            this.item = item;
            this.next = next;
        }
    }

    /*
     * The deque is represented as two stacks:
     * - frontStack is ordered from the first element toward the middle.
     * - backStack is ordered from the last element toward the middle.
     *
     * Ordinary operations on opposite ends use different locks. Operations
     * that need to move elements between the stacks acquire both locks, always
     * in front-then-back order.
     */
    private final Object frontLock = new Object();
    private final Object backLock = new Object();

    private Node<E> frontStack;
    private Node<E> backStack;

    public ConcurrentDeque() {
    }

    /**
     * Adds an element at the front. Null elements are not permitted.
     */
    public void addFirst(E element) {
        requireNonNull(element);
        synchronized (frontLock) {
            frontStack = new Node<E>(element, frontStack);
        }
    }

    /**
     * Adds an element at the back. Null elements are not permitted.
     */
    public void addLast(E element) {
        requireNonNull(element);
        synchronized (backLock) {
            backStack = new Node<E>(element, backStack);
        }
    }

    /**
     * Adds an element at the front. This unbounded deque always has room.
     */
    public boolean offerFirst(E element) {
        addFirst(element);
        return true;
    }

    /**
     * Adds an element at the back. This unbounded deque always has room.
     */
    public boolean offerLast(E element) {
        addLast(element);
        return true;
    }

    /**
     * Removes and returns the first element, or returns null if empty.
     */
    public E pollFirst() {
        synchronized (frontLock) {
            if (frontStack != null) {
                E result = frontStack.item;
                frontStack = frontStack.next;
                return result;
            }
        }

        synchronized (frontLock) {
            synchronized (backLock) {
                if (frontStack == null) {
                    moveBackToFront();
                }
                if (frontStack == null) {
                    return null;
                }
                E result = frontStack.item;
                frontStack = frontStack.next;
                return result;
            }
        }
    }

    /**
     * Removes and returns the last element, or returns null if empty.
     */
    public E pollLast() {
        synchronized (backLock) {
            if (backStack != null) {
                E result = backStack.item;
                backStack = backStack.next;
                return result;
            }
        }

        synchronized (frontLock) {
            synchronized (backLock) {
                if (backStack == null) {
                    moveFrontToBack();
                }
                if (backStack == null) {
                    return null;
                }
                E result = backStack.item;
                backStack = backStack.next;
                return result;
            }
        }
    }

    /**
     * Removes and returns the first element.
     *
     * @throws IllegalStateException if the deque is empty
     */
    public E removeFirst() {
        E result = pollFirst();
        if (result == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return result;
    }

    /**
     * Removes and returns the last element.
     *
     * @throws IllegalStateException if the deque is empty
     */
    public E removeLast() {
        E result = pollLast();
        if (result == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return result;
    }

    /**
     * Returns the first element without removing it, or null if empty.
     */
    public E peekFirst() {
        synchronized (frontLock) {
            if (frontStack != null) {
                return frontStack.item;
            }
        }

        synchronized (frontLock) {
            synchronized (backLock) {
                if (frontStack == null) {
                    moveBackToFront();
                }
                return frontStack == null ? null : frontStack.item;
            }
        }
    }

    /**
     * Returns the last element without removing it, or null if empty.
     */
    public E peekLast() {
        synchronized (backLock) {
            if (backStack != null) {
                return backStack.item;
            }
        }

        synchronized (frontLock) {
            synchronized (backLock) {
                if (backStack == null) {
                    moveFrontToBack();
                }
                return backStack == null ? null : backStack.item;
            }
        }
    }

    /**
     * Returns the first element without removing it.
     *
     * @throws IllegalStateException if the deque is empty
     */
    public E getFirst() {
        E result = peekFirst();
        if (result == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return result;
    }

    /**
     * Returns the last element without removing it.
     *
     * @throws IllegalStateException if the deque is empty
     */
    public E getLast() {
        E result = peekLast();
        if (result == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return result;
    }

    /**
     * Returns the number of elements in a consistent snapshot.
     */
    public int size() {
        synchronized (frontLock) {
            synchronized (backLock) {
                int count = 0;
                for (Node<E> node = frontStack; node != null; node = node.next) {
                    count++;
                }
                for (Node<E> node = backStack; node != null; node = node.next) {
                    count++;
                }
                return count;
            }
        }
    }

    /**
     * Returns whether the deque is empty in a consistent snapshot.
     */
    public boolean isEmpty() {
        synchronized (frontLock) {
            synchronized (backLock) {
                return frontStack == null && backStack == null;
            }
        }
    }

    /**
     * Removes all elements.
     */
    public void clear() {
        synchronized (frontLock) {
            synchronized (backLock) {
                frontStack = null;
                backStack = null;
            }
        }
    }

    /*
     * These transfer methods are called only while holding both locks.
     * Reversing the source stack preserves the deque's logical order.
     */
    private void moveBackToFront() {
        while (backStack != null) {
            Node<E> node = backStack;
            backStack = node.next;
            node.next = frontStack;
            frontStack = node;
        }
    }

    private void moveFrontToBack() {
        while (frontStack != null) {
            Node<E> node = frontStack;
            frontStack = node.next;
            node.next = backStack;
            backStack = node;
        }
    }

    private void requireNonNull(E element) {
        if (element == null) {
            throw new IllegalArgumentException("Null elements are not permitted");
        }
    }
}
