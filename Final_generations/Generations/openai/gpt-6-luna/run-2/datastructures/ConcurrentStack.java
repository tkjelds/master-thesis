@ConcurrentStack.ThreadSafe
public final class ConcurrentStack<E> {
    @interface ThreadSafe {}

    private static final int ELIMINATION_SLOTS = 8;

    private static final int PUSH_OFFER = 1;
    private static final int POP_OFFER = 2;

    private static final class Node<T> {
        final T value;
        final Node<T> next;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    private static final class Offer<T> {
        final int kind;
        final T value;
        boolean matched;
        T result;

        Offer(int kind, T value) {
            this.kind = kind;
            this.value = value;
        }
    }

    private static final class Slot<T> {
        Offer<T> offer;
    }

    private final Object headLock = new Object();
    private final Slot<E>[] slots;
    private Node<E> head;
    private int count;

    @SuppressWarnings("unchecked")
    public ConcurrentStack() {
        slots = (Slot<E>[]) new Slot<?>[ELIMINATION_SLOTS];
        for (int i = 0; i < slots.length; i++) {
            slots[i] = new Slot<E>();
        }
    }

    /**
     * Pushes a non-null value onto the stack.
     *
     * @throws IllegalArgumentException if value is null
     */
    public void push(E value) {
        if (value == null) {
            throw new IllegalArgumentException("null values are not supported");
        }

        if (tryEliminatePush(value)) {
            return;
        }

        synchronized (headLock) {
            head = new Node<E>(value, head);
            count++;
        }
    }

    /**
     * Removes and returns the top value, or null if the stack is empty.
     */
    public E pop() {
        E eliminated = tryEliminatePop();
        if (eliminated != null) {
            return eliminated;
        }

        synchronized (headLock) {
            if (head == null) {
                return null;
            }

            E value = head.value;
            head = head.next;
            count--;
            return value;
        }
    }

    /**
     * Returns the top value without removing it, or null if the stack is empty.
     */
    public E peek() {
        synchronized (headLock) {
            return head == null ? null : head.value;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head == null;
        }
    }

    public int size() {
        synchronized (headLock) {
            return count;
        }
    }

    private boolean tryEliminatePush(E value) {
        int start = slotStartIndex();

        // Pair with a pending pop only when the central stack is empty.
        synchronized (headLock) {
            if (head == null) {
                for (int i = 0; i < slots.length; i++) {
                    Slot<E> slot = slots[(start + i) % slots.length];
                    synchronized (slot) {
                        Offer<E> offer = slot.offer;
                        if (offer != null && offer.kind == POP_OFFER && !offer.matched) {
                            offer.result = value;
                            offer.matched = true;
                            slot.offer = null;
                            return true;
                        }
                    }
                }
            }
        }

        Slot<E> slot = slots[start];
        Offer<E> ownOffer = new Offer<E>(POP_OFFER, null);

        synchronized (slot) {
            if (slot.offer != null) {
                return false;
            }
            slot.offer = ownOffer;
        }

        synchronized (slot) {
            if (ownOffer.matched) {
                return true;
            }
            if (slot.offer == ownOffer) {
                slot.offer = null;
            }
        }

        return false;
    }

    private E tryEliminatePop() {
        int start = slotStartIndex();

        // Pair with a pending push only when the central stack is empty.
        synchronized (headLock) {
            if (head == null) {
                for (int i = 0; i < slots.length; i++) {
                    Slot<E> slot = slots[(start + i) % slots.length];
                    synchronized (slot) {
                        Offer<E> offer = slot.offer;
                        if (offer != null && offer.kind == PUSH_OFFER && !offer.matched) {
                            offer.matched = true;
                            E value = offer.value;
                            slot.offer = null;
                            return value;
                        }
                    }
                }
            }
        }

        Slot<E> slot = slots[start];
        Offer<E> ownOffer = new Offer<E>(POP_OFFER, null);

        synchronized (slot) {
            if (slot.offer != null) {
                return null;
            }
            slot.offer = ownOffer;
        }

        synchronized (slot) {
            if (ownOffer.matched) {
                return ownOffer.result;
            }
            if (slot.offer == ownOffer) {
                slot.offer = null;
            }
        }

        return null;
    }

    private int slotStartIndex() {
        long id = Thread.currentThread().getId();
        return (int) (id % slots.length);
    }
}
