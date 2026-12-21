@ConcurrentMap.ThreadSafe
public class ConcurrentMap<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;
    private static final int INITIAL_BUCKETS = 16;
    private static final int MAX_BUCKETS = 1 << 28;

    private static final class Entry {
        final int hash;
        final Object key;
        Object value;
        Entry next;

        Entry(int hash, Object key, Object value, Entry next) {
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    private static final class Stripe {
        Entry[] buckets = new Entry[INITIAL_BUCKETS];
        long count;
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentMap() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    /*
     * Null keys and values are not supported. Keys must obey the usual
     * equals/hashCode contract and must not change in ways that affect it
     * while stored. Equality methods must not reenter this map.
     *
     * Ordinary operations lock only one stripe. size, isEmpty, and clear
     * acquire all stripes in a fixed order and are linearizable. Monitor
     * acquisition may block; no fairness guarantee is made.
     */

    private static int hash(Object key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private static void requireValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    private Stripe stripeFor(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static int bucketFor(int hash, int length) {
        return (hash >>> 4) & (length - 1);
    }

    private static Entry find(Stripe stripe, int hash, Object key) {
        int bucket = bucketFor(hash, stripe.buckets.length);
        for (Entry e = stripe.buckets[bucket]; e != null; e = e.next) {
            if (e.hash == hash && (e.key == key || key.equals(e.key))) {
                return e;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private V asValue(Object value) {
        return (V) value;
    }

    private static void growIfNeeded(Stripe stripe) {
        Entry[] old = stripe.buckets;
        if (old.length == MAX_BUCKETS ||
                stripe.count + 1 <= old.length - old.length / 4) {
            return;
        }

        Entry[] replacement = new Entry[old.length * 2];
        for (int i = 0; i < old.length; i++) {
            Entry e = old[i];
            while (e != null) {
                Entry next = e.next;
                int bucket = bucketFor(e.hash, replacement.length);
                e.next = replacement[bucket];
                replacement[bucket] = e;
                e = next;
            }
        }
        stripe.buckets = replacement;
    }

    private static void insert(Stripe stripe, int hash, Object key, Object value) {
        Entry entry = new Entry(hash, key, value, null);
        growIfNeeded(stripe);
        int bucket = bucketFor(hash, stripe.buckets.length);
        entry.next = stripe.buckets[bucket];
        stripe.buckets[bucket] = entry;
        stripe.count++;
    }

    public V get(Object key) {
        int h = hash(key);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            Entry e = find(stripe, h, key);
            return e == null ? null : asValue(e.value);
        }
    }

    public boolean containsKey(Object key) {
        int h = hash(key);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            return find(stripe, h, key) != null;
        }
    }

    public V put(K key, V value) {
        int h = hash(key);
        requireValue(value);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            Entry e = find(stripe, h, key);
            if (e != null) {
                V old = asValue(e.value);
                e.value = value;
                return old;
            }
            insert(stripe, h, key, value);
            return null;
        }
    }

    public V putIfAbsent(K key, V value) {
        int h = hash(key);
        requireValue(value);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            Entry e = find(stripe, h, key);
            if (e != null) {
                return asValue(e.value);
            }
            insert(stripe, h, key, value);
            return null;
        }
    }

    public V remove(Object key) {
        int h = hash(key);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            int bucket = bucketFor(h, stripe.buckets.length);
            Entry previous = null;
            Entry e = stripe.buckets[bucket];
            while (e != null) {
                if (e.hash == h && (e.key == key || key.equals(e.key))) {
                    if (previous == null) {
                        stripe.buckets[bucket] = e.next;
                    } else {
                        previous.next = e.next;
                    }
                    stripe.count--;
                    return asValue(e.value);
                }
                previous = e;
                e = e.next;
            }
            return null;
        }
    }

    public boolean remove(Object key, Object value) {
        int h = hash(key);
        requireValue(value);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            int bucket = bucketFor(h, stripe.buckets.length);
            Entry previous = null;
            Entry e = stripe.buckets[bucket];
            while (e != null) {
                if (e.hash == h && (e.key == key || key.equals(e.key))) {
                    if (!value.equals(e.value)) {
                        return false;
                    }
                    if (previous == null) {
                        stripe.buckets[bucket] = e.next;
                    } else {
                        previous.next = e.next;
                    }
                    stripe.count--;
                    return true;
                }
                previous = e;
                e = e.next;
            }
            return false;
        }
    }

    public V replace(K key, V value) {
        int h = hash(key);
        requireValue(value);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            Entry e = find(stripe, h, key);
            if (e == null) {
                return null;
            }
            V old = asValue(e.value);
            e.value = value;
            return old;
        }
    }

    public boolean replace(K key, V oldValue, V newValue) {
        int h = hash(key);
        requireValue(oldValue);
        requireValue(newValue);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            Entry e = find(stripe, h, key);
            if (e == null || !oldValue.equals(e.value)) {
                return false;
            }
            e.value = newValue;
            return true;
        }
    }

    /*
     * Acquires every stripe in ascending order. At the base case all locks
     * are held, so the count or clearing operation is a single snapshot.
     */
    private int allStripes(int index, boolean clear) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return allStripes(index + 1, clear);
            }
        }

        int total = 0;
        for (int i = 0; i < stripes.length; i++) {
            Stripe stripe = stripes[i];
            if (stripe.count >= Integer.MAX_VALUE - total) {
                total = Integer.MAX_VALUE;
            } else {
                total += (int) stripe.count;
            }

            if (clear) {
                for (int j = 0; j < stripe.buckets.length; j++) {
                    stripe.buckets[j] = null;
                }
                stripe.count = 0;
            }
        }
        return total;
    }

    /* Returns Integer.MAX_VALUE if the number of mappings exceeds it. */
    public int size() {
        return allStripes(0, false);
    }

    public boolean isEmpty() {
        return allStripes(0, false) == 0;
    }

    public void clear() {
        allStripes(0, true);
    }
}
