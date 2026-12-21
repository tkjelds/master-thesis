/**
 * An unbounded, nonblocking deque. Null elements are not permitted.
 * Poll and peek operations return null when the deque is empty.
 *
 * Operations at opposite ends normally use separate locks. When one half
 * becomes empty, removal may rebalance elements while holding both locks.
 */
@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        T value;
        Node<T> previous;
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Object frontLock = new Object();
    private final Object backLock = new Object();

    // The logical order is the front half followed by the back half.
    private Node<E> frontFirst;
    private Node<E> frontLast;
    private long frontCount;

    private Node<E> backFirst;
    private Node<E> backLast;
    private long backCount;

    public void addFirst(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        Node<E> node = new Node<E>(value);
        synchronized (frontLock) {
            node.next = frontFirst;
            if (frontFirst == null) {
                frontLast = node;
            } else {
                frontFirst.previous = node;
            }
            frontFirst = node;
            frontCount++;
        }
    }

    public void addLast(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        Node<E> node = new Node<E>(value);
        synchronized (backLock) {
            node.previous = backLast;
            if (backLast == null) {
                backFirst = node;
            } else {
                backLast.next = node;
            }
            backLast = node;
            backCount++;
        }
    }

    public boolean offerFirst(E value) {
        addFirst(value);
        return true;
    }

    public boolean offerLast(E value) {
        addLast(value);
        return true;
    }

    public E pollFirst() {
        synchronized (frontLock) {
            if (frontFirst != null) {
                return removeFrontFirst();
            }
        }

        // Whenever both locks are needed, acquire frontLock first.
        synchronized (frontLock) {
            synchronized (backLock) {
                if (frontFirst == null && backFirst != null) {
                    moveBackPrefixToFront();
                }
                return frontFirst == null ? null : removeFrontFirst();
            }
        }
    }

    public E pollLast() {
        synchronized (backLock) {
            if (backLast != null) {
                return removeBackLast();
            }
        }

        synchronized (frontLock) {
            synchronized (backLock) {
                if (backLast == null && frontLast != null) {
                    moveFrontSuffixToBack();
                }
                return backLast == null ? null : removeBackLast();
            }
        }
    }

    public E peekFirst() {
        synchronized (frontLock) {
            if (frontFirst != null) {
                return frontFirst.value;
            }
        }

        synchronized (frontLock) {
            synchronized (backLock) {
                if (frontFirst != null) {
                    return frontFirst.value;
                }
                return backFirst == null ? null : backFirst.value;
            }
        }
    }

    public E peekLast() {
        synchronized (backLock) {
            if (backLast != null) {
                return backLast.value;
            }
        }

        synchronized (frontLock) {
            synchronized (backLock) {
                if (backLast != null) {
                    return backLast.value;
                }
                return frontLast == null ? null : frontLast.value;
            }
        }
    }

    /**
     * Returns the number of elements, capped at 2147483647.
     */
    public int size() {
        synchronized (frontLock) {
            synchronized (backLock) {
                if (frontCount >= 2147483647L
                        || backCount >= 2147483647L
                        || frontCount + backCount >= 2147483647L) {
                    return 2147483647;
                }
                return (int) (frontCount + backCount);
            }
        }
    }

    public boolean isEmpty() {
        synchronized (frontLock) {
            synchronized (backLock) {
                return frontFirst == null && backFirst == null;
            }
        }
    }

    public void clear() {
        synchronized (frontLock) {
            synchronized (backLock) {
                frontFirst = null;
                frontLast = null;
                frontCount = 0;
                backFirst = null;
                backLast = null;
                backCount = 0;
            }
        }
    }

    /**
     * Returns a consistent snapshot in deque order.
     */
    public Object[] toArray() {
        synchronized (frontLock) {
            synchronized (backLock) {
                if (frontCount > 2147483647L - backCount) {
                    throw new OutOfMemoryError("Deque is too large for an array");
                }
                Object[] result = new Object[(int) (frontCount + backCount)];
                int index = 0;
                for (Node<E> node = frontFirst; node != null; node = node.next) {
                    result[index++] = node.value;
                }
                for (Node<E> node = backFirst; node != null; node = node.next) {
                    result[index++] = node.value;
                }
                return result;
            }
        }
    }

    // Caller holds frontLock and frontFirst is non-null.
    private E removeFrontFirst() {
        Node<E> node = frontFirst;
        frontFirst = node.next;
        if (frontFirst == null) {
            frontLast = null;
        } else {
            frontFirst.previous = null;
        }
        frontCount--;
        E value = node.value;
        node.value = null;
        node.next = null;
        return value;
    }

    // Caller holds backLock and backLast is non-null.
    private E removeBackLast() {
        Node<E> node = backLast;
        backLast = node.previous;
        if (backLast == null) {
            backFirst = null;
        } else {
            backLast.next = null;
        }
        backCount--;
        E value = node.value;
        node.value = null;
        node.previous = null;
        return value;
    }

    // Caller holds both locks; the front half is empty and the back is not.
    private void moveBackPrefixToFront() {
        long moved = backCount / 2 + backCount % 2;
        Node<E> last = backFirst;
        for (long i = 1; i < moved; i++) {
            last = last.next;
        }

        frontFirst = backFirst;
        frontLast = last;
        frontCount = moved;

        backFirst = last.next;
        last.next = null;
        if (backFirst == null) {
            backLast = null;
        } else {
            backFirst.previous = null;
        }
        backCount -= moved;
    }

    // Caller holds both locks; the back half is empty and the front is not.
    private void moveFrontSuffixToBack() {
        long moved = frontCount / 2 + frontCount % 2;
        Node<E> first = frontLast;
        for (long i = 1; i < moved; i++) {
            first = first.previous;
        }

        backFirst = first;
        backLast = frontLast;
        backCount = moved;

        frontLast = first.previous;
        first.previous = null;
        if (frontLast == null) {
            frontFirst = null;
        } else {
            frontLast.next = null;
        }
        frontCount -= moved;
    }
}
