@ConcurrentLinkedList.ThreadSafe
public final class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        private E item;
        private Node<E> next;

        private Node(E item, Node<E> next) {
            this.item = item;
            this.next = next;
        }
    }

    private final Node<E> head = new Node<>(null, null);
    private final Object countMonitor = new Object();
    private int count;

    public boolean add(E item) {
        append(head, item);
        return true;
    }

    public void addFirst(E item) {
        insertAt(head, 0, item);
    }

    public void add(int index, E item) {
        if (index < 0) {
            throw new IndexOutOfBoundsException();
        }
        insertAt(head, index, item);
    }

    public E get(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException();
        }
        return getAt(head, index);
    }

    public E set(int index, E item) {
        if (index < 0) {
            throw new IndexOutOfBoundsException();
        }
        return setAt(head, index, item);
    }

    public E remove(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException();
        }
        return removeAt(head, index);
    }

    public boolean remove(Object value) {
        return removeValue(head, value);
    }

    public boolean contains(Object value) {
        return containsValue(head, value);
    }

    public int size() {
        synchronized (countMonitor) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    private void append(Node<E> predecessor, E item) {
        synchronized (predecessor) {
            Node<E> next = predecessor.next;
            if (next == null) {
                synchronized (countMonitor) {
                    predecessor.next = new Node<>(item, null);
                    count++;
                }
            } else {
                append(next, item);
            }
        }
    }

    private void insertAt(Node<E> predecessor, int index, E item) {
        synchronized (predecessor) {
            if (index == 0) {
                synchronized (countMonitor) {
                    predecessor.next = new Node<>(item, predecessor.next);
                    count++;
                }
                return;
            }

            Node<E> next = predecessor.next;
            if (next == null) {
                throw new IndexOutOfBoundsException();
            }
            insertAt(next, index - 1, item);
        }
    }

    private E getAt(Node<E> predecessor, int index) {
        synchronized (predecessor) {
            Node<E> next = predecessor.next;
            if (next == null) {
                throw new IndexOutOfBoundsException();
            }
            if (index == 0) {
                synchronized (next) {
                    return next.item;
                }
            }
            return getAt(next, index - 1);
        }
    }

    private E setAt(Node<E> predecessor, int index, E item) {
        synchronized (predecessor) {
            Node<E> next = predecessor.next;
            if (next == null) {
                throw new IndexOutOfBoundsException();
            }
            if (index == 0) {
                synchronized (next) {
                    E oldItem = next.item;
                    next.item = item;
                    return oldItem;
                }
            }
            return setAt(next, index - 1, item);
        }
    }

    private E removeAt(Node<E> predecessor, int index) {
        synchronized (predecessor) {
            Node<E> target = predecessor.next;
            if (target == null) {
                throw new IndexOutOfBoundsException();
            }
            if (index == 0) {
                synchronized (target) {
                    synchronized (countMonitor) {
                        predecessor.next = target.next;
                        count--;
                    }
                    return target.item;
                }
            }
            return removeAt(target, index - 1);
        }
    }

    private boolean removeValue(Node<E> predecessor, Object value) {
        synchronized (predecessor) {
            Node<E> target = predecessor.next;
            if (target == null) {
                return false;
            }
            synchronized (target) {
                if (valuesEqual(target.item, value)) {
                    synchronized (countMonitor) {
                        predecessor.next = target.next;
                        count--;
                    }
                    return true;
                }
                return removeValue(target, value);
            }
        }
    }

    private boolean containsValue(Node<E> predecessor, Object value) {
        synchronized (predecessor) {
            Node<E> next = predecessor.next;
            if (next == null) {
                return false;
            }
            synchronized (next) {
                if (valuesEqual(next.item, value)) {
                    return true;
                }
                return containsValue(next, value);
            }
        }
    }

    private boolean valuesEqual(Object first, Object second) {
        return first == second || (first != null && first.equals(second));
    }
}
