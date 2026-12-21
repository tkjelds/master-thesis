@ConcurrentBag.ThreadSafe
public final class ConcurrentBag<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private static final class Node {
        final Object item;
        Node next;

        Node(Object item, Node next) {
            this.item = item;
            this.next = next;
        }
    }

    private static final class Stripe {
        Node head;
        long size;
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentBag() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public boolean add(E item) {
        requireNonNull(item);
        Stripe stripe = stripeFor(item);
        synchronized (stripe) {
            stripe.head = new Node(item, stripe.head);
            stripe.size++;
        }
        return true;
    }

    public boolean remove(E item) {
        requireNonNull(item);
        Stripe stripe = stripeFor(item);
        synchronized (stripe) {
            Node previous = null;
            Node current = stripe.head;
            while (current != null) {
                if (current.item.equals(item)) {
                    if (previous == null) {
                        stripe.head = current.next;
                    } else {
                        previous.next = current.next;
                    }
                    stripe.size--;
                    return true;
                }
                previous = current;
                current = current.next;
            }
            return false;
        }
    }

    public boolean contains(E item) {
        return count(item) != 0;
    }

    public long count(E item) {
        requireNonNull(item);
        Stripe stripe = stripeFor(item);
        synchronized (stripe) {
            long occurrences = 0;
            for (Node current = stripe.head; current != null; current = current.next) {
                if (current.item.equals(item)) {
                    occurrences++;
                }
            }
            return occurrences;
        }
    }

    public long size() {
        return sizeWithAllLocks(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearWithAllLocks(0);
    }

    public Object[] toArray() {
        return arrayWithAllLocks(0);
    }

    private Stripe stripeFor(Object item) {
        int hash = item.hashCode();
        hash ^= hash >>> 16;
        return stripes[(hash & 0x7fffffff) % stripes.length];
    }

    private long sizeWithAllLocks(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (Stripe stripe : stripes) {
                total += stripe.size;
            }
            return total;
        }
        synchronized (stripes[index]) {
            return sizeWithAllLocks(index + 1);
        }
    }

    private void clearWithAllLocks(int index) {
        if (index == stripes.length) {
            for (Stripe stripe : stripes) {
                stripe.head = null;
                stripe.size = 0;
            }
            return;
        }
        synchronized (stripes[index]) {
            clearWithAllLocks(index + 1);
        }
    }

    private Object[] arrayWithAllLocks(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return arrayWithAllLocks(index + 1);
            }
        }

        long total = 0;
        for (Stripe stripe : stripes) {
            total += stripe.size;
        }
        if (total > Integer.MAX_VALUE) {
            throw new IllegalStateException("Bag is too large to represent as an array");
        }

        Object[] result = new Object[(int) total];
        int position = 0;
        for (Stripe stripe : stripes) {
            for (Node current = stripe.head; current != null; current = current.next) {
                result[position++] = current.item;
            }
        }
        return result;
    }

    private static void requireNonNull(Object item) {
        if (item == null) {
            throw new IllegalArgumentException("Bag does not accept null");
        }
    }
}
