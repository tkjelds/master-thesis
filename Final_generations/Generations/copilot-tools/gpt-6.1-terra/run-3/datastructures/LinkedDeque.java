@LinkedDeque.ThreadSafe
public final class LinkedDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E value;
        Node<E> next;

        Node(E value) {
            this.value = value;
        }
    }

    private final Object leftLock = new Object();
    private final Object rightLock = new Object();

    // Each stack runs from its end of the deque toward the middle.
    private Node<E> left;
    private Node<E> right;
    private long leftSize;
    private long rightSize;

    // The deque is unbounded; null elements are not permitted.
    public void addFirst(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        synchronized (leftLock) {
            Node<E> node = new Node<E>(value);
            node.next = left;
            left = node;
            leftSize++;
        }
    }

    public void addLast(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        synchronized (rightLock) {
            Node<E> node = new Node<E>(value);
            node.next = right;
            right = node;
            rightSize++;
        }
    }

    // Poll and peek operations return null immediately when empty.
    public E pollFirst() {
        synchronized (leftLock) {
            if (left != null) {
                return removeLeft();
            }
        }
        synchronized (leftLock) {
            synchronized (rightLock) {
                if (left == null) {
                    moveToLeft();
                }
                return left == null ? null : removeLeft();
            }
        }
    }

    public E pollLast() {
        synchronized (rightLock) {
            if (right != null) {
                return removeRight();
            }
        }
        synchronized (leftLock) {
            synchronized (rightLock) {
                if (right == null) {
                    moveToRight();
                }
                return right == null ? null : removeRight();
            }
        }
    }

    public E peekFirst() {
        synchronized (leftLock) {
            if (left != null) {
                return left.value;
            }
        }
        synchronized (leftLock) {
            synchronized (rightLock) {
                if (left == null) {
                    moveToLeft();
                }
                return left == null ? null : left.value;
            }
        }
    }

    public E peekLast() {
        synchronized (rightLock) {
            if (right != null) {
                return right.value;
            }
        }
        synchronized (leftLock) {
            synchronized (rightLock) {
                if (right == null) {
                    moveToRight();
                }
                return right == null ? null : right.value;
            }
        }
    }

    public long size() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                return leftSize + rightSize;
            }
        }
    }

    public boolean isEmpty() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                return left == null && right == null;
            }
        }
    }

    public void clear() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                left = null;
                right = null;
                leftSize = 0;
                rightSize = 0;
            }
        }
    }

    // Returns a consistent snapshot in first-to-last order.
    public Object[] toArray() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                long size = leftSize + rightSize;
                if (size > Integer.MAX_VALUE) {
                    throw new IllegalStateException("Deque is too large for an array");
                }
                Object[] result = new Object[(int) size];
                int index = 0;
                for (Node<E> node = left; node != null; node = node.next) {
                    result[index++] = node.value;
                }
                index = result.length;
                for (Node<E> node = right; node != null; node = node.next) {
                    result[--index] = node.value;
                }
                return result;
            }
        }
    }

    private E removeLeft() {
        Node<E> node = left;
        left = node.next;
        leftSize--;
        return node.value;
    }

    private E removeRight() {
        Node<E> node = right;
        right = node.next;
        rightSize--;
        return node.value;
    }

    // Transfer half of the opposite stack while holding both locks.
    private void moveToLeft() {
        if (right == null) {
            return;
        }
        long keep = rightSize / 2;
        Node<E> moved;
        if (keep == 0) {
            moved = right;
            right = null;
        } else {
            Node<E> lastKept = right;
            for (long i = 1; i < keep; i++) {
                lastKept = lastKept.next;
            }
            moved = lastKept.next;
            lastKept.next = null;
        }
        left = reverse(moved);
        leftSize = rightSize - keep;
        rightSize = keep;
    }

    private void moveToRight() {
        if (left == null) {
            return;
        }
        long keep = leftSize / 2;
        Node<E> moved;
        if (keep == 0) {
            moved = left;
            left = null;
        } else {
            Node<E> lastKept = left;
            for (long i = 1; i < keep; i++) {
                lastKept = lastKept.next;
            }
            moved = lastKept.next;
            lastKept.next = null;
        }
        right = reverse(moved);
        rightSize = leftSize - keep;
        leftSize = keep;
    }

    private Node<E> reverse(Node<E> node) {
        Node<E> previous = null;
        while (node != null) {
            Node<E> next = node.next;
            node.next = previous;
            previous = node;
            node = next;
        }
        return previous;
    }
}
