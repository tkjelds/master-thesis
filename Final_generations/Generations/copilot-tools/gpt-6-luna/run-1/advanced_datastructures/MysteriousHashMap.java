@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    @FunctionalInterface
    public interface BiConsumer<K, V> {
        void accept(K key, V value);
    }

    private static final int STRIPE_COUNT = 16;
    private static final int STRIPE_BITS = 4;
    private static final int INITIAL_CAPACITY = 4;
    private static final int MAX_CAPACITY = 1 << 30;

    private static final class Entry<K, V> {
        final K key;
        final V value;
        final Entry<K, V> next;

        Entry(K key, V value, Entry<K, V> next) {
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    private static final class Stripe<K, V> {
        volatile Entry<K, V>[] buckets;
        long size;

        Stripe(Entry<K, V>[] buckets) {
            this.buckets = buckets;
        }
    }

    private final Stripe<K, V>[] stripes;

    @SuppressWarnings("unchecked")
    public MysteriousHashMap() {
        stripes = (Stripe<K, V>[]) new Stripe[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<K, V>(newEntryArray(INITIAL_CAPACITY));
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);
        int hash = spread(key);
        Stripe<K, V> stripe = stripes[hash & (STRIPE_COUNT - 1)];
        Entry<K, V>[] table = stripe.buckets;
        Entry<K, V> entry = table[bucketIndex(hash, table.length)];
        while (entry != null) {
            if (key.equals(entry.key)) {
                return true;
            }
            entry = entry.next;
        }
        return false;
    }

    public V get(K key) {
        requireKey(key);
        int hash = spread(key);
        Stripe<K, V> stripe = stripes[hash & (STRIPE_COUNT - 1)];
        Entry<K, V>[] table = stripe.buckets;
        Entry<K, V> entry = table[bucketIndex(hash, table.length)];
        while (entry != null) {
            if (key.equals(entry.key)) {
                return entry.value;
            }
            entry = entry.next;
        }
        return null;
    }

    public V put(K key, V value) {
        requireKey(key);
        if (value == null) {
            throw new NullPointerException();
        }

        int hash = spread(key);
        Stripe<K, V> stripe = stripes[hash & (STRIPE_COUNT - 1)];
        synchronized (stripe) {
            Entry<K, V>[] table = stripe.buckets;
            int index = bucketIndex(hash, table.length);
            Entry<K, V> head = table[index];
            int prefixLength = 0;
            Entry<K, V> match = head;

            while (match != null && !key.equals(match.key)) {
                prefixLength++;
                match = match.next;
            }

            Entry<K, V> replacement;
            V oldValue = null;
            if (match != null) {
                oldValue = match.value;
                Entry<K, V>[] prefix = newEntryArray(prefixLength);
                Entry<K, V> current = head;
                for (int i = 0; i < prefixLength; i++) {
                    prefix[i] = current;
                    current = current.next;
                }
                replacement = new Entry<K, V>(match.key, value, match.next);
                for (int i = prefixLength - 1; i >= 0; i--) {
                    replacement = new Entry<K, V>(
                            prefix[i].key, prefix[i].value, replacement);
                }
            } else {
                replacement = new Entry<K, V>(key, value, head);
                stripe.size++;
            }

            Entry<K, V>[] updated = copyTable(table);
            updated[index] = replacement;

            if (match == null
                    && table.length < MAX_CAPACITY
                    && stripe.size > table.length - (table.length >>> 2)) {
                updated = resize(updated, table.length << 1);
            }

            stripe.buckets = updated;
            return oldValue;
        }
    }

    public V remove(K key) {
        requireKey(key);
        int hash = spread(key);
        Stripe<K, V> stripe = stripes[hash & (STRIPE_COUNT - 1)];
        synchronized (stripe) {
            Entry<K, V>[] table = stripe.buckets;
            int index = bucketIndex(hash, table.length);
            Entry<K, V> head = table[index];
            int prefixLength = 0;
            Entry<K, V> match = head;

            while (match != null && !key.equals(match.key)) {
                prefixLength++;
                match = match.next;
            }
            if (match == null) {
                return null;
            }

            Entry<K, V>[] prefix = newEntryArray(prefixLength);
            Entry<K, V> current = head;
            for (int i = 0; i < prefixLength; i++) {
                prefix[i] = current;
                current = current.next;
            }

            Entry<K, V> replacement = match.next;
            for (int i = prefixLength - 1; i >= 0; i--) {
                replacement = new Entry<K, V>(
                        prefix[i].key, prefix[i].value, replacement);
            }

            Entry<K, V>[] updated = copyTable(table);
            updated[index] = replacement;
            stripe.size--;
            stripe.buckets = updated;
            return match.value;
        }
    }

    public int size() {
        return sizeWhileLocked(0);
    }

    private int sizeWhileLocked(int stripeIndex) {
        if (stripeIndex == stripes.length) {
            long total = 0;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].size;
            }
            return total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
        }
        synchronized (stripes[stripeIndex]) {
            return sizeWhileLocked(stripeIndex + 1);
        }
    }

    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException();
        }
        for (int i = 0; i < stripes.length; i++) {
            Entry<K, V>[] table = stripes[i].buckets;
            for (int bucket = 0; bucket < table.length; bucket++) {
                Entry<K, V> entry = table[bucket];
                while (entry != null) {
                    consumer.accept(entry.key, entry.value);
                    entry = entry.next;
                }
            }
        }
    }

    private static int spread(Object key) {
        int hash = key.hashCode();
        return hash ^ (hash >>> 16);
    }

    private static int bucketIndex(int hash, int capacity) {
        return (hash >>> STRIPE_BITS) & (capacity - 1);
    }

    private static void requireKey(Object key) {
        if (key == null) {
            throw new NullPointerException();
        }
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Entry<K, V>[] newEntryArray(int capacity) {
        return (Entry<K, V>[]) new Entry[capacity];
    }

    private static <K, V> Entry<K, V>[] copyTable(Entry<K, V>[] table) {
        Entry<K, V>[] copy = newEntryArray(table.length);
        for (int i = 0; i < table.length; i++) {
            copy[i] = table[i];
        }
        return copy;
    }

    private static <K, V> Entry<K, V>[] resize(
            Entry<K, V>[] table, int newCapacity) {
        Entry<K, V>[] resized = newEntryArray(newCapacity);
        for (int i = 0; i < table.length; i++) {
            Entry<K, V> entry = table[i];
            while (entry != null) {
                int index = bucketIndex(spread(entry.key), newCapacity);
                resized[index] = new Entry<K, V>(
                        entry.key, entry.value, resized[index]);
                entry = entry.next;
            }
        }
        return resized;
    }
}
