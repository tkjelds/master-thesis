@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    public interface BiConsumer<K, V> {
        void accept(K key, V value);
    }

    private static final int STRIPE_COUNT = 16;
    private static final int INITIAL_CAPACITY = 16;

    private final Stripe<K, V>[] stripes;

    @SuppressWarnings("unchecked")
    public MysteriousHashMap() {
        stripes = (Stripe<K, V>[]) new Stripe[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<K, V>();
        }
    }

    public boolean containsKey(K key) {
        int hash = hash(key);
        Stripe<K, V> stripe = stripeFor(hash);
        Entry<K, V>[] table = stripe.buckets;
        return find(table[bucketIndex(hash, table.length)], key, hash) != null;
    }

    public V get(K key) {
        int hash = hash(key);
        Stripe<K, V> stripe = stripeFor(hash);
        Entry<K, V>[] table = stripe.buckets;
        Entry<K, V> entry = find(table[bucketIndex(hash, table.length)], key, hash);
        return entry == null ? null : entry.value;
    }

    public V put(K key, V value) {
        if (value == null) {
            throw new NullPointerException();
        }

        int hash = hash(key);
        Stripe<K, V> stripe = stripeFor(hash);

        synchronized (stripe) {
            Entry<K, V>[] table = stripe.buckets;
            int index = bucketIndex(hash, table.length);
            Entry<K, V> head = table[index];
            Entry<K, V> existing = find(head, key, hash);

            if (existing != null) {
                Entry<K, V>[] updated = table.clone();
                updated[index] = replace(head, existing, key, value);
                stripe.buckets = updated;
                return existing.value;
            }

            Entry<K, V>[] updated = table.clone();
            updated[index] = new Entry<K, V>(hash, key, value, head);

            if (stripe.size + 1 > table.length - (table.length >>> 2)
                    && table.length < (1 << 30)) {
                updated = resize(updated);
            }

            stripe.size++;
            stripe.buckets = updated;
            return null;
        }
    }

    public V remove(K key) {
        int hash = hash(key);
        Stripe<K, V> stripe = stripeFor(hash);

        synchronized (stripe) {
            Entry<K, V>[] table = stripe.buckets;
            int index = bucketIndex(hash, table.length);
            Entry<K, V> head = table[index];
            Entry<K, V> existing = find(head, key, hash);

            if (existing == null) {
                return null;
            }

            Entry<K, V>[] updated = table.clone();
            updated[index] = removeEntry(head, existing);
            stripe.size--;
            stripe.buckets = updated;
            return existing.value;
        }
    }

    public int size() {
        return sizeWithLocks(0);
    }

    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException();
        }

        for (int i = 0; i < stripes.length; i++) {
            Entry<K, V>[] table = stripes[i].buckets;
            for (int j = 0; j < table.length; j++) {
                for (Entry<K, V> entry = table[j]; entry != null; entry = entry.next) {
                    consumer.accept(entry.key, entry.value);
                }
            }
        }
    }

    private int sizeWithLocks(int index) {
        if (index == stripes.length) {
            return 0;
        }

        synchronized (stripes[index]) {
            return stripes[index].size + sizeWithLocks(index + 1);
        }
    }

    private int hash(K key) {
        if (key == null) {
            throw new NullPointerException();
        }
        int value = key.hashCode();
        return value ^ (value >>> 16);
    }

    private Stripe<K, V> stripeFor(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private int bucketIndex(int hash, int capacity) {
        return (hash >>> 4) & (capacity - 1);
    }

    private Entry<K, V> find(Entry<K, V> head, K key, int hash) {
        for (Entry<K, V> entry = head; entry != null; entry = entry.next) {
            if (entry.hash == hash && key.equals(entry.key)) {
                return entry;
            }
        }
        return null;
    }

    private Entry<K, V> replace(Entry<K, V> head, Entry<K, V> target, K key, V value) {
        Entry<K, V> prefix = null;
        for (Entry<K, V> entry = head; entry != target; entry = entry.next) {
            prefix = new Entry<K, V>(entry.hash, entry.key, entry.value, prefix);
        }

        Entry<K, V> result = new Entry<K, V>(target.hash, key, value, target.next);
        while (prefix != null) {
            result = new Entry<K, V>(prefix.hash, prefix.key, prefix.value, result);
            prefix = prefix.next;
        }
        return result;
    }

    private Entry<K, V> removeEntry(Entry<K, V> head, Entry<K, V> target) {
        Entry<K, V> prefix = null;
        for (Entry<K, V> entry = head; entry != target; entry = entry.next) {
            prefix = new Entry<K, V>(entry.hash, entry.key, entry.value, prefix);
        }

        Entry<K, V> result = target.next;
        while (prefix != null) {
            result = new Entry<K, V>(prefix.hash, prefix.key, prefix.value, result);
            prefix = prefix.next;
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private Entry<K, V>[] resize(Entry<K, V>[] table) {
        Entry<K, V>[] expanded = (Entry<K, V>[]) new Entry[table.length << 1];
        for (int i = 0; i < table.length; i++) {
            for (Entry<K, V> entry = table[i]; entry != null; entry = entry.next) {
                int index = bucketIndex(entry.hash, expanded.length);
                expanded[index] = new Entry<K, V>(
                        entry.hash, entry.key, entry.value, expanded[index]);
            }
        }
        return expanded;
    }

    private static final class Stripe<K, V> {
        private volatile Entry<K, V>[] buckets;
        private int size;

        @SuppressWarnings("unchecked")
        private Stripe() {
            buckets = (Entry<K, V>[]) new Entry[INITIAL_CAPACITY];
        }
    }

    private static final class Entry<K, V> {
        private final int hash;
        private final K key;
        private final V value;
        private final Entry<K, V> next;

        private Entry(int hash, K key, V value, Entry<K, V> next) {
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }
}
