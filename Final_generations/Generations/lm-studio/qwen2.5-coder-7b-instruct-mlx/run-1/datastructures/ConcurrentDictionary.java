@ConcurrentDictionary.ThreadSafe
public class ConcurrentDictionary {
    @interface ThreadSafe {}

    private final int capacity;
    private final Entry[] entries;
    private int size;

    public ConcurrentDictionary(int capacity) {
        this.capacity = capacity;
        this.entries = new Entry[capacity];
    }

    public boolean put(String key, String value) {
        synchronized (this) {
            if (size >= capacity) {
                return false;
            }
            int index = hash(key);
            if (entries[index] == null) {
                entries[index] = new Entry(key, value);
            } else {
                while (entries[index] != null) {
                    try {
                        this.wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
                entries[index] = new Entry(key, value);
            }
            size++;
            notifyAll();
            return true;
        }
    }

    public String get(String key) {
        synchronized (this) {
            int index = hash(key);
            while (entries[index] != null && !entries[index].key.equals(key)) {
                try {
                    this.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
            if (entries[index] == null) {
                return null;
            } else {
                notifyAll();
                return entries[index].value;
            }
        }
    }

    public boolean remove(String key) {
        synchronized (this) {
            int index = hash(key);
            while (entries[index] != null && !entries[index].key.equals(key)) {
                try {
                    this.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            if (entries[index] == null) {
                return false;
            } else {
                entries[index] = null;
                size--;
                notifyAll();
                return true;
            }
        }
    }

    private int hash(String key) {
        return Math.abs(key.hashCode()) % capacity;
    }

    private static class Entry {
        final String key;
        final String value;

        Entry(String key, String value) {
            this.key = key;
            this.value = value;
        }
    }
}
