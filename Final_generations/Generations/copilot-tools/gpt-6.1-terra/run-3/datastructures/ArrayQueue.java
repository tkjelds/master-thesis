@ArrayQueue.ThreadSafe
public final class ArrayQueue<E> {
    @interface ThreadSafe {}

    private final Object[] elements;
    private final Object producerLock = new Object();
    private final Object consumerLock = new Object();
    private final Object stateLock = new Object();

    private int head;
    private int tail;
    private int count;

    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        elements = new Object[capacity];
    }

    public int capacity() {
        return elements.length;
    }

    public int size() {
        synchronized (stateLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        synchronized (stateLock) {
            return count == 0;
        }
    }

    public boolean offer(E element) {
        if (element == null) {
            throw new NullPointerException("Null elements are not permitted");
        }

        synchronized (producerLock) {
            synchronized (stateLock) {
                if (count == elements.length) {
                    return false;
                }
            }

            elements[tail] = element;
            tail = (tail + 1 == elements.length) ? 0 : tail + 1;

            synchronized (stateLock) {
                count++;
                stateLock.notifyAll();
            }
            return true;
        }
    }

    public void put(E element) throws InterruptedException {
        if (element == null) {
            throw new NullPointerException("Null elements are not permitted");
        }

        synchronized (producerLock) {
            synchronized (stateLock) {
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
                while (count == elements.length) {
                    stateLock.wait();
                }
            }

            elements[tail] = element;
            tail = (tail + 1 == elements.length) ? 0 : tail + 1;

            synchronized (stateLock) {
                count++;
                stateLock.notifyAll();
            }
        }
    }

    public E poll() {
        synchronized (consumerLock) {
            synchronized (stateLock) {
                if (count == 0) {
                    return null;
                }
            }

            E element = elementAtHead();
            elements[head] = null;
            head = (head + 1 == elements.length) ? 0 : head + 1;

            synchronized (stateLock) {
                count--;
                stateLock.notifyAll();
            }
            return element;
        }
    }

    public E take() throws InterruptedException {
        synchronized (consumerLock) {
            synchronized (stateLock) {
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
                while (count == 0) {
                    stateLock.wait();
                }
            }

            E element = elementAtHead();
            elements[head] = null;
            head = (head + 1 == elements.length) ? 0 : head + 1;

            synchronized (stateLock) {
                count--;
                stateLock.notifyAll();
            }
            return element;
        }
    }

    public E peek() {
        synchronized (consumerLock) {
            synchronized (stateLock) {
                if (count == 0) {
                    return null;
                }
            }
            return elementAtHead();
        }
    }

    @SuppressWarnings("unchecked")
    private E elementAtHead() {
        return (E) elements[head];
    }
}
