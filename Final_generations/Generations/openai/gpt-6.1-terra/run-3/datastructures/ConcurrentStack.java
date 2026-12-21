@ConcurrentStack.ThreadSafe
public final class ConcurrentStack<E> {
    @interface ThreadSafe {}

    private static final int SLOT_COUNT = 32;

    private static final class Node<T> {
        final T value;
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private static final class Slot<T> {
        Node<T> offer;
    }

    private static final class HeadGuard {
    }

    private final HeadGuard headGuard = new HeadGuard();
    private final Slot<E>[] slots;
    private Node<E> head;

    @SuppressWarnings("unchecked")
    public ConcurrentStack() {
        slots = (Slot<E>[]) new Slot<?>[SLOT_COUNT];
        for (int i = 0; i < SLOT_COUNT; i++) {
            slots[i] = new Slot<E>();
        }
    }

    public void push(E value) {
        Node<E> node = new Node<E>(value);
        int start = node.hashCode() & (SLOT_COUNT - 1);
        Slot<E> offeredSlot = null;

        // An overlapping pop may consume this offer without locking headGuard.
        for (int i = 0; i < SLOT_COUNT; i++) {
            Slot<E> slot = slots[(start + i) & (SLOT_COUNT - 1)];
            synchronized (slot) {
                if (slot.offer == null) {
                    slot.offer = node;
                    offeredSlot = slot;
                    break;
                }
            }
        }

        if (offeredSlot == null) {
            synchronized (headGuard) {
                node.next = head;
                head = node;
            }
            return;
        }

        synchronized (offeredSlot) {
            if (offeredSlot.offer != node) {
                // A pop consumed the offer; the pair has already taken effect.
                return;
            }

            // Lock order is always slot before headGuard, never the reverse.
            synchronized (headGuard) {
                node.next = head;
                head = node;
                offeredSlot.offer = null;
            }
        }
    }

    // Throws immediately if the stack is empty; null values are permitted.
    public E pop() {
        int start = new Node<E>(null).hashCode() & (SLOT_COUNT - 1);

        for (int i = 0; i < SLOT_COUNT; i++) {
            Slot<E> slot = slots[(start + i) & (SLOT_COUNT - 1)];
            synchronized (slot) {
                Node<E> offered = slot.offer;
                if (offered != null) {
                    slot.offer = null;
                    return offered.value;
                }
            }
        }

        synchronized (headGuard) {
            if (head == null) {
                throw new IllegalStateException("Stack is empty");
            }
            Node<E> node = head;
            head = node.next;
            return node.value;
        }
    }

    public E peek() {
        synchronized (headGuard) {
            if (head == null) {
                throw new IllegalStateException("Stack is empty");
            }
            return head.value;
        }
    }

    public boolean isEmpty() {
        synchronized (headGuard) {
            return head == null;
        }
    }
}
