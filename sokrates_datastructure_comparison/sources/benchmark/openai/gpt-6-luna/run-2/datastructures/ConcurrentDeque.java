@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        volatile Node<T> next;
        volatile Node<T> prev;

        Node(T value) {
            this.value = value;
        }
    }

    private final Node<E> front = new Node<E>(null);
    private final Node<E> back = new Node<E>(null);

    public ConcurrentDeque() {
        front.next = back;
        back.prev = front;
    }

    public boolean offerFirst(E value) {
        if (value == null) {
            throw new IllegalArgumentException("Null elements are not supported");
        }

        for (;;) {
            synchronized (front) {
                Node<E> first = front.next;

                if (first == back) {
                    synchronized (back) {
                        if (front.next != back || back.prev != front) {
                            continue;
                        }

                        Node<E> node = new Node<E>(value);
                        node.prev = front;
                        node.next = back;
                        front.next = node;
                        back.prev = node;
                        return true;
                    }
                } else {
                    synchronized (first) {
                        if (front.next != first) {
                            continue;
                        }

                        Node<E> node = new Node<E>(value);
                        node.prev = front;
                        node.next = first;
                        first.prev = node;
                        front.next = node;
                        return true;
                    }
                }
            }
        }
    }

    public boolean offerLast(E value) {
        if (value == null) {
            throw new IllegalArgumentException("Null elements are not supported");
        }

        for (;;) {
            Node<E> last = back.prev;

            if (last == front) {
                synchronized (front) {
                    synchronized (back) {
                        if (front.next != back || back.prev != front) {
                            continue;
                        }

                        Node<E> node = new Node<E>(value);
                        node.prev = front;
                        node.next = back;
                        front.next = node;
                        back.prev = node;
                        return true;
                    }
                }
            } else {
                synchronized (last) {
                    synchronized (back) {
                        if (back.prev != last || last.next != back) {
                            continue;
                        }

                        Node<E> node = new Node<E>(value);
                        node.prev = last;
                        node.next = back;
                        last.next = node;
                        back.prev = node;
                        return true;
                    }
                }
            }
        }
    }

    public void addFirst(E value) {
        offerFirst(value);
    }

    public void addLast(E value) {
        offerLast(value);
    }

    public E pollFirst() {
        for (;;) {
            synchronized (front) {
                Node<E> first = front.next;

                if (first == back) {
                    return null;
                }

                synchronized (first) {
                    if (front.next != first) {
                        continue;
                    }

                    Node<E> second = first.next;
                    if (second == back) {
                        synchronized (back) {
                            if (front.next != first || first.next != back
                                    || back.prev != first) {
                                continue;
                            }

                            front.next = back;
                            back.prev = front;
                            return first.value;
                        }
                    } else {
                        synchronized (second) {
                            if (front.next != first || first.next != second) {
                                continue;
                            }

                            front.next = second;
                            second.prev = front;
                            return first.value;
                        }
                    }
                }
            }
        }
    }

    public E pollLast() {
        for (;;) {
            Node<E> last = back.prev;

            if (last == front) {
                synchronized (front) {
                    synchronized (back) {
                        if (front.next != back || back.prev != front) {
                            continue;
                        }
                        return null;
                    }
                }
            }

            Node<E> previous = last.prev;
            synchronized (previous) {
                synchronized (last) {
                    synchronized (back) {
                        if (back.prev != last || last.prev != previous
                                || previous.next != last) {
                            continue;
                        }

                        previous.next = back;
                        back.prev = previous;
                        return last.value;
                    }
                }
            }
        }
    }

    public E peekFirst() {
        for (;;) {
            synchronized (front) {
                Node<E> first = front.next;
                if (first == back) {
                    return null;
                }

                synchronized (first) {
                    if (front.next == first) {
                        return first.value;
                    }
                }
            }
        }
    }

    public E peekLast() {
        for (;;) {
            Node<E> last = back.prev;

            if (last == front) {
                synchronized (front) {
                    synchronized (back) {
                        if (front.next == back && back.prev == front) {
                            return null;
                        }
                    }
                }
                continue;
            }

            synchronized (last) {
                synchronized (back) {
                    if (back.prev == last && last.next == back) {
                        return last.value;
                    }
                }
            }
        }
    }

    public boolean isEmpty() {
        synchronized (front) {
            return front.next == back;
        }
    }
}
