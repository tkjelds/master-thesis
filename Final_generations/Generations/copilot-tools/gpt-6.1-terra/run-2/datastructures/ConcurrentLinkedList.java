@ConcurrentLinkedList.ThreadSafe
public final class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        E value;
        volatile Node<E> next;

        Node(E value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private Node<E> head = new Node<E>(null);
    private Node<E> tail = head;

    private void requireValue(E value) {
        if (value == null) {
            throw new NullPointerException("null values are not supported");
        }
    }

    public boolean add(E value) {
        addLast(value);
        return true;
    }

    public void addFirst(E value) {
        requireValue(value);
        synchronized (headLock) {
            synchronized (tailLock) {
                Node<E> node = new Node<E>(value);
                node.next = head.next;
                head.next = node;
                if (tail == head) {
                    tail = node;
                }
            }
        }
    }

    public void addLast(E value) {
        requireValue(value);
        Node<E> node = new Node<E>(value);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
    }

    public void add(int index, E value) {
        requireValue(value);
        synchronized (headLock) {
            synchronized (tailLock) {
                Node<E> previous = predecessor(index);
                Node<E> node = new Node<E>(value);
                node.next = previous.next;
                previous.next = node;
                if (tail == previous) {
                    tail = node;
                }
            }
        }
    }

    // Removal and peek operations return null when the list is empty.
    public E removeFirst() {
        synchronized (headLock) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }
            E value = first.value;
            first.value = null;
            head = first;
            return value;
        }
    }

    public E removeLast() {
        synchronized (headLock) {
            synchronized (tailLock) {
                if (head == tail) {
                    return null;
                }
                Node<E> previous = head;
                while (previous.next != tail) {
                    previous = previous.next;
                }
                E value = tail.value;
                previous.next = null;
                tail = previous;
                return value;
            }
        }
    }

    public E remove(int index) {
        synchronized (headLock) {
            synchronized (tailLock) {
                Node<E> previous = predecessor(index);
                Node<E> node = previous.next;
                if (node == null) {
                    throw new IndexOutOfBoundsException();
                }
                previous.next = node.next;
                if (tail == node) {
                    tail = previous;
                }
                return node.value;
            }
        }
    }

    public E peekFirst() {
        synchronized (headLock) {
            Node<E> first = head.next;
            return first == null ? null : first.value;
        }
    }

    public E peekLast() {
        synchronized (headLock) {
            synchronized (tailLock) {
                return head == tail ? null : tail.value;
            }
        }
    }

    public E get(int index) {
        synchronized (headLock) {
            synchronized (tailLock) {
                Node<E> node = predecessor(index).next;
                if (node == null) {
                    throw new IndexOutOfBoundsException();
                }
                return node.value;
            }
        }
    }

    public E set(int index, E value) {
        requireValue(value);
        synchronized (headLock) {
            synchronized (tailLock) {
                Node<E> node = predecessor(index).next;
                if (node == null) {
                    throw new IndexOutOfBoundsException();
                }
                E old = node.value;
                node.value = value;
                return old;
            }
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                for (Node<E> node = head.next; node != null; node = node.next) {
                    if (count == 2147483647) {
                        return count;
                    }
                    count++;
                }
                return count;
            }
        }
    }

    public Object[] snapshot() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                for (Node<E> node = head.next; node != null; node = node.next) {
                    if (count == 2147483647) {
                        throw new IllegalStateException("list is too large for an array");
                    }
                    count++;
                }
                Object[] result = new Object[count];
                int index = 0;
                for (Node<E> node = head.next; node != null; node = node.next) {
                    result[index++] = node.value;
                }
                return result;
            }
        }
    }

    public void clear() {
        synchronized (headLock) {
            synchronized (tailLock) {
                head.next = null;
                tail = head;
            }
        }
    }

    // Called only while both locks are held.
    private Node<E> predecessor(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException();
        }
        Node<E> node = head;
        for (int i = 0; i < index; i++) {
            node = node.next;
            if (node == null) {
                throw new IndexOutOfBoundsException();
            }
        }
        return node;
    }
}
