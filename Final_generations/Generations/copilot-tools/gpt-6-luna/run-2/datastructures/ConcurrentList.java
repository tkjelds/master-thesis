@ConcurrentList.ThreadSafe
public final class ConcurrentList<E> {
    @interface ThreadSafe {}

    private static final class Mutex {
        private final Object gate = new Object();
        private boolean held;

        void lock() {
            boolean interrupted = false;
            synchronized (gate) {
                while (held) {
                    try {
                        gate.wait();
                    } catch (InterruptedException exception) {
                        interrupted = true;
                    }
                }
                held = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void unlock() {
            synchronized (gate) {
                held = false;
                gate.notifyAll();
            }
        }
    }

    private static final class Node<T> {
        final Mutex lock = new Mutex();
        final T value;
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Node<E> head = new Node<>(null);

    private final class LockPath {
        private Node<E>[] nodes;
        private int count;

        @SuppressWarnings("unchecked")
        LockPath() {
            nodes = (Node<E>[]) new Node<?>[8];
        }

        void add(Node<E> node) {
            if (count == nodes.length) {
                @SuppressWarnings("unchecked")
                Node<E>[] expanded = (Node<E>[]) new Node<?>[nodes.length * 2];
                for (int i = 0; i < count; i++) {
                    expanded[i] = nodes[i];
                }
                nodes = expanded;
            }
            node.lock.lock();
            nodes[count++] = node;
        }

        Node<E> get(int index) {
            return nodes[index];
        }

        void release() {
            while (count > 0) {
                nodes[--count].lock.unlock();
            }
        }
    }

    public void add(E value) {
        Node<E> previous = head;
        previous.lock.lock();
        try {
            Node<E> current;
            while ((current = previous.next) != null) {
                current.lock.lock();
                previous.lock.unlock();
                previous = current;
            }
            previous.next = new Node<>(value);
        } finally {
            previous.lock.unlock();
        }
    }

    public void addFirst(E value) {
        head.lock.lock();
        try {
            Node<E> node = new Node<>(value);
            node.next = head.next;
            head.next = node;
        } finally {
            head.lock.unlock();
        }
    }

    public void add(int index, E value) {
        if (index < 0) {
            throw new IndexOutOfBoundsException();
        }

        LockPath path = new LockPath();
        try {
            path.add(head);
            Node<E> previous = head;
            for (int i = 0; i < index; i++) {
                Node<E> next = previous.next;
                if (next == null) {
                    throw new IndexOutOfBoundsException();
                }
                path.add(next);
                previous = next;
            }
            Node<E> node = new Node<>(value);
            node.next = previous.next;
            previous.next = node;
        } finally {
            path.release();
        }
    }

    public E get(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException();
        }

        LockPath path = new LockPath();
        try {
            path.add(head);
            Node<E> current = head;
            for (int i = 0; i <= index; i++) {
                Node<E> next = current.next;
                if (next == null) {
                    throw new IndexOutOfBoundsException();
                }
                path.add(next);
                current = next;
            }
            return current.value;
        } finally {
            path.release();
        }
    }

    public E set(int index, E value) {
        if (index < 0) {
            throw new IndexOutOfBoundsException();
        }

        LockPath path = new LockPath();
        try {
            path.add(head);
            Node<E> current = head;
            for (int i = 0; i <= index; i++) {
                Node<E> next = current.next;
                if (next == null) {
                    throw new IndexOutOfBoundsException();
                }
                path.add(next);
                current = next;
            }
            E previous = current.value;
            // Values are final, so replace this node while its predecessor is locked.
            Node<E> replacement = new Node<>(value);
            replacement.next = current.next;
            path.get(path.count - 2).next = replacement;
            return previous;
        } finally {
            path.release();
        }
    }

    public E remove(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException();
        }

        LockPath path = new LockPath();
        try {
            path.add(head);
            Node<E> previous = head;
            Node<E> current = null;
            for (int i = 0; i <= index; i++) {
                current = previous.next;
                if (current == null) {
                    throw new IndexOutOfBoundsException();
                }
                path.add(current);
                previous = current;
            }
            Node<E> predecessor = path.get(path.count - 2);
            predecessor.next = current.next;
            return current.value;
        } finally {
            path.release();
        }
    }

    public E removeFirst() {
        head.lock.lock();
        try {
            Node<E> first = head.next;
            if (first == null) {
                throw new IndexOutOfBoundsException();
            }
            first.lock.lock();
            try {
                head.next = first.next;
                return first.value;
            } finally {
                first.lock.unlock();
            }
        } finally {
            head.lock.unlock();
        }
    }

    public boolean remove(Object value) {
        Node<E> previous = head;
        previous.lock.lock();
        Node<E> current = null;
        try {
            while ((current = previous.next) != null) {
                current.lock.lock();
                boolean matches = value == null
                        ? current.value == null
                        : value.equals(current.value);
                if (matches) {
                    previous.next = current.next;
                    current.lock.unlock();
                    current = null;
                    previous.lock.unlock();
                    previous = null;
                    return true;
                }
                previous.lock.unlock();
                previous = current;
                current = null;
            }
            return false;
        } finally {
            if (current != null) {
                current.lock.unlock();
            }
            if (previous != null) {
                previous.lock.unlock();
            }
        }
    }

    public boolean contains(Object value) {
        Node<E> previous = head;
        previous.lock.lock();
        try {
            Node<E> current;
            while ((current = previous.next) != null) {
                current.lock.lock();
                previous.lock.unlock();
                previous = current;
                if (value == null ? current.value == null : value.equals(current.value)) {
                    return true;
                }
            }
            return false;
        } finally {
            previous.lock.unlock();
        }
    }

    public int size() {
        LockPath path = new LockPath();
        try {
            path.add(head);
            Node<E> current = head;
            int size = 0;
            while (current.next != null) {
                current = current.next;
                path.add(current);
                size++;
            }
            return size;
        } finally {
            path.release();
        }
    }

    public boolean isEmpty() {
        head.lock.lock();
        try {
            return head.next == null;
        } finally {
            head.lock.unlock();
        }
    }

    public Object[] toArray() {
        LockPath path = new LockPath();
        try {
            path.add(head);
            Node<E> current = head;
            int size = 0;
            while (current.next != null) {
                current = current.next;
                path.add(current);
                size++;
            }

            Object[] result = new Object[size];
            for (int i = 0; i < size; i++) {
                result[i] = path.get(i + 1).value;
            }
            return result;
        } finally {
            path.release();
        }
    }
}
