@ConcurrentLinkedList.ThreadSafe
public class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        volatile Node<T> next;
        volatile boolean deleted;

        Node(T value) {
            this.value = value;
        }
    }

    private final Node<E> head = new Node<E>(null);

    /*
     * Ordinary operations enter as shared users and synchronize on individual
     * nodes. Whole-list operations enter exclusively to obtain a stable view.
     */
    private final Object gate = new Object();
    private int sharedUsers;
    private int waitingExclusive;
    private boolean exclusive;

    private void enterShared() {
        boolean interrupted = false;
        synchronized (gate) {
            while (exclusive || waitingExclusive != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException ex) {
                    interrupted = true;
                }
            }
            sharedUsers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveShared() {
        synchronized (gate) {
            sharedUsers--;
            if (sharedUsers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void enterExclusive() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingExclusive++;
            try {
                while (exclusive || sharedUsers != 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException ex) {
                        interrupted = true;
                    }
                }
                exclusive = true;
            } finally {
                waitingExclusive--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveExclusive() {
        synchronized (gate) {
            exclusive = false;
            gate.notifyAll();
        }
    }

    private void requireValue(Object value) {
        if (value == null) {
            throw new NullPointerException("Null elements are not supported");
        }
    }

    public boolean add(E value) {
        requireValue(value);
        Node<E> newNode = new Node<E>(value);
        enterShared();
        try {
            for (;;) {
                Node<E> current = head;
                while (current != null) {
                    Node<E> next;
                    synchronized (current) {
                        if (current.deleted) {
                            break;
                        }
                        next = current.next;
                        if (next == null) {
                            current.next = newNode;
                            return true;
                        }
                    }
                    current = next;
                }
                // A concurrently removed node was encountered; restart.
            }
        } finally {
            leaveShared();
        }
    }

    public void addLast(E value) {
        add(value);
    }

    public void addFirst(E value) {
        requireValue(value);
        Node<E> node = new Node<E>(value);
        enterExclusive();
        try {
            node.next = head.next;
            head.next = node;
        } finally {
            leaveExclusive();
        }
    }

    public boolean contains(Object value) {
        requireValue(value);
        enterShared();
        try {
            for (;;) {
                Node<E> current = head.next;
                if (current == null) {
                    return false;
                }

                while (current != null) {
                    Node<E> next;
                    synchronized (current) {
                        if (current.deleted) {
                            break;
                        }
                        if (value.equals(current.value)) {
                            return true;
                        }
                        next = current.next;
                        if (next == null) {
                            return false;
                        }
                    }
                    current = next;
                }
            }
        } finally {
            leaveShared();
        }
    }

    public boolean remove(Object value) {
        requireValue(value);
        enterShared();
        try {
            for (;;) {
                Node<E> previous = head;
                Node<E> current = head.next;
                if (current == null) {
                    return false;
                }

                while (current != null) {
                    Node<E> next;
                    boolean matches;
                    synchronized (current) {
                        if (current.deleted) {
                            break;
                        }
                        matches = value.equals(current.value);
                        next = current.next;
                        if (!matches && next == null) {
                            return false;
                        }
                    }

                    if (matches) {
                        synchronized (previous) {
                            synchronized (current) {
                                if (!previous.deleted
                                        && !current.deleted
                                        && previous.next == current) {
                                    current.deleted = true;
                                    previous.next = current.next;
                                    return true;
                                }
                            }
                        }
                        break;
                    }

                    previous = current;
                    current = next;
                }
            }
        } finally {
            leaveShared();
        }
    }

    public E get(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("Negative index: " + index);
        }
        enterExclusive();
        try {
            Node<E> current = head.next;
            for (int i = 0; i < index && current != null; i++) {
                current = current.next;
            }
            if (current == null) {
                throw new IndexOutOfBoundsException("Index: " + index);
            }
            return current.value;
        } finally {
            leaveExclusive();
        }
    }

    public E removeFirst() {
        enterExclusive();
        try {
            Node<E> first = head.next;
            if (first == null) {
                throw new IllegalStateException("List is empty");
            }
            head.next = first.next;
            return first.value;
        } finally {
            leaveExclusive();
        }
    }

    public E removeAt(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("Negative index: " + index);
        }
        enterExclusive();
        try {
            Node<E> previous = head;
            for (int i = 0; i < index && previous.next != null; i++) {
                previous = previous.next;
            }
            Node<E> current = previous.next;
            if (current == null) {
                throw new IndexOutOfBoundsException("Index: " + index);
            }
            previous.next = current.next;
            return current.value;
        } finally {
            leaveExclusive();
        }
    }

    public int size() {
        enterExclusive();
        try {
            int count = 0;
            for (Node<E> node = head.next; node != null; node = node.next) {
                if (count == Integer.MAX_VALUE) {
                    throw new IllegalStateException("List is too large");
                }
                count++;
            }
            return count;
        } finally {
            leaveExclusive();
        }
    }

    public boolean isEmpty() {
        enterShared();
        try {
            return head.next == null;
        } finally {
            leaveShared();
        }
    }

    public void clear() {
        enterExclusive();
        try {
            head.next = null;
        } finally {
            leaveExclusive();
        }
    }

    public Object[] toArray() {
        enterExclusive();
        try {
            int count = 0;
            for (Node<E> node = head.next; node != null; node = node.next) {
                if (count == Integer.MAX_VALUE) {
                    throw new IllegalStateException("List is too large");
                }
                count++;
            }
            Object[] result = new Object[count];
            int i = 0;
            for (Node<E> node = head.next; node != null; node = node.next) {
                result[i++] = node.value;
            }
            return result;
        } finally {
            leaveExclusive();
        }
    }
}
