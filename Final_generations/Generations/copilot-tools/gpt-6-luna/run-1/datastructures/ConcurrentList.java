@ConcurrentList.ThreadSafe
public final class ConcurrentList<E> {
    @interface ThreadSafe {}

    private static final class Mutex {
        private Thread owner;
        private int holds;

        void lock() {
            Thread current = Thread.currentThread();
            boolean interrupted = false;

            synchronized (this) {
                while (owner != null && owner != current) {
                    try {
                        wait();
                    } catch (InterruptedException exception) {
                        interrupted = true;
                    }
                }
                owner = current;
                holds++;
            }

            if (interrupted) {
                current.interrupt();
            }
        }

        void unlock() {
            synchronized (this) {
                if (owner != Thread.currentThread()) {
                    throw new IllegalMonitorStateException();
                }
                if (--holds == 0) {
                    owner = null;
                    notifyAll();
                }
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

    private final Object commitLock = new Object();
    private final Node<E> head = new Node<E>(null);
    private volatile long version;
    private int count;

    private long stableVersion() {
        boolean interrupted = false;
        long result;

        synchronized (commitLock) {
            while ((version & 1L) != 0L) {
                try {
                    commitLock.wait();
                } catch (InterruptedException exception) {
                    interrupted = true;
                }
            }
            result = version;
        }

        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        return result;
    }

    private void awaitChange(long expectedVersion) {
        boolean interrupted = false;

        synchronized (commitLock) {
            while (version == expectedVersion || (version & 1L) != 0L) {
                try {
                    commitLock.wait();
                } catch (InterruptedException exception) {
                    interrupted = true;
                }
            }
        }

        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean versionUnchanged(long expectedVersion) {
        long current = version;
        return current == expectedVersion && (current & 1L) == 0L;
    }

    private Node<E> lockNodeAt(int index) {
        Node<E> current = head;
        current.lock.lock();

        try {
            for (long step = 0; step <= (long) index; step++) {
                Node<E> next = current.next;
                if (next == null) {
                    current.lock.unlock();
                    return null;
                }
                next.lock.lock();
                current.lock.unlock();
                current = next;
            }
            return current;
        } catch (RuntimeException | Error exception) {
            current.lock.unlock();
            throw exception;
        }
    }

    public boolean add(E value) {
        Node<E> inserted = new Node<E>(value);

        for (;;) {
            long observedVersion = stableVersion();
            Node<E> current = head;
            current.lock.lock();

            while (current.next != null) {
                Node<E> next = current.next;
                next.lock.lock();
                current.lock.unlock();
                current = next;
            }

            boolean committed = false;
            synchronized (commitLock) {
                if (version == observedVersion && (version & 1L) == 0L) {
                    if (count == Integer.MAX_VALUE) {
                        current.lock.unlock();
                        throw new IllegalStateException("list is full");
                    }
                    version++;
                    current.next = inserted;
                    count++;
                    version++;
                    commitLock.notifyAll();
                    committed = true;
                }
            }

            current.lock.unlock();
            if (committed) {
                return true;
            }
            awaitChange(observedVersion);
        }
    }

    public void add(int index, E value) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("index: " + index);
        }

        Node<E> inserted = new Node<E>(value);

        for (;;) {
            long observedVersion = stableVersion();
            Node<E> predecessor = lockNodeAt(index - 1);

            if (predecessor == null) {
                if (versionUnchanged(observedVersion)) {
                    throw new IndexOutOfBoundsException("index: " + index);
                }
                awaitChange(observedVersion);
                continue;
            }

            boolean committed = false;
            try {
                synchronized (commitLock) {
                    if (version == observedVersion && (version & 1L) == 0L) {
                        if (count == Integer.MAX_VALUE) {
                            throw new IllegalStateException("list is full");
                        }
                        version++;
                        inserted.next = predecessor.next;
                        predecessor.next = inserted;
                        count++;
                        version++;
                        commitLock.notifyAll();
                        committed = true;
                    }
                }
            } finally {
                predecessor.lock.unlock();
            }

            if (committed) {
                return;
            }
            awaitChange(observedVersion);
        }
    }

    public E get(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("index: " + index);
        }

        for (;;) {
            long observedVersion = stableVersion();
            Node<E> node = lockNodeAt(index);

            if (node == null) {
                if (versionUnchanged(observedVersion)) {
                    throw new IndexOutOfBoundsException("index: " + index);
                }
                awaitChange(observedVersion);
                continue;
            }

            E value = node.value;
            node.lock.unlock();

            if (versionUnchanged(observedVersion)) {
                return value;
            }
            awaitChange(observedVersion);
        }
    }

    public E remove(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("index: " + index);
        }

        for (;;) {
            long observedVersion = stableVersion();
            Node<E> predecessor = lockNodeAt(index - 1);

            if (predecessor == null) {
                if (versionUnchanged(observedVersion)) {
                    throw new IndexOutOfBoundsException("index: " + index);
                }
                awaitChange(observedVersion);
                continue;
            }

            Node<E> target = predecessor.next;
            if (target == null) {
                predecessor.lock.unlock();
                if (versionUnchanged(observedVersion)) {
                    throw new IndexOutOfBoundsException("index: " + index);
                }
                awaitChange(observedVersion);
                continue;
            }

            target.lock.lock();
            boolean committed = false;
            E value = target.value;

            try {
                synchronized (commitLock) {
                    if (version == observedVersion && (version & 1L) == 0L) {
                        version++;
                        predecessor.next = target.next;
                        count--;
                        version++;
                        commitLock.notifyAll();
                        committed = true;
                    }
                }
            } finally {
                target.lock.unlock();
                predecessor.lock.unlock();
            }

            if (committed) {
                return value;
            }
            awaitChange(observedVersion);
        }
    }

    public boolean remove(Object value) {
        for (;;) {
            long observedVersion = stableVersion();
            Node<E> predecessor = head;
            predecessor.lock.lock();
            Node<E> target = null;
            boolean retry = false;

            try {
                while ((target = predecessor.next) != null) {
                    target.lock.lock();

                    if (target.value == value
                            || (target.value != null && target.value.equals(value))) {
                        boolean committed = false;
                        synchronized (commitLock) {
                            if (version == observedVersion && (version & 1L) == 0L) {
                                version++;
                                predecessor.next = target.next;
                                count--;
                                version++;
                                commitLock.notifyAll();
                                committed = true;
                            }
                        }
                        if (committed) {
                            return true;
                        }
                        retry = true;
                        break;
                    }

                    predecessor.lock.unlock();
                    predecessor = target;
                    target = null;
                }

                if (!retry) {
                    if (versionUnchanged(observedVersion)) {
                        return false;
                    }
                    retry = true;
                }
            } finally {
                if (target != null) {
                    target.lock.unlock();
                }
                predecessor.lock.unlock();
            }

            if (retry) {
                awaitChange(observedVersion);
            }
        }
    }

    public boolean contains(Object value) {
        for (;;) {
            long observedVersion = stableVersion();
            Node<E> current = head;
            current.lock.lock();
            Node<E> next = null;
            boolean found = false;
            boolean retry = false;

            try {
                while ((next = current.next) != null) {
                    next.lock.lock();

                    if (next.value == value
                            || (next.value != null && next.value.equals(value))) {
                        found = true;
                        break;
                    }

                    current.lock.unlock();
                    current = next;
                    next = null;
                }

                if (versionUnchanged(observedVersion)) {
                    return found;
                }
                retry = true;
            } finally {
                if (next != null) {
                    next.lock.unlock();
                }
                current.lock.unlock();
            }

            if (retry) {
                awaitChange(observedVersion);
            }
        }
    }

    public int size() {
        synchronized (commitLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }
}
