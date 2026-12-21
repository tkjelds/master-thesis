@ConcurrentList.ThreadSafe
public final class ConcurrentList<E> {
    @interface ThreadSafe {}

    /*
     * A singly linked list with lock coupling: traversals lock the next node
     * before releasing the current node. Different parts of the list can
     * therefore be accessed concurrently.
     *
     * size() is weakly consistent: concurrent modifications may affect which
     * nodes it counts. All other operations take effect atomically.
     */
    private static final class Node<T> {
        final T item;
        Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    private final Node<E> head = new Node<E>(null);

    public ConcurrentList() {
    }

    public void addFirst(E item) {
        requireNonNull(item);
        synchronized (head) {
            Node<E> node = new Node<E>(item);
            node.next = head.next;
            head.next = node;
        }
    }

    public void addLast(E item) {
        requireNonNull(item);

        Node<E> current = head;
        synchronized (current) {
            while (current.next != null) {
                Node<E> next = current.next;
                synchronized (next) {
                    // The current node remains locked while moving forward.
                    // Its next link cannot change until this block releases it.
                    current = next;
                }
                // The previous node is released below by leaving its block.
                // This loop is implemented recursively through the helper.
                return addLastFrom(current, item);
            }

            current.next = new Node<E>(item);
        }
    }

    private void appendAtTail(Node<E> node, E item) {
        synchronized (node) {
            if (node.next == null) {
                node.next = new Node<E>(item);
            } else {
                Node<E> next = node.next;
                synchronized (next) {
                    appendAtTail(next, item);
                }
            }
        }
    }

    private void addLastFrom(Node<E> start, E item) {
        appendAtTail(start, item);
    }

    public E removeFirst() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            head.next = first.next;
            return first.item;
        }
    }

    public boolean remove(E value) {
        if (value == null) {
            return false;
        }

        Node<E> previous = head;
        synchronized (previous) {
            Node<E> current = previous.next;

            while (current != null) {
                synchronized (current) {
                    if (value.equals(current.item)) {
                        previous.next = current.next;
                        return true;
                    }

                    Node<E> next = current.next;
                    // Acquire the next node before releasing the current one.
                    if (next != null) {
                        synchronized (next) {
                            previous = current;
                            current = next;
                        }
                        // Continue after releasing the old predecessor.
                        return removeFrom(previous, current, value);
                    }

                    return false;
                }
            }

            return false;
        }
    }

    private boolean removeFrom(Node<E> previous, Node<E> current, E value) {
        synchronized (previous) {
            synchronized (current) {
                while (true) {
                    if (value.equals(current.item)) {
                        previous.next = current.next;
                        return true;
                    }

                    Node<E> next = current.next;
                    if (next == null) {
                        return false;
                    }

                    synchronized (next) {
                        previous = current;
                        current = next;
                    }

                    // Continue with the newly acquired pair.
                    return removeFrom(previous, current, value);
                }
            }
        }
    }

    public boolean contains(E value) {
        if (value == null) {
            return false;
        }

        Node<E> current = head;
        synchronized (current) {
            while (current.next != null) {
                Node<E> next = current.next;
                synchronized (next) {
                    if (value.equals(next.item)) {
                        return true;
                    }
                    current = next;
                }
                return containsFrom(current, value);
            }
            return false;
        }
    }

    private boolean containsFrom(Node<E> start, E value) {
        Node<E> current = start;
        synchronized (current) {
            while (current.next != null) {
                Node<E> next = current.next;
                synchronized (next) {
                    if (value.equals(next.item)) {
                        return true;
                    }
                    current = next;
                }
                return containsFrom(current, value);
            }
            return false;
        }
    }

    public int size() {
        int count = 0;
        Node<E> current = head;

        synchronized (current) {
            while (current.next != null) {
                Node<E> next = current.next;
                synchronized (next) {
                    count++;
                    current = next;
                }
                return count + countFrom(current);
            }
        }

        return count;
    }

    private int countFrom(Node<E> start) {
        int count = 0;
        Node<E> current = start;

        synchronized (current) {
            while (current.next != null) {
                Node<E> next = current.next;
                synchronized (next) {
                    count++;
                    current = next;
                }
                return count + countFrom(current);
            }
        }

        return count;
    }

    public boolean isEmpty() {
        synchronized (head) {
            return head.next == null;
        }
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("null elements are not supported");
        }
    }
}
