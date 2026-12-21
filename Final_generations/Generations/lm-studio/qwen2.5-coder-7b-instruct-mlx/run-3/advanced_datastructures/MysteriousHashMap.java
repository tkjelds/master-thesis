import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.function.BiConsumer;

@Entry.ThreadSafe
class Entry<K, V> {
    @interface ThreadSafe {}

    final K key;
    final V value;

    public Entry(K key, V value) {
        this.key = key;
        this.value = value;
    }

    public K getKey() {
        return key;
    }

    public V getValue() {
        return value;
    }
}

@Bucket.ThreadSafe
class Bucket<K, V> {
    @interface ThreadSafe {}

    private final Entry<K, V>[] entries;

    @SuppressWarnings("unchecked")
    public Bucket(int capacity) {
        this.entries = new Entry[capacity];
    }

    public List<Entry<K, V>> getEntries() {
        return Arrays.stream(entries).filter(e -> e != null).collect(Collectors.toList());
    }

    public boolean containsKey(K key) {
        return Arrays.stream(entries).anyMatch(e -> e.getKey().equals(key));
    }

    public V get(K key) {
        for (Entry<K, V> entry : entries) {
            if (entry != null && entry.getKey().equals(key)) {
                return entry.getValue();
            }
        }
        return null;
    }

    public boolean put(K key, V value) {
        for (int i = 0; i < entries.length; i++) {
            if (entries[i] == null || !entries[i].getKey().equals(key)) {
                entries[i] = new Entry<>(key, value);
                return true;
            }
        }
        return false; // Resize needed
    }

    public boolean remove(K key) {
        for (int i = 0; i < entries.length; i++) {
            if (entries[i] != null && entries[i].getKey().equals(key)) {
                entries[i] = null;
                return true;
            }
        }
        return false;
    }

    public boolean isFull() {
        for (Entry<K, V> entry : entries) {
            if (entry == null) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    public Bucket<K, V> resize() {
        int newCapacity = entries.length * 2;
        Entry<K, V>[] newEntries = new Entry[newCapacity];
        System.arraycopy(entries, 0, newEntries, 0, entries.length);
        for (int i = entries.length; i < newCapacity; i++) {
            newEntries[i] = null;
        }
        return new Bucket<>(newCapacity);
    }

    @Override
    public String toString() {
        return Arrays.toString(entries);
    }
}

@Stripe.ThreadSafe
class Stripe<K, V> {
    @interface ThreadSafe {}

    private final Object lock = new Object();
    private Bucket<K, V> bucket;

    public Stripe(int initialCapacity) {
        this.bucket = new Bucket<>(initialCapacity);
    }

    public boolean containsKey(K key) {
        return bucket.containsKey(key);
    }

    public V get(K key) {
        return bucket.get(key);
    }

    public boolean put(K key, V value) {
        synchronized (lock) {
            if (!bucket.isFull()) {
                return bucket.put(key, value);
            } else {
                Bucket<K, V> newBucket = bucket.resize();
                return putAfterResize(key, value, newBucket);
            }
        }
    }

    private boolean putAfterResize(K key, V value, Bucket<K, V> newBucket) {
        synchronized (lock) {
            bucket = newBucket;
            return bucket.put(key, value);
        }
    }

    public boolean remove(K key) {
        synchronized (lock) {
            return bucket.remove(key);
        }
    }

    public int size() {
        synchronized (lock) {
            return bucket.getEntries().size();
        }
    }

    public void forEach(BiConsumer<K, V> consumer) {
        synchronized (lock) {
            bucket.getEntries().forEach(entry -> consumer.accept(entry.getKey(), entry.getValue()));
        }
    }

    @Override
    public String toString() {
        return bucket.toString();
    }
}

@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    private final Stripe<K, V>[] stripes;
    private static final int DEFAULT_INITIAL_CAPACITY = 16;

    @SuppressWarnings("unchecked")
    public MysteriousHashMap() {
        this.stripes = new Stripe[DEFAULT_INITIAL_CAPACITY];
        for (int i = 0; i < DEFAULT_INITIAL_CAPACITY; i++) {
            stripes[i] = new Stripe<>(DEFAULT_INITIAL_CAPACITY);
        }
    }

    @SuppressWarnings("unchecked")
    public MysteriousHashMap(int initialCapacity) {
        if (initialCapacity < 1) {
            throw new IllegalArgumentException("Initial capacity must be greater than 0");
        }
        this.stripes = new Stripe[initialCapacity];
        for (int i = 0; i < initialCapacity; i++) {
            stripes[i] = new Stripe<>(initialCapacity);
        }
    }

    public boolean containsKey(K key) {
        int index = getStripeIndex(key);
        return stripes[index].containsKey(key);
    }

    public V get(K key) {
        int index = getStripeIndex(key);
        return stripes[index].get(key);
    }

    public V put(K key, V value) {
        int index = getStripeIndex(key);
        return stripes[index].put(key, value);
    }

    public V remove(K key) {
        int index = getStripeIndex(key);
        return stripes[index].remove(key);
    }

    public int size() {
        return Arrays.stream(stripes).mapToInt(Stripe::size).sum();
    }

    public void forEach(BiConsumer<K, V> consumer) {
        for (Stripe<K, V> stripe : stripes) {
            stripe.forEach(consumer);
        }
    }

    private int getStripeIndex(K key) {
        return Math.abs(key.hashCode() % stripes.length);
    }

    @Override
    public String toString() {
        return Arrays.toString(stripes);
    }
}
