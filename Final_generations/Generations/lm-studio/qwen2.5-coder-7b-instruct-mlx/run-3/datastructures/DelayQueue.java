import java.util.LinkedList;
import java.util.Queue;

@DelayQueue.ThreadSafe
public class DelayQueue<T> {
    @interface ThreadSafe {}

    private final Queue<Entry<T>> queue = new LinkedList<>();
    private long currentTime = 0;

    public void put(T element, long delay) throws InterruptedException {
        if (element == null) throw new NullPointerException();
        synchronized (queue) {
            while (true) {
                if (currentTime + delay > System.currentTimeMillis()) {
                    queue.add(new Entry<>(element, currentTime + delay));
                    currentTime = System.currentTimeMillis();
                    wait(delay);
                    break;
                } else {
                    currentTime = System.currentTimeMillis();
                    notifyAll();
                }
            }
        }
    }

    public T take() throws InterruptedException {
        synchronized (queue) {
            while (true) {
                if (!queue.isEmpty()) {
                    Entry<T> entry = queue.poll();
                    notifyAll();
                    return entry.element;
                } else {
                    wait();
                }
            }
        }
    }

    private static class Entry<T> {
        final T element;
        final long expireTime;

        Entry(T element, long expireTime) {
            this.element = element;
            this.expireTime = expireTime;
        }
    }

    public static void main(String[] args) {
        DelayQueue<String> delayQueue = new DelayQueue<>();
        try {
            delayQueue.put("Delay 1", 2000);
            delayQueue.put("Delay 2", 1000);
            String first = delayQueue.take();
            System.out.println("First: " + first);
            String second = delayQueue.take();
            System.out.println("Second: " + second);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
