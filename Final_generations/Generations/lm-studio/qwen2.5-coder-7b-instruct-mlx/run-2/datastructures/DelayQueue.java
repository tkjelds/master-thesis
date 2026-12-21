import java.util.concurrent.TimeUnit;

@DelayQueue.ThreadSafe
public class DelayQueue<T> {
    @interface ThreadSafe {}

    private static class Node<E> {
        E item;
        long expireTime;

        public Node(E item, long delay, TimeUnit unit) {
            this.item = item;
            this.expireTime = System.currentTimeMillis() + unit.toMillis(delay);
        }
    }

    private final Object lock = new Object();
    private Node<T> head;
    private Node<T> last;
    private int size = 0;

    public void put(T item, long delay, TimeUnit unit) throws InterruptedException {
        if (item == null) throw new NullPointerException();
        Node<T> node = new Node<>(item, delay, unit);
        synchronized (lock) {
            if (last == null || last.expireTime <= node.expireTime) {
                last = node;
            }
            if (head == null || head.expireTime >= node.expireTime) {
                head = node;
            } else {
                Node<T> current = head;
                while (current.next != null && current.next.expireTime < node.expireTime) {
                    current = current.next;
                }
                Node<T> next = current.next;
                current.next = node;
                node.next = next;
            }
            size++;
            lock.notifyAll();
        }
    }

    public T take() throws InterruptedException {
        synchronized (lock) {
            while (head == null || head.expireTime > System.currentTimeMillis()) {
                lock.wait();
            }
            T item = head.item;
            head = head.next;
            size--;
            return item;
        }
    }

    public boolean offer(T item, long delay, TimeUnit unit) {
        if (item == null) throw new NullPointerException();
        Node<T> node = new Node<>(item, delay, unit);
        synchronized (lock) {
            if (last == null || last.expireTime <= node.expireTime) {
                last = node;
            }
            if (head == null || head.expireTime >= node.expireTime) {
                head = node;
            } else {
                Node<T> current = head;
                while (current.next != null && current.next.expireTime < node.expireTime) {
                    current = current.next;
                }
                Node<T> next = current.next;
                current.next = node;
                node.next = next;
            }
            size++;
            return true;
        }
    }

    public T poll() {
        synchronized (lock) {
            if (head == null) return null;
            T item = head.item;
            head = head.next;
            size--;
            return item;
        }
    }

    public int remainingCapacity() {
        return Integer.MAX_VALUE;
    }

    public boolean contains(Object o) {
        synchronized (lock) {
            Node<T> current = head;
            while (current != null) {
                if (current.item.equals(o)) return true;
                current = current.next;
            }
            return false;
        }
    }

    public void clear() {
        synchronized (lock) {
            head = null;
            last = null;
            size = 0;
        }
    }

    public int size() {
        synchronized (lock) {
            return size;
        }
    }

    public boolean isEmpty() {
        synchronized (lock) {
            return size == 0;
        }
    }

    public static void main(String[] args) {
        DelayQueue<String> queue = new DelayQueue<>();
        try {
            queue.put("Item1", 200, TimeUnit.MILLISECONDS);
            queue.put("Item2", 500, TimeUnit.MILLISECONDS);
            System.out.println(queue.take()); // Item1
            System.out.println(queue.take()); // Item2
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
    }
}
