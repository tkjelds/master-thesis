import java.util.concurrent.atomic.AtomicInteger;

interface Order<T> {
    int compare(T left, T right);
}

@Handle.ThreadSafe
class Handle<T> {
    @interface ThreadSafe {}

    private final IntervalHeap<T> heap;
    private final int index;

    Handle(IntervalHeap<T> heap, int index) {
        this.heap = heap;
        this.index = index;
    }

    public T getItem() {
        return heap.get(index);
    }
}

@IntervalHeap.ThreadSafe
class IntervalHeap<T> {
    @interface ThreadSafe {}

    private final Order<T> order;
    private T[] items;
    private int size;
    private final AtomicInteger handleCounter;

    @SuppressWarnings("unchecked")
    public IntervalHeap(Order<T> order) {
        this.order = order;
        this.items = (T[]) new Object[16];
        this.size = 0;
        this.handleCounter = new AtomicInteger(0);
    }

    private int parent(int index) {
        return (index - 1) / 2;
    }

    private int leftChild(int index) {
        return (index * 2) + 1;
    }

    private int rightChild(int index) {
        return (index * 2) + 2;
    }

    private void swap(int i, int j) {
        T temp = items[i];
        items[i] = items[j];
        items[j] = temp;
    }

    private void swim(int index) {
        while (index > 0 && order.compare(items[parent(index)], items[index]) > 0) {
            swap(parent(index), index);
            index = parent(index);
        }
    }

    private void sink(int index) {
        int smallest = index;
        while (true) {
            int left = leftChild(index);
            int right = rightChild(index);

            if (left < size && order.compare(items[smallest], items[left]) > 0) {
                smallest = left;
            }
            if (right < size && order.compare(items[smallest], items[right]) > 0) {
                smallest = right;
            }
            if (smallest != index) {
                swap(index, smallest);
                index = smallest;
            } else {
                break;
            }
        }
    }

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException("Null elements are not allowed");
        }
        if (size == items.length) {
            grow();
        }
        int index = size++;
        items[index] = item;
        swim(index);
        return new Handle<>(this, index);
    }

    @SuppressWarnings("unchecked")
    private void grow() {
        T[] newItems = (T[]) new Object[items.length * 2];
        System.arraycopy(items, 0, newItems, 0, items.length);
        items = newItems;
    }

    public T findMin() {
        if (size == 0) {
            throw new IllegalStateException("Cannot get min from an empty heap");
        }
        return items[0];
    }

    public T findMax() {
        if (size == 0) {
            throw new IllegalStateException("Cannot get max from an empty heap");
        }
        return items[size - 1];
    }

    public T deleteMin() {
        if (size == 0) {
            throw new IllegalStateException("Cannot delete from an empty heap");
        }
        T min = items[0];
        items[0] = items[--size];
        sink(0);
        return min;
    }

    public T deleteMax() {
        if (size == 0) {
            throw new IllegalStateException("Cannot delete from an empty heap");
        }
        T max = items[size - 1];
        size--;
        return max;
    }

    public T delete(Handle<T> handle) {
        if (handle == null || handle.heap != this || handle.index >= size) {
            throw new IllegalArgumentException("Invalid or stale handle");
        }
        T item = items[handle.index];
        items[handle.index] = items[--size];
        swim(handle.index);
        sink(handle.index);
        return item;
    }

    public T replace(Handle<T> handle, T item) {
        if (item == null) {
            throw new NullPointerException("Null elements are not allowed");
        }
        if (handle == null || handle.heap != this || handle.index >= size) {
            throw new IllegalArgumentException("Invalid or stale handle");
        }
        T oldItem = items[handle.index];
        items[handle.index] = item;
        swim(handle.index);
        sink(handle.index);
        return oldItem;
    }

    public int size() {
        return size;
    }

    private T get(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index out of bounds");
        }
        return items[index];
    }
}
