@ConcurrentDictionary.ThreadSafe
public final class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;
    private static final int INITIAL_CAPACITY = 8;
    private static final int MAX_CAPACITY = 1 << 30;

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
        Entry[] table = new Entry[INITIAL_CAPACITY];
        int size;
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentDictionary() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    // Keys and values must be non-null. Keys must retain stable hashCode and
    // equals behavior while stored, and those methods must not reenter this map.
    private int hash(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private Stripe stripeFor(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private int bucketFor(int hash, int length) {
        return (hash >>> 4) & (length - 1);
    }

    @SuppressWarnings("unchecked")
    private V valueOf(Object value) {
        return (V) value;
    }

    public V get(K key) {
        int hash = hash(key);
        Stripe stripe = stripeFor(hash);
        synchronized (stripe) {
            Entry entry = stripe.table[bucketFor(hash, stripe.table.length)];
            while (entry != null) {
                if (entry.hash == hash && (entry.key == key || key.equals(entry.key))) {
                    return valueOf(entry.value);
                }
                entry = entry.next;
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    // Returns the previous value, or null if the key was absent.
    public V put(K key, V value) {
        int hash = hash(key);
        if (value == null) {
            throw new NullPointerException("value");
        }
        Stripe stripe = stripeFor(hash);
        synchronized (stripe) {
            int bucket = bucketFor(hash, stripe.table.length);
            for (Entry entry = stripe.table[bucket]; entry != null; entry = entry.next) {
                if (entry.hash == hash && (entry.key == key || key.equals(entry.key))) {
                    V previous = valueOf(entry.value);
                    entry.value = value;
                    return previous;
                }
            }

            if (stripe.size == 2147483647) {
                throw new IllegalStateException("stripe is too large");
            }
            if (stripe.table.length < MAX_CAPACITY
                    && stripe.size >= stripe.table.length - (stripe.table.length >>> 2)) {
                resize(stripe);
                bucket = bucketFor(hash, stripe.table.length);
            }
            stripe.table[bucket] = new Entry(hash, key, value, stripe.table[bucket]);
            stripe.size++;
            return null;
        }
    }

    // Returns the removed value, or null if the key was absent.
    public V remove(K key) {
        int hash = hash(key);
        Stripe stripe = stripeFor(hash);
        synchronized (stripe) {
            int bucket = bucketFor(hash, stripe.table.length);
            Entry previous = null;
            Entry entry = stripe.table[bucket];
            while (entry != null) {
                if (entry.hash == hash && (entry.key == key || key.equals(entry.key))) {
                    if (previous == null) {
                        stripe.table[bucket] = entry.next;
                    } else {
                        previous.next = entry.next;
                    }
                    stripe.size--;
                    return valueOf(entry.value);
                }
                previous = entry;
                entry = entry.next;
            }
            return null;
        }
    }

    private void resize(Stripe stripe) {
        Entry[] oldTable = stripe.table;
        Entry[] newTable = new Entry[oldTable.length << 1];
        for (int i = 0; i < oldTable.length; i++) {
            Entry entry = oldTable[i];
            while (entry != null) {
                Entry next = entry.next;
                int bucket = bucketFor(entry.hash, newTable.length);
                entry.next = newTable[bucket];
                newTable[bucket] = entry;
                entry = next;
            }
        }
        stripe.table = newTable;
    }

    // Aggregate operations acquire stripes in a fixed order for an exact result.
    public long size() {
        return sizeLocked(0);
    }

    private long sizeLocked(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].size;
            }
            return total;
        }
        synchronized (stripes[index]) {
            return sizeLocked(index + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearLocked(0);
    }

    private void clearLocked(int index) {
        if (index == stripes.length) {
            for (int i = 0; i < stripes.length; i++) {
                Stripe stripe = stripes[i];
                for (int j = 0; j < stripe.table.length; j++) {
                    stripe.table[j] = null;
                }
                stripe.size = 0;
            }
            return;
        }
        synchronized (stripes[index]) {
            clearLocked(index + 1);
        }
    }

    // Each row contains a key and its value from one point-in-time snapshot.
    public Object[][] snapshot() {
        return snapshotLocked(0);
    }

    private Object[][] snapshotLocked(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].size;
            }
            if (total > 2147483647) {
                throw new IllegalStateException("snapshot is too large");
            }
            Object[][] result = new Object[(int) total][2];
            int position = 0;
            for (int i = 0; i < stripes.length; i++) {
                Entry[] table = stripes[i].table;
                for (int j = 0; j < table.length; j++) {
                    for (Entry entry = table[j]; entry != null; entry = entry.next) {
                        result[position][0] = entry.key;
                        result[position][1] = entry.value;
                        position++;
                    }
                }
            }
            return result;
        }
        synchronized (stripes[index]) {
            return snapshotLocked(index + 1);
        }
    }
}
