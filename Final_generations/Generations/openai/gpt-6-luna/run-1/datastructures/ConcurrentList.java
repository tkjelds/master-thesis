@ConcurrentList.ThreadSafe
public final class ConcurrentList<E> {
    @interface ThreadSafe {}

    private static final class Version {
        final boolean stable;

        Version(boolean stable) {
            this.stable = stable;
        }
    }

    private static final class Node<T> {
        T value;
        Node<T> next;
        volatile boolean live = true;

        Node(T value) {
            this.value = value;
        }
    }

    private final Object mutationLock = new Object();
    private final Node<E> head = new Node<E>(null);
    private volatile Version version = new Version(true);

    public ConcurrentList() {
    }

    public boolean add(E value) {
        Node<E> newNode = new Node<E>(value);

        for (;;) {
            Version observed = stableVersion();
            Node<E> tail = head;

            while (true) {
                Node<E> next = nextOf(tail);
                if (next == null) {
                    break;
                }
                tail = next;
            }

            synchronized (mutationLock) {
                if (version != observed) {
                    continue;
                }

                synchronized (tail) {
                    if (version != observed || tail.next != null || !tail.live) {
                        continue;
                    }

                    Version unstable = new Version(false);
                    Version stable = new Version(true);
                    version = unstable;
                    newNode.next = null;
                    tail.next = newNode;
                    version = stable;
                    mutationLock.notifyAll();
                    return true;
                }
            }
        }
    }

    public void add(int index, E value) {
        Node<E> newNode = new Node<E>(value);

        for (;;) {
            Version observed = stableVersion();
            Node<E> predecessor = nodeAt(index, observed);

            if (predecessor == null) {
                if (version == observed) {
                    throw new IndexOutOfBoundsException("index: " + index);
                }
                continue;
            }

            synchronized (mutationLock) {
                if (version != observed) {
                    continue;
                }

                synchronized (predecessor) {
                    if (version != observed || !predecessor.live) {
                        continue;
                    }

                    Version unstable = new Version(false);
                    Version stable = new Version(true);
                    version = unstable;
                    newNode.next = predecessor.next;
                    predecessor.next = newNode;
                    version = stable;
                    mutationLock.notifyAll();
                    return;
                }
            }
        }
    }

    public E get(int index) {
        for (;;) {
            Version observed = stableVersion();
            Node<E> node = nodeAt(index + 1, observed);

            if (node == null) {
                if (version == observed) {
                    throw new IndexOutOfBoundsException("index: " + index);
                }
                continue;
            }

            synchronized (node) {
                if (version != observed || !node.live) {
                    continue;
                }

                E value = node.value;
                if (version == observed) {
                    return value;
                }
            }
        }
    }

    public E set(int index, E value) {
        for (;;) {
            Version observed = stableVersion();
            Node<E> node = nodeAt(index + 1, observed);

            if (node == null) {
                if (version == observed) {
                    throw new IndexOutOfBoundsException("index: " + index);
                }
                continue;
            }

            synchronized (node) {
                if (version != observed || !node.live) {
                    continue;
                }

                E oldValue = node.value;
                node.value = value;
                return oldValue;
            }
        }
    }

    public E remove(int index) {
        for (;;) {
            Version observed = stableVersion();
            Node<E> predecessor = nodeAt(index, observed);

            if (predecessor == null) {
                if (version == observed) {
                    throw new IndexOutOfBoundsException("index: " + index);
                }
                continue;
            }

            Node<E> target = nextOf(predecessor);
            if (target == null) {
                if (version == observed) {
                    throw new IndexOutOfBoundsException("index: " + index);
                }
                continue;
            }

            synchronized (mutationLock) {
                if (version != observed) {
                    continue;
                }

                synchronized (predecessor) {
                    if (version != observed || predecessor.next != target) {
                        continue;
                    }

                    synchronized (target) {
                        if (version != observed || !target.live) {
                            continue;
                        }

                        Version unstable = new Version(false);
                        Version stable = new Version(true);
                        version = unstable;
                        predecessor.next = target.next;
                        target.live = false;
                        version = stable;
                        mutationLock.notifyAll();
                        return target.value;
                    }
                }
            }
        }
    }

    public int size() {
        for (;;) {
            Version observed = stableVersion();
            int count = 0;
            Node<E> current = head;

            while (true) {
                current = nextOf(current);
                if (current == null) {
                    break;
                }
                count++;
            }

            if (version == observed) {
                return count;
            }
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    private Node<E> nodeAt(int steps, Version observed) {
        if (steps < 0) {
            return null;
        }

        Node<E> current = head;
        for (int i = 0; i < steps; i++) {
            current = nextOf(current);
            if (current == null) {
                return null;
            }
        }
        return current == head ? null : current;
    }

    private Node<E> nextOf(Node<E> node) {
        synchronized (node) {
            return node.next;
        }
    }

    private Version stableVersion() {
        boolean interrupted = false;

        for (;;) {
            Version observed = version;
            if (observed.stable) {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
                return observed;
            }

            synchronized (mutationLock) {
                while (!version.stable) {
                    try {
                        mutationLock.wait();
                    } catch (InterruptedException exception) {
                        interrupted = true;
                    }
                }
            }
        }
    }
}
