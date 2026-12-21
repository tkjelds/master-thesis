import java.util.Arrays;
import java.util.function.BiConsumer;

@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    private static final int DEFAULT_SIZE = 16;
    private static final double LOAD_FACTOR = 0.75;

    private Stripe<K, V>[] stripes;
    private int capacity;

    @SuppressWarnings("unchecked")
    public MysteriousHashMap(int size) {
        this.capacity = calculateCapacity(size);
        this.stripes = new Stripe[DEFAULT_SIZE];
        for (int i = 0; i < DEFAULT_SIZE; i++) {
            stripes[i] = new Stripe<>(capacity);
        }
    }

    public MysteriousHashMap() {
        this(DEFAULT_SIZE);
    }

    private int calculateCapacity(int size) {
        return (int) Math.ceil(size / LOAD_FACTOR);
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    public V get(K key) {
        int hash = hash(key);
        return stripes[hash].get(key);
    }

    public V put(K key, V value) {
        int hash = hash(key);
        return stripes[hash].put(key, value);
    }

    public V remove(K key) {
        int hash = hash(key);
        return stripes[hash].remove(key);
    }

    public int size() {
        int size = 0;
        for (Stripe<K, V> stripe : stripes) {
            size += stripe.size();
        }
        return size;
    }

    public void forEach(BiConsumer<K, V> consumer) {
        for (Stripe<K, V> stripe : stripes) {
            stripe.forEach(consumer);
        }
    }

    private int hash(K key) {
        return Math.abs(key.hashCode() % DEFAULT_SIZE);
    }

    @SuppressWarnings("unchecked")
    private static class Stripe<K, V> {
        private Bucket[] buckets;
        private int size;

        public Stripe(int capacity) {
            this.buckets = new Bucket[capacity];
            for (int i = 0; i < capacity; i++) {
                buckets[i] = new Bucket();
            }
        }

        public boolean containsKey(K key) {
            return get(key) != null;
        }

        public V get(K key) {
            int index = getIndex(key);
            synchronized (buckets[index]) {
                return buckets[index].get(key);
            }
        }

        public V put(K key, V value) {
            int index = getIndex(key);
            return synchronousPut(index, key, value);
        }

        public V remove(K key) {
            int index = getIndex(key);
            return synchronousRemove(index, key);
        }

        public int size() {
            return size;
        }

        public void forEach(BiConsumer<K, V> consumer) {
            for (Bucket bucket : buckets) {
                synchronized (bucket) {
                    for (Entry entry : bucket.entries) {
                        if (entry != null) {
                            consumer.accept(entry.key, entry.value);
                        }
                    }
                }
            }
        }

        private int getIndex(K key) {
            return Math.abs(key.hashCode() % buckets.length);
        }

        @SuppressWarnings("unchecked")
        private synchronized V synchronousPut(int index, K key, V value) {
            if (buckets[index].size() >= buckets.length / 2) {
                resize(index);
            }
            return buckets[index].put(key, value);
        }

        @SuppressWarnings("unchecked")
        private synchronized V synchronousRemove(int index, K key) {
            V oldValue = null;
            for (Entry entry : buckets[index].entries) {
                if (entry != null && entry.key.equals(key)) {
                    oldValue = entry.value;
                    buckets[index].entries[Arrays.asList(buckets[index].entries).indexOf(entry)] = null;
                    size--;
                }
            }
            return oldValue;
        }

        @SuppressWarnings("unchecked")
        private void resize(int index) {
            Bucket[] oldBuckets = buckets;
            buckets = new Bucket[oldBuckets.length * 2];
            for (int i = 0; i < buckets.length; i++) {
                buckets[i] = new Bucket();
            }
            for (Entry entry : oldBuckets[index].entries) {
                if (entry != null) {
                    put(entry.key, entry.value);
                }
            }
        }

        @SuppressWarnings("unchecked")
        private static class Bucket {
            Entry[] entries = new Entry[16];
            int size;

            public int size() {
                return size;
            }

            @SuppressWarnings("unchecked")
            public V get(K key) {
                for (Entry entry : entries) {
                    if (entry != null && entry.key.equals(key)) {
                        return entry.value;
                    }
                }
                return null;
            }

            @SuppressWarnings("unchecked")
            public V put(K key, V value) {
                int index = Arrays.asList(entries).indexOf(null);
                if (index == -1) {
                    resize();
                    index = Arrays.asList(entries).indexOf(null);
                }
                Entry newEntry = new Entry(key, value);
                entries[index] = newEntry;
                size++;
                return null;
            }

            @SuppressWarnings("unchecked")
            public void resize() {
                Entry[] oldEntries = entries;
                entries = new Entry[oldEntries.length * 2];
                for (Entry entry : oldEntries) {
                    if (entry != null) {
                        put(entry.key, entry.value);
                    }
                }
            }

            @SuppressWarnings("unchecked")
            public void remove(K key) {
                for (int i = 0; i < entries.length; i++) {
                    if (entries[i] != null && entries[i].key.equals(key)) {
                        entries[i] = null;
                        size--;
                    }
                }
            }

            @SuppressWarnings("unchecked")
            private static class Entry {
                K key;
                V value;

                public Entry(K key, V value) {
                    this.key = key;
                    this.value = value;
                }
            }
        }
    }
}
