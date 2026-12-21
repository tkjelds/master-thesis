@LinkedDeque.ThreadSafe
public final class LinkedDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        T value;
        Node<T> next;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    /*
     * The deque is represented by two stacks. The left stack's top is the
     * front; the right stack's top is the back. When one side is empty, nodes
     * can be reversed from the other side while holding both end locks.
     */
    private final Object leftLock = new Object();
    private final Object rightLock = new Object();
    private final Object countLock = new Object();

    private Node<E> leftTop;
    private Node<E> rightTop;
    private long count;

    public LinkedDeque() {
    }

    public boolean offerFirst(E value) {
        requireNonNull(value);
        Node<E> node = new Node<E>(value, null);

        synchronized (leftLock) {
            node.next = leftTop;
            leftTop = node;
            synchronized (countLock) {
                count++;
            }
        }
        return true;
    }

    public boolean offerLast(E value) {
        requireNonNull(value);
        Node<E> node = new Node<E>(value, null);

        synchronized (rightLock) {
            node.next = rightTop;
            rightTop = node;
            synchronized (countLock) {
                count++;
            }
        }
        return true;
    }

    public void addFirst(E value) {
        offerFirst(value);
    }

    public void addLast(E value) {
        offerLast(value);
    }

    public E pollFirst() {
        for (;;) {
            synchronized (leftLock) {
                if (leftTop != null) {
                    Node<E> node = leftTop;
                    leftTop = node.next;
                    node.next = null;
                    E value = node.value;
                    node.value = null;
                    synchronized (countLock) {
                        count--;
                    }
                    return value;
                }
            }

            if (!moveRightToLeft()) {
                return null;
            }
        }
    }

    public E pollLast() {
        for (;;) {
            synchronized (rightLock) {
                if (rightTop != null) {
                    Node<E> node = rightTop;
                    rightTop = node.next;
                    node.next = null;
                    E value = node.value;
                    node.value = null;
                    synchronized (countLock) {
                        count--;
                    }
                    return value;
                }
            }

            if (!moveLeftToRight()) {
                return null;
            }
        }
    }

    public E removeFirst() {
        E value = pollFirst();
        if (value == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return value;
    }

    public E removeLast() {
        E value = pollLast();
        if (value == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return value;
    }

    public E peekFirst() {
        for (;;) {
            synchronized (leftLock) {
                if (leftTop != null) {
                    return leftTop.value;
                }
            }

            if (!moveRightToLeft()) {
                return null;
            }
        }
    }

    public E peekLast() {
        for (;;) {
            synchronized (rightLock) {
                if (rightTop != null) {
                    return rightTop.value;
                }
            }

            if (!moveLeftToRight()) {
                return null;
            }
        }
    }

    public int size() {
        synchronized (countLock) {
            return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
        }
    }

    public long longSize() {
        synchronized (countLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        synchronized (countLock) {
            return count == 0;
        }
    }

    public void clear() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                clearChain(leftTop);
                clearChain(rightTop);
                leftTop = null;
                rightTop = null;
                synchronized (countLock) {
                    count = 0;
                }
            }
        }
    }

    private boolean moveRightToLeft() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                if (leftTop != null) {
                    return true;
                }
                if (rightTop == null) {
                    return false;
                }

                Node<E> current = rightTop;
                Node<E> reversed = null;
                while (current != null) {
                    Node<E> next = current.next;
                    current.next = reversed;
                    reversed = current;
                    current = next;
                }
                leftTop = reversed;
                rightTop = null;
                return true;
            }
        }
    }

    private boolean moveLeftToRight() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                if (rightTop != null) {
                    return true;
                }
                if (leftTop == null) {
                    return false;
                }

                Node<E> current = leftTop;
                Node<E> reversed = null;
                while (current != null) {
                    Node<E> next = current.next;
                    current.next = reversed;
                    reversed = current;
                    current = next;
                }
                rightTop = reversed;
                leftTop = null;
                return true;
            }
        }
    }

    private void clearChain(Node<E> node) {
        while (node != null) {
            Node<E> next = node.next;
            node.value = null;
            node.next = null;
            node = next;
        }
    }

    private void requireNonNull(E value) {
        if (value == null) {
            throw new IllegalArgumentException("Null elements are not supported");
        }
    }
}
