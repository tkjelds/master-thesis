@ConcurrentDictionary.ThreadSafe
public class ConcurrentDictionary {
    @interface ThreadSafe {}


    private final Object lock = new Object();
    private final Entry head;

    public ConcurrentDictionary() {
        this.head = new Entry(null, null);
    }

    public void put(String key, String value) {
        synchronized (lock) {
            Entry entry = head;
            while (entry.next != null) {
                if (entry.key.equals(key)) {
                    entry.value = value;
                    return;
                }
                entry = entry.next;
            }
            entry.next = new Entry(key, value);
        }
    }

    public String get(String key) {
        synchronized (lock) {
            Entry entry = head;
            while (entry.next != null) {
                if (entry.key.equals(key)) {
                    return entry.value;
                }
                entry = entry.next;
            }
            return null;
        }
    }

    public boolean remove(String key) {
        synchronized (lock) {
            Entry entry = head;
            while (entry.next != null) {
                if (entry.next.key.equals(key)) {
                    entry.next = entry.next.next;
                    return true;
                }
                entry = entry.next;
            }
            return false;
        }
    }

    private static class Entry {
        String key;
        String value;
        Entry next;

        Entry(String key, String value) {
            this.key = key;
            this.value = value;
        }
    }
}
