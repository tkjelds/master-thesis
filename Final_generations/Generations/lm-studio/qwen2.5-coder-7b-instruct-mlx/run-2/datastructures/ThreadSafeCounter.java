@ThreadSafeCounter.ThreadSafe
public class ThreadSafeCounter {
    @interface ThreadSafe {}

    private int count;

    public synchronized void increment() {
        count++;
    }

    public synchronized int getCount() {
        return count;
    }
}
