/**
 * An unbounded concurrent stack. Null values are rejected, and pop returns
 * null when the stack is empty. Operations may wait for monitor acquisition,
 * but never wait for an item or capacity.
 */
@ConcurrentStack.ThreadSafe
public final class ConcurrentStack<E> {
    @interface ThreadSafe {}

    private static final int EMPTY = 0;
    private static final int PUSH = 1;
    private static final int POP = 2;
    private static final int MATCHED = 3;
    private static final int SLOT_COUNT = 32;

    private static final class Node<E> {
        final E value;
        Node<E> next;

        Node(E value) {
            this.value = value;
        }
    }

    private static final class Slot<E> {
        final Slot<E> next;
        int state;
        E value;

        Slot(Slot<E> next) {
            this.next = next;
        }
    }

    private final Object headLock = new Object();
    private final Slot<E> slots;
    private Node<E> head;

    public ConcurrentStack() {
        Slot<E> first = null;
        for (int i = 0; i < SLOT_COUNT; i++) {
            first = new Slot<E>(first);
        }
        slots = first;
    }

    public void push(E value) {
        if (value == null) {
            throw new IllegalArgumentException("null values are not supported");
        }

        // A matched push and pop take effect consecutively without changing head.
        for (Slot<E> slot = slots; slot != null; slot = slot.next) {
            synchronized (slot) {
                if (slot.state == POP) {
                    slot.value = value;
                    slot.state = MATCHED;
                    return;
                }
            }
        }

        Node<E> node = new Node<E>(value);
        Slot<E> slot = offer(PUSH, value);
        if (slot == null) {
            pushHead(node);
            return;
        }

        synchronized (slot) {
            if (slot.state != MATCHED) {
                pushHead(node);
            }
            slot.value = null;
            slot.state = EMPTY;
        }
    }

    public E pop() {
        for (Slot<E> slot = slots; slot != null; slot = slot.next) {
            synchronized (slot) {
                if (slot.state == PUSH) {
                    E value = slot.value;
                    slot.value = null;
                    slot.state = MATCHED;
                    return value;
                }
            }
        }

        Slot<E> slot = offer(POP, null);
        if (slot == null) {
            return popHead();
        }

        synchronized (slot) {
            E value = slot.state == MATCHED ? slot.value : popHead();
            slot.value = null;
            slot.state = EMPTY;
            return value;
        }
    }

    private Slot<E> offer(int state, E value) {
        for (Slot<E> slot = slots; slot != null; slot = slot.next) {
            synchronized (slot) {
                if (slot.state == EMPTY) {
                    slot.value = value;
                    slot.state = state;
                    return slot;
                }
            }
        }
        return null;
    }

    private void pushHead(Node<E> node) {
        synchronized (headLock) {
            node.next = head;
            head = node;
        }
    }

    private E popHead() {
        synchronized (headLock) {
            if (head == null) {
                return null;
            }
            E value = head.value;
            head = head.next;
            return value;
        }
    }
}
