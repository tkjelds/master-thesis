@LinkedDeque.ThreadSafe
public final class LinkedDeque<E> {
    @interface ThreadSafe {}

    /*
     * The deque is unbounded and does not accept null elements.
     * Poll and peek operations return null when empty; remove and get
     * operations throw IllegalStateException when empty.
     *
     * The logical order is the left chain followed by the right chain.
     * Ordinary operations at opposite ends can proceed independently.
     * Operations needing both chains always acquire leftLock first.
     */
    private final Object leftLock = new Object();
    private final Object rightLock = new Object();

    private final class Node {
        final E value;
        Node prev;
        Node next;

        Node(E value) {
            this.value = value;
        }
    }

    private final class Chain {
        Node first;
        Node last;
        long count;

        void addFirst(E value) {
            Node node = new Node(value);
            node.next = first;
            if (first == null) {
                last = node;
            } else {
                first.prev = node;
            }
            first = node;
            count++;
        }

        void addLast(E value) {
            Node node = new Node(value);
            node.prev = last;
            if (last == null) {
                first = node;
            } else {
                last.next = node;
            }
            last = node;
            count++;
        }

        E unlink(Node node) {
            Node before = node.prev;
            Node after = node.next;

            if (before == null) {
                first = after;
            } else {
                before.next = after;
            }
            if (after == null) {
                last = before;
            } else {
                after.prev = before;
            }

            node.prev = null;
            node.next = null;
            count--;
            return node.value;
        }

        void clear() {
            first = null;
            last = null;
            count = 0;
        }
    }

    private final Chain left = new Chain();
    private final Chain right = new Chain();

    private void requireElement(E value) {
        if (value == null) {
            throw new NullPointerException("null elements are not supported");
        }
    }

    public void addFirst(E value) {
        requireElement(value);
        synchronized (leftLock) {
            left.addFirst(value);
        }
    }

    public void addLast(E value) {
        requireElement(value);
        synchronized (rightLock) {
            right.addLast(value);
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

    /*
     * Move all but the last right-chain node to an empty left chain.
     * Both locks must be held, and right.count must be greater than one.
     */
    private void moveRightToLeft() {
        Node remaining = right.last;
        Node newLeftLast = remaining.prev;

        left.first = right.first;
        left.last = newLeftLast;
        left.count = right.count - 1;
        newLeftLast.next = null;

        remaining.prev = null;
        right.first = remaining;
        right.count = 1;
    }

    /*
     * Move all but the first left-chain node to an empty right chain.
     * Both locks must be held, and left.count must be greater than one.
     */
    private void moveLeftToRight() {
        Node remaining = left.first;
        Node newRightFirst = remaining.next;

        right.first = newRightFirst;
        right.last = left.last;
        right.count = left.count - 1;
        newRightFirst.prev = null;

        remaining.next = null;
        left.last = remaining;
        left.count = 1;
    }

    public E pollFirst() {
        synchronized (leftLock) {
            if (left.first != null) {
                return left.unlink(left.first);
            }
        }

        synchronized (leftLock) {
            synchronized (rightLock) {
                if (left.first != null) {
                    return left.unlink(left.first);
                }
                if (right.first == null) {
                    return null;
                }
                if (right.count > 1) {
                    moveRightToLeft();
                    return left.unlink(left.first);
                }
                return right.unlink(right.first);
            }
        }
    }

    public E pollLast() {
        synchronized (rightLock) {
            if (right.last != null) {
                return right.unlink(right.last);
            }
        }

        synchronized (leftLock) {
            synchronized (rightLock) {
                if (right.last != null) {
                    return right.unlink(right.last);
                }
                if (left.last == null) {
                    return null;
                }
                if (left.count > 1) {
                    moveLeftToRight();
                    return right.unlink(right.last);
                }
                return left.unlink(left.last);
            }
        }
    }

    public E peekFirst() {
        synchronized (leftLock) {
            if (left.first != null) {
                return left.first.value;
            }
        }

        synchronized (leftLock) {
            synchronized (rightLock) {
                if (left.first != null) {
                    return left.first.value;
                }
                return right.first == null ? null : right.first.value;
            }
        }
    }

    public E peekLast() {
        synchronized (rightLock) {
            if (right.last != null) {
                return right.last.value;
            }
        }

        synchronized (leftLock) {
            synchronized (rightLock) {
                if (right.last != null) {
                    return right.last.value;
                }
                return left.last == null ? null : left.last.value;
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

    public boolean removeFirstOccurrence(Object value) {
        if (value == null) {
            return false;
        }
        synchronized (leftLock) {
            synchronized (rightLock) {
                for (Node node = left.first; node != null; node = node.next) {
                    if (value.equals(node.value)) {
                        left.unlink(node);
                        return true;
                    }
                }
                for (Node node = right.first; node != null; node = node.next) {
                    if (value.equals(node.value)) {
                        right.unlink(node);
                        return true;
                    }
                }
                return false;
            }
        }
    }

    public boolean removeLastOccurrence(Object value) {
        if (value == null) {
            return false;
        }
        synchronized (leftLock) {
            synchronized (rightLock) {
                for (Node node = right.last; node != null; node = node.prev) {
                    if (value.equals(node.value)) {
                        right.unlink(node);
                        return true;
                    }
                }
                for (Node node = left.last; node != null; node = node.prev) {
                    if (value.equals(node.value)) {
                        left.unlink(node);
                        return true;
                    }
                }
                return false;
            }
        }
    }

    public boolean contains(Object value) {
        if (value == null) {
            return false;
        }
        synchronized (leftLock) {
            synchronized (rightLock) {
                for (Node node = left.first; node != null; node = node.next) {
                    if (value.equals(node.value)) {
                        return true;
                    }
                }
                for (Node node = right.first; node != null; node = node.next) {
                    if (value.equals(node.value)) {
                        return true;
                    }
                }
                return false;
            }
        }
    }

    public boolean remove(Object value) {
        return removeFirstOccurrence(value);
    }

    public int size() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                long total = left.count + right.count;
                return total >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
            }
        }
    }

    public boolean isEmpty() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                return left.first == null && right.first == null;
            }
        }
    }

    public void clear() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                left.clear();
                right.clear();
            }
        }
    }

    /* Returns a point-in-time snapshot in deque order. */
    public Object[] toArray() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                long total = left.count + right.count;
                if (total > Integer.MAX_VALUE) {
                    throw new OutOfMemoryError("deque is too large for an array");
                }
                Object[] result = new Object[(int) total];
                int index = 0;
                for (Node node = left.first; node != null; node = node.next) {
                    result[index++] = node.value;
                }
                for (Node node = right.first; node != null; node = node.next) {
                    result[index++] = node.value;
                }
                return result;
            }
        }
    }

    public boolean add(E value) {
        addLast(value);
        return true;
    }

    public boolean offer(E value) {
        return offerLast(value);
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

    public void push(E value) {
        addFirst(value);
    }

    public E pop() {
        return removeFirst();
    }
}
