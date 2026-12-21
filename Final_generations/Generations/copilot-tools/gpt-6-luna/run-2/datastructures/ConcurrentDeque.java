@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E item;
        Node<E> previous;
        Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private final Object firstLock = new Object();
    private final Object lastLock = new Object();
    private final Object stateLock = new Object();

    private Node<E> first;
    private Node<E> last;
    private int size;

    public void addFirst(E item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        synchronized (firstLock) {
            synchronized (stateLock) {
                Node<E> node = new Node<E>(item);
                if (size == 0) {
                    first = node;
                    last = node;
                } else {
                    node.next = first;
                    first.previous = node;
                    first = node;
                }
                size++;
            }
        }
    }

    public void addLast(E item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        synchronized (lastLock) {
            synchronized (stateLock) {
                Node<E> node = new Node<E>(item);
                if (size == 0) {
                    first = node;
                    last = node;
                } else {
                    node.previous = last;
                    last.next = node;
                    last = node;
                }
                size++;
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

    public E removeFirst() {
        synchronized (firstLock) {
            synchronized (stateLock) {
                if (size == 0) {
                    throw new java.util.NoSuchElementException();
                }
                Node<E> node = first;
                first = node.next;
                if (first == null) {
                    last = null;
                } else {
                    first.previous = null;
                }
                size--;
                return node.item;
            }
        }
    }

    public E removeLast() {
        synchronized (lastLock) {
            synchronized (stateLock) {
                if (size == 0) {
                    throw new java.util.NoSuchElementException();
                }
                Node<E> node = last;
                last = node.previous;
                if (last == null) {
                    first = null;
                } else {
                    last.next = null;
                }
                size--;
                return node.item;
            }
        }
    }

    public E pollFirst() {
        synchronized (firstLock) {
            synchronized (stateLock) {
                if (size == 0) {
                    return null;
                }
                Node<E> node = first;
                first = node.next;
                if (first == null) {
                    last = null;
                } else {
                    first.previous = null;
                }
                size--;
                return node.item;
            }
        }
    }

    public E pollLast() {
        synchronized (lastLock) {
            synchronized (stateLock) {
                if (size == 0) {
                    return null;
                }
                Node<E> node = last;
                last = node.previous;
                if (last == null) {
                    first = null;
                } else {
                    last.next = null;
                }
                size--;
                return node.item;
            }
        }
    }

    public E getFirst() {
        synchronized (firstLock) {
            synchronized (stateLock) {
                if (size == 0) {
                    throw new java.util.NoSuchElementException();
                }
                return first.item;
            }
        }
    }

    public E getLast() {
        synchronized (lastLock) {
            synchronized (stateLock) {
                if (size == 0) {
                    throw new java.util.NoSuchElementException();
                }
                return last.item;
            }
        }
    }

    public E peekFirst() {
        synchronized (firstLock) {
            synchronized (stateLock) {
                return size == 0 ? null : first.item;
            }
        }
    }

    public E peekLast() {
        synchronized (lastLock) {
            synchronized (stateLock) {
                return size == 0 ? null : last.item;
            }
        }
    }

    public int size() {
        synchronized (stateLock) {
            return size;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                synchronized (stateLock) {
                    first = null;
                    last = null;
                    size = 0;
                }
            }
        }
    }
}
