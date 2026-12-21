@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}

    /*
     * Null elements are not supported. Polling or peeking at an empty deque
     * returns null; the deque has no fixed capacity.
     *
     * The left stack runs from the first element toward the center. The right
     * stack runs from the last element toward the center. Each stack has its
     * own monitor. Operations that need both monitors acquire left before
     * right.
     */
    private static final class Node<T> {
        final T value;
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Object leftLock = new Object();
    private final Object rightLock = new Object();

    private Node<E> leftHead;
    private Node<E> rightHead;
    private long leftCount;
    private long rightCount;

    public void addFirst(E value) {
        if (value == null) {
            throw new NullPointerException("null elements are not supported");
        }

        Node<E> node = new Node<E>(value);
        synchronized (leftLock) {
            node.next = leftHead;
            leftHead = node;
            leftCount++;
        }
    }

    public void addLast(E value) {
        if (value == null) {
            throw new NullPointerException("null elements are not supported");
        }

        Node<E> node = new Node<E>(value);
        synchronized (rightLock) {
            node.next = rightHead;
            rightHead = node;
            rightCount++;
        }
    }

    public E pollFirst() {
        synchronized (leftLock) {
            if (leftHead != null) {
                return unlinkFirst();
            }
        }

        synchronized (leftLock) {
            synchronized (rightLock) {
                if (leftHead == null) {
                    if (rightHead == null) {
                        return null;
                    }
                    moveRightToLeft();
                }
                return unlinkFirst();
            }
        }
    }

    public E pollLast() {
        synchronized (rightLock) {
            if (rightHead != null) {
                return unlinkLast();
            }
        }

        synchronized (leftLock) {
            synchronized (rightLock) {
                if (rightHead == null) {
                    if (leftHead == null) {
                        return null;
                    }
                    moveLeftToRight();
                }
                return unlinkLast();
            }
        }
    }

    public E peekFirst() {
        synchronized (leftLock) {
            if (leftHead != null) {
                return leftHead.value;
            }
        }

        synchronized (leftLock) {
            synchronized (rightLock) {
                if (leftHead == null) {
                    if (rightHead == null) {
                        return null;
                    }
                    moveRightToLeft();
                }
                return leftHead.value;
            }
        }
    }

    public E peekLast() {
        synchronized (rightLock) {
            if (rightHead != null) {
                return rightHead.value;
            }
        }

        synchronized (leftLock) {
            synchronized (rightLock) {
                if (rightHead == null) {
                    if (leftHead == null) {
                        return null;
                    }
                    moveLeftToRight();
                }
                return rightHead.value;
            }
        }
    }

    public long size() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                return leftCount + rightCount;
            }
        }
    }

    public boolean isEmpty() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                return leftHead == null && rightHead == null;
            }
        }
    }

    public void clear() {
        synchronized (leftLock) {
            synchronized (rightLock) {
                leftHead = null;
                rightHead = null;
                leftCount = 0;
                rightCount = 0;
            }
        }
    }

    // Caller holds leftLock and leftHead is non-null.
    private E unlinkFirst() {
        Node<E> node = leftHead;
        leftHead = node.next;
        leftCount--;
        return node.value;
    }

    // Caller holds rightLock and rightHead is non-null.
    private E unlinkLast() {
        Node<E> node = rightHead;
        rightHead = node.next;
        rightCount--;
        return node.value;
    }

    /*
     * Rebalancing requires both locks and an empty destination stack. Keep
     * half the source elements at their original end and reverse the rest
     * into the destination. A rebalance takes linear time; ordinary end
     * operations are constant time and end operations are amortized constant
     * time.
     */
    private void moveRightToLeft() {
        long keep = rightCount / 2;
        Node<E> moving;

        if (keep == 0) {
            moving = rightHead;
            rightHead = null;
        } else {
            Node<E> lastKept = rightHead;
            for (long i = 1; i < keep; i++) {
                lastKept = lastKept.next;
            }
            moving = lastKept.next;
            lastKept.next = null;
        }

        leftHead = reverse(moving);
        leftCount = rightCount - keep;
        rightCount = keep;
    }

    private void moveLeftToRight() {
        long keep = leftCount / 2;
        Node<E> moving;

        if (keep == 0) {
            moving = leftHead;
            leftHead = null;
        } else {
            Node<E> lastKept = leftHead;
            for (long i = 1; i < keep; i++) {
                lastKept = lastKept.next;
            }
            moving = lastKept.next;
            lastKept.next = null;
        }

        rightHead = reverse(moving);
        rightCount = leftCount - keep;
        leftCount = keep;
    }

    private Node<E> reverse(Node<E> head) {
        Node<E> result = null;
        while (head != null) {
            Node<E> next = head.next;
            head.next = result;
            result = head;
            head = next;
        }
        return result;
    }
}
