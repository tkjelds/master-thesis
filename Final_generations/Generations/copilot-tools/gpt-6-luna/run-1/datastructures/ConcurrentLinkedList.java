@ConcurrentLinkedList.ThreadSafe
public final class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        Node<T> next;
        boolean deleted;

        Node(T value) {
            this.value = value;
        }
    }

    private final Node<E> head = new Node<E>(null);

    public void addFirst(E value) {
        synchronized (head) {
            Node<E> node = new Node<E>(value);
            node.next = head.next;
            head.next = node;
        }
    }

    public void addLast(E value) {
        for (;;) {
            Node<E> current = head;
            boolean restart = false;

            for (;;) {
                synchronized (current) {
                    if (current != head && current.deleted) {
                        restart = true;
                        break;
                    }

                    if (current.next == null) {
                        current.next = new Node<E>(value);
                        return;
                    }

                    current = current.next;
                }
            }

            if (!restart) {
                return;
            }
        }
    }

    public E removeFirst() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            synchronized (first) {
                head.next = first.next;
                first.deleted = true;
                return first.value;
            }
        }
    }

    public E removeLast() {
        for (;;) {
            Node<E> previous = head;
            Node<E> current;

            synchronized (head) {
                current = head.next;
            }
            if (current == null) {
                return null;
            }

            boolean restart = false;
            while (current != null) {
                Node<E> next;

                synchronized (current) {
                    if (current.deleted) {
                        restart = true;
                        break;
                    }
                    next = current.next;
                }

                if (next == null) {
                    synchronized (previous) {
                        if ((previous != head && previous.deleted)
                                || previous.next != current) {
                            restart = true;
                        } else {
                            synchronized (current) {
                                if (current.deleted || current.next != null) {
                                    restart = true;
                                } else {
                                    previous.next = null;
                                    current.deleted = true;
                                    return current.value;
                                }
                            }
                        }
                    }
                    break;
                }

                previous = current;
                current = next;
            }

            if (!restart) {
                return null;
            }
        }
    }

    public boolean remove(E value) {
        for (;;) {
            Node<E> previous = head;
            boolean restart = false;

            for (;;) {
                Node<E> current;

                synchronized (previous) {
                    if (previous != head && previous.deleted) {
                        restart = true;
                        break;
                    }
                    current = previous.next;
                }

                if (current == null) {
                    return false;
                }

                Node<E> next;
                synchronized (previous) {
                    if ((previous != head && previous.deleted)
                            || previous.next != current) {
                        restart = true;
                        break;
                    }

                    synchronized (current) {
                        if (current.deleted) {
                            restart = true;
                            break;
                        }
                        if (matches(current.value, value)) {
                            previous.next = current.next;
                            current.deleted = true;
                            return true;
                        }
                        next = current.next;
                    }
                }

                previous = current;
            }

            if (!restart) {
                return false;
            }
        }
    }

    public boolean contains(E value) {
        for (;;) {
            Node<E> current;
            synchronized (head) {
                current = head.next;
            }

            boolean restart = false;
            while (current != null) {
                Node<E> next;
                synchronized (current) {
                    if (current.deleted) {
                        restart = true;
                        break;
                    }
                    if (matches(current.value, value)) {
                        return true;
                    }
                    next = current.next;
                }
                current = next;
            }

            if (!restart) {
                return false;
            }
        }
    }

    public E peekFirst() {
        synchronized (head) {
            Node<E> first = head.next;
            return first == null ? null : first.value;
        }
    }

    public E peekLast() {
        for (;;) {
            Node<E> current;
            synchronized (head) {
                current = head.next;
            }

            boolean restart = false;
            while (current != null) {
                Node<E> next;
                synchronized (current) {
                    if (current.deleted) {
                        restart = true;
                        break;
                    }
                    next = current.next;
                    if (next == null) {
                        return current.value;
                    }
                }
                current = next;
            }

            if (!restart) {
                return null;
            }
        }
    }

    public int size() {
        return countFrom(head);
    }

    private int countFrom(Node<E> node) {
        synchronized (node) {
            Node<E> next = node.next;
            return next == null ? 0 : 1 + countFrom(next);
        }
    }

    public boolean isEmpty() {
        synchronized (head) {
            return head.next == null;
        }
    }

    public void clear() {
        for (;;) {
            synchronized (head) {
                Node<E> first = head.next;
                if (first == null) {
                    return;
                }

                synchronized (first) {
                    head.next = first.next;
                    first.deleted = true;
                }
            }
        }
    }

    private boolean matches(E first, E second) {
        return first == null ? second == null : first.equals(second);
    }
}
