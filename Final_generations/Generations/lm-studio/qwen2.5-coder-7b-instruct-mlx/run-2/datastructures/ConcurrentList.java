@ConcurrentList.ThreadSafe
public class ConcurrentList<E> {
    @interface ThreadSafe {}

    private Object[] elements;
    private int size;

    public ConcurrentList() {
        this(10); // Default initial capacity
    }

    public ConcurrentList(int initialCapacity) {
        elements = new Object[initialCapacity];
        size = 0;
    }

    public synchronized boolean add(E e) {
        if (size == elements.length) {
            resize(2 * elements.length); // Double the capacity
        }
        elements[size++] = e;
        notifyAll();
        return true;
    }

    public synchronized E get(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
        return (E) elements[index];
    }

    public synchronized E remove(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
        E element = (E) elements[index];
        for (int i = index; i < size - 1; i++) {
            elements[i] = elements[i + 1];
        }
        elements[--size] = null; // Help GC
        notifyAll();
        return element;
    }

    public synchronized int size() {
        return size;
    }

    private void resize(int newCapacity) {
        Object[] newArray = new Object[newCapacity];
        System.arraycopy(elements, 0, newArray, 0, size);
        elements = newArray;
    }

    public synchronized E poll() {
        while (size == 0) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return remove(0);
    }

    public synchronized void clear() {
        while (size > 0) {
            remove(0);
        }
    }

    public synchronized boolean contains(Object o) {
        for (int i = 0; i < size; i++) {
            if (elements[i].equals(o)) {
                return true;
            }
        }
        return false;
    }

    public synchronized Iterator<E> iterator() {
        return new Iterator<E>() {
            private int index = 0;

            @Override
            public boolean hasNext() {
                return index < size;
            }

            @Override
            public E next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return (E) elements[index++];
            }

            @Override
            public void remove() {
                if (index == 0) {
                    throw new IllegalStateException();
                }
                ConcurrentList.this.remove(index - 1);
            }
        };
    }

    private static class NoSuchElementException extends RuntimeException {
    }
}
