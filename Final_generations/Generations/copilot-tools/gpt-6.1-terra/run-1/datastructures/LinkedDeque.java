/**
 * An unbounded, thread-safe deque. Null elements are not permitted.
 * Poll and peek operations return null when the deque is empty.
 *
 * Opposite ends normally use different locks. When an end is empty,
 * its operations may take both locks and rebalance the two halves.
 * Rebalancing takes linear time; other end operations take constant time.
 */
@LinkedDeque.ThreadSafe
public final class LinkedDeque<E> {
    @interface ThreadSafe {}

    private static final class Lock {
    }

    private static final class Node<E> {
        final E value;
        Node<E> next;

        Node(E value, Node<E> next) {
            this.value = value;
            this.next = next;
        }
    }

    private final Lock leftLock = new Lock();
    private final Lock rightLock = new Lock();
    private Node<E> left;
    private Node<E> right;
    private long leftSize;
    private long rightSize;

    public void addFirst(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        synchronized (leftLock) {
            left = new Node<E>(value, left);
            leftSize++;
        }
    }

    public void addLast(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        synchronized (rightLock) {
            right = new Node<E>(value, right);
            rightSize++;
        }
    }

    public E pollFirst() {
        synchronized (leftLock) {
            if (left != null) {
                return removeLeft();
            }
        }
        synchronized (leftLock) {
            synchronized (rightLock) {
                if (left == null) {
                    if (right == null) {
                        return null;
                    }
                    moveRightToLeft();
                }
                return removeLeft();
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
                    if (left == null) {
                        return null;
                    }
                    moveLeftToRight();
                }
                return removeRight();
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
                    if (right == null) {
                        return null;
                    }
                    moveRightToLeft();
                }
                return left.value;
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
                    if (left == null) {
                        return null;
                    }
                    moveLeftToRight();
                }
                return right.value;
            }
        }
    }

    /** Returns the exact size at one instant during the call. */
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

    /** Returns a front-to-back snapshot, or throws if it cannot fit in an array. */
    public Object[] toArray() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                long size = leftSize + rightSize;
                if (size > 2147483647L) {
                    throw new IllegalStateException("deque is too large for an array");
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

    // The corresponding end lock must be held.
    private E removeLeft() {
        E value = left.value;
        left = left.next;
        leftSize--;
        return value;
    }

    private E removeRight() {
        E value = right.value;
        right = right.next;
        rightSize--;
        return value;
    }

    // Both locks must be held, and the destination must be empty.
    private void moveRightToLeft() {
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
        leftSize = rightSize - keep;
        rightSize = keep;
        while (moved != null) {
            Node<E> next = moved.next;
            moved.next = left;
            left = moved;
            moved = next;
        }
    }

    private void moveLeftToRight() {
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
        rightSize = leftSize - keep;
        leftSize = keep;
        while (moved != null) {
            Node<E> next = moved.next;
            moved.next = right;
            right = moved;
            moved = next;
        }
    }
}
