@ConcurrentStack.ThreadSafe
public final class ConcurrentStack<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;
    private static final int COUNTER_BASE = 1_000_000_000;

    private static final class Counter {
        final int[] digits;

        Counter(int[] digits) {
            this.digits = digits;
        }
    }

    private static final class Node<T> {
        final T value;
        Counter timestamp;
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private static final class Stripe<T> {
        Node<T> top;
        Counter clock = new Counter(new int[] { 0 });
    }

    private final Stripe<E>[] stripes;

    @SuppressWarnings("unchecked")
    public ConcurrentStack() {
        stripes = (Stripe<E>[]) new Stripe<?>[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<E>();
        }
    }

    /*
     * Null values are not accepted. Empty pop and peek operations return null.
     */
    public void push(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        Node<E> node = new Node<E>(value);
        int hash = node.hashCode();
        hash ^= hash >>> 16;
        int index = hash & (STRIPE_COUNT - 1);

        Counter maximum = null;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            Stripe<E> stripe = stripes[i];
            synchronized (stripe) {
                if (maximum == null || compare(stripe.clock, maximum) > 0) {
                    maximum = stripe.clock;
                }
            }
        }

        Stripe<E> stripe = stripes[index];
        synchronized (stripe) {
            if (compare(stripe.clock, maximum) > 0) {
                maximum = stripe.clock;
            }
            Counter timestamp = increment(maximum);
            node.timestamp = timestamp;
            node.next = stripe.top;
            stripe.top = node;
            stripe.clock = timestamp;
        }
    }

    public E pop() {
        return readTop(0, true);
    }

    public E peek() {
        return readTop(0, false);
    }

    public boolean isEmpty() {
        return peek() == null;
    }

    /*
     * Acquiring stripes in a fixed order gives pop and peek a consistent view
     * while allowing pushes to publish independently in different stripes.
     */
    private E readTop(int index, boolean remove) {
        if (index < STRIPE_COUNT) {
            synchronized (stripes[index]) {
                return readTop(index + 1, remove);
            }
        }

        int bestIndex = -1;
        Node<E> best = null;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            Node<E> candidate = stripes[i].top;
            if (candidate != null
                    && (best == null
                        || compare(candidate.timestamp, best.timestamp) > 0
                        || (compare(candidate.timestamp, best.timestamp) == 0
                            && i > bestIndex))) {
                best = candidate;
                bestIndex = i;
            }
        }

        if (best == null) {
            return null;
        }
        if (remove) {
            stripes[bestIndex].top = best.next;
        }
        return best.value;
    }

    private static int compare(Counter a, Counter b) {
        if (a.digits.length != b.digits.length) {
            return a.digits.length < b.digits.length ? -1 : 1;
        }
        for (int i = a.digits.length - 1; i >= 0; i--) {
            if (a.digits[i] != b.digits[i]) {
                return a.digits[i] < b.digits[i] ? -1 : 1;
            }
        }
        return 0;
    }

    private static Counter increment(Counter counter) {
        int[] oldDigits = counter.digits;
        int carryIndex = 0;
        while (carryIndex < oldDigits.length
                && oldDigits[carryIndex] == COUNTER_BASE - 1) {
            carryIndex++;
        }

        int newLength = oldDigits.length;
        if (carryIndex == oldDigits.length) {
            newLength++;
        }

        int[] digits = new int[newLength];
        for (int i = 0; i < oldDigits.length; i++) {
            digits[i] = oldDigits[i];
        }
        for (int i = 0; i < carryIndex; i++) {
            digits[i] = 0;
        }
        digits[carryIndex]++;
        return new Counter(digits);
    }
}
