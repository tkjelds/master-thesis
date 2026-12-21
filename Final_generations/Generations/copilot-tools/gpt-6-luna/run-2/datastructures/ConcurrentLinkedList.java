@ConcurrentLinkedList.ThreadSafe
public final class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E value;
        volatile Node<E> next;
        volatile boolean removed;

        Node(E value) {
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
            boolean retry = false;

            for (;;) {
                synchronized (current) {
                    if (current.removed) {
                        retry = true;
                    } else {
                        Node<E> next = current.next;
                        if (next == null) {
                            current.next = new Node<E>(value);
                            return;
                        }
                        current = next;
                    }
                }

                if (retry) {
                    break;
                }
            }
        }
    }

    public E removeFirst() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == null) {
                throw new IllegalStateException("List is empty");
            }

            synchronized (first) {
                head.next = first.next;
                first.removed = true;
                return first.value;
            }
        }
    }

    public E removeLast() {
        for (;;) {
            Node<E> predecessor = head;
            Node<E> current;

            synchronized (head) {
                current = head.next;
            }

            if (current == null) {
                throw new IllegalStateException("List is empty");
            }

            boolean retry = false;

            for (;;) {
                Node<E> next;
                synchronized (current) {
                    if (current.removed) {
                        retry = true;
                        next = null;
                    } else {
                        next = current.next;
                    }
                }

                if (retry) {
                    break;
                }

                if (next == null) {
                    synchronized (predecessor) {
                        if (predecessor.removed || predecessor.next != current) {
                            retry = true;
                        } else {
                            synchronized (current) {
                                if (current.removed || current.next != null) {
                                    retry = true;
                                } else {
                                    predecessor.next = null;
                                    current.removed = true;
                                    return current.value;
                                }
                            }
                        }
                    }
                    break;
                }

                predecessor = current;
                current = next;
            }
        }
    }

    public boolean remove(Object value) {
        for (;;) {
            Node<E> predecessor = head;
            Node<E> current;

            synchronized (head) {
                current = head.next;
            }

            boolean retry = false;

            while (current != null) {
                if (current.removed) {
                    retry = true;
                    break;
                }

                if (equal(current.value, value)) {
                    synchronized (predecessor) {
                        if (predecessor.removed || predecessor.next != current) {
                            retry = true;
                        } else {
                            synchronized (current) {
                                if (current.removed) {
                                    retry = true;
                                } else {
                                    predecessor.next = current.next;
                                    current.removed = true;
                                    return true;
                                }
                            }
                        }
                    }

                    if (retry) {
                        break;
                    }
                } else {
                    Node<E> next = current.next;
                    if (current.removed) {
                        retry = true;
                        break;
                    }
                    predecessor = current;
                    current = next;
                }
            }

            if (!retry) {
                return false;
            }
        }
    }

    public boolean contains(Object value) {
        Node<E> current;
        synchronized (head) {
            current = head.next;
        }

        while (current != null) {
            Node<E> next;
            synchronized (current) {
                if (!current.removed && equal(current.value, value)) {
                    return true;
                }
                next = current.next;
            }
            current = next;
        }

        return false;
    }

    public boolean isEmpty() {
        Node<E> first;
        synchronized (head) {
            first = head.next;
        }

        if (first == null) {
            return true;
        }

        synchronized (first) {
            return first.removed;
        }
    }

    // The count is weakly consistent while other threads modify the list.
    public int size() {
        int count = 0;
        Node<E> current;
        synchronized (head) {
            current = head.next;
        }

        while (current != null) {
            Node<E> next;
            synchronized (current) {
                if (!current.removed) {
                    count++;
                }
                next = current.next;
            }
            current = next;
        }

        return count;
    }

    private static boolean equal(Object left, Object right) {
        return left == right || (left != null && left.equals(right));
    }
}
