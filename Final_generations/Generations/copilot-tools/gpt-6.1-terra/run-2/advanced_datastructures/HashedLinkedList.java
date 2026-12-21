@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;
    private static final int MAX_BUCKETS = 1 << 28;

    private static final class Node {
        Object item;
        int hash;
        Node previous;
        Node next;
        Node hashNext;

        Node(Object item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    private static final class Stripe {
        Node[] buckets = new Node[4];
        int count;
    }

    // List operations take listLock before any stripe lock.
    // Contains needs only one stripe lock.
    private final Object listLock = new Object();
    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];
    private Node first;
    private Node last;
    private int size;

    public HashedLinkedList() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public boolean add(T item) {
        return insertInternal(0, item, true);
    }

    public boolean addFirst(T item) {
        return insertInternal(0, item, false);
    }

    public boolean insert(int index, T item) {
        return insertInternal(index, item, false);
    }

    private boolean insertInternal(int index, T item, boolean append) {
        requireItem(item);
        synchronized (listLock) {
            int position = append ? size : index;
            if (position < 0 || position > size) {
                throw new IndexOutOfBoundsException();
            }

            int hash = hash(item);
            Stripe stripe = stripes[stripeIndex(hash)];
            synchronized (stripe) {
                if (find(stripe, hash, item) != null) {
                    return false;
                }
                if (size == Integer.MAX_VALUE) {
                    throw new IllegalStateException("List is too large");
                }

                Node successor = position == size ? null : nodeAt(position);
                Node node = new Node(item, hash);
                ensureCapacity(stripe);
                addToIndex(stripe, node);

                if (successor == null) {
                    node.previous = last;
                    if (last == null) {
                        first = node;
                    } else {
                        last.next = node;
                    }
                    last = node;
                } else {
                    node.next = successor;
                    node.previous = successor.previous;
                    if (successor.previous == null) {
                        first = node;
                    } else {
                        successor.previous.next = node;
                    }
                    successor.previous = node;
                }
                size++;
                return true;
            }
        }
    }

    public T get(int index) {
        synchronized (listLock) {
            checkIndex(index);
            return itemOf(nodeAt(index));
        }
    }

    public T set(int index, T item) {
        requireItem(item);
        synchronized (listLock) {
            checkIndex(index);
            Node node = nodeAt(index);
            int newHash = hash(item);
            int oldStripeIndex = stripeIndex(node.hash);
            int newStripeIndex = stripeIndex(newHash);
            Stripe oldStripe = stripes[oldStripeIndex];
            Stripe newStripe = stripes[newStripeIndex];
            Stripe lower = stripes[Math.min(oldStripeIndex, newStripeIndex)];
            Stripe upper = stripes[Math.max(oldStripeIndex, newStripeIndex)];

            synchronized (lower) {
                synchronized (upper) {
                    Node existing = find(newStripe, newHash, item);
                    if (existing != null && existing != node) {
                        throw new IllegalArgumentException("Duplicate item");
                    }

                    T previous = itemOf(node);
                    if (existing == node) {
                        node.item = item;
                        return previous;
                    }

                    if (oldStripe != newStripe) {
                        ensureCapacity(newStripe);
                    }
                    removeFromIndex(oldStripe, node);
                    node.item = item;
                    node.hash = newHash;
                    addToIndex(newStripe, node);
                    return previous;
                }
            }
        }
    }

    public T removeAt(int index) {
        synchronized (listLock) {
            checkIndex(index);
            Node node = nodeAt(index);
            Stripe stripe = stripes[stripeIndex(node.hash)];
            synchronized (stripe) {
                return unlink(stripe, node);
            }
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        int hash = hash(item);
        synchronized (listLock) {
            Stripe stripe = stripes[stripeIndex(hash)];
            synchronized (stripe) {
                Node node = find(stripe, hash, item);
                if (node == null) {
                    return false;
                }
                unlink(stripe, node);
                return true;
            }
        }
    }

    public T removeFirst() {
        synchronized (listLock) {
            if (first == null) {
                throw new IllegalStateException("List is empty");
            }
            Node node = first;
            Stripe stripe = stripes[stripeIndex(node.hash)];
            synchronized (stripe) {
                return unlink(stripe, node);
            }
        }
    }

    public T removeLast() {
        synchronized (listLock) {
            if (last == null) {
                throw new IllegalStateException("List is empty");
            }
            Node node = last;
            Stripe stripe = stripes[stripeIndex(node.hash)];
            synchronized (stripe) {
                return unlink(stripe, node);
            }
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        int hash = hash(item);
        Stripe stripe = stripes[stripeIndex(hash)];
        synchronized (stripe) {
            return find(stripe, hash, item) != null;
        }
    }

    public int size() {
        synchronized (listLock) {
            return size;
        }
    }

    public Object[] snapshot() {
        synchronized (listLock) {
            Object[] result = new Object[size];
            Node node = first;
            for (int i = 0; i < result.length; i++) {
                result[i] = node.item;
                node = node.next;
            }
            return result;
        }
    }

    private T unlink(Stripe stripe, Node node) {
        T result = itemOf(node);
        removeFromIndex(stripe, node);

        if (node.previous == null) {
            first = node.next;
        } else {
            node.previous.next = node.next;
        }
        if (node.next == null) {
            last = node.previous;
        } else {
            node.next.previous = node.previous;
        }
        node.previous = null;
        node.next = null;
        size--;
        return result;
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException();
        }
    }

    private Node nodeAt(int index) {
        if (index < size / 2) {
            Node node = first;
            for (int i = 0; i < index; i++) {
                node = node.next;
            }
            return node;
        }
        Node node = last;
        for (int i = size - 1; i > index; i--) {
            node = node.previous;
        }
        return node;
    }

    @SuppressWarnings("unchecked")
    private T itemOf(Node node) {
        return (T) node.item;
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private static int hash(Object item) {
        int hash = item.hashCode();
        return hash ^ (hash >>> 16);
    }

    private static int stripeIndex(int hash) {
        return hash & (STRIPE_COUNT - 1);
    }

    private static int bucketIndex(int hash, int length) {
        return (hash >>> 4) & (length - 1);
    }

    private static Node find(Stripe stripe, int hash, Object item) {
        Node node = stripe.buckets[bucketIndex(hash, stripe.buckets.length)];
        while (node != null) {
            if (node.hash == hash && item.equals(node.item)) {
                return node;
            }
            node = node.hashNext;
        }
        return null;
    }

    private static void ensureCapacity(Stripe stripe) {
        Node[] oldBuckets = stripe.buckets;
        int threshold = oldBuckets.length - (oldBuckets.length >>> 2);
        if (stripe.count < threshold || oldBuckets.length == MAX_BUCKETS) {
            return;
        }

        Node[] newBuckets = new Node[oldBuckets.length * 2];
        for (int i = 0; i < oldBuckets.length; i++) {
            Node node = oldBuckets[i];
            while (node != null) {
                Node next = node.hashNext;
                int bucket = bucketIndex(node.hash, newBuckets.length);
                node.hashNext = newBuckets[bucket];
                newBuckets[bucket] = node;
                node = next;
            }
        }
        stripe.buckets = newBuckets;
    }

    private static void addToIndex(Stripe stripe, Node node) {
        int bucket = bucketIndex(node.hash, stripe.buckets.length);
        node.hashNext = stripe.buckets[bucket];
        stripe.buckets[bucket] = node;
        stripe.count++;
    }

    private static void removeFromIndex(Stripe stripe, Node node) {
        int bucket = bucketIndex(node.hash, stripe.buckets.length);
        Node previous = null;
        Node current = stripe.buckets[bucket];
        while (current != null && current != node) {
            previous = current;
            current = current.hashNext;
        }
        if (current == null) {
            throw new IllegalStateException("Node missing from index");
        }
        if (previous == null) {
            stripe.buckets[bucket] = current.hashNext;
        } else {
            previous.hashNext = current.hashNext;
        }
        current.hashNext = null;
        stripe.count--;
    }
}
