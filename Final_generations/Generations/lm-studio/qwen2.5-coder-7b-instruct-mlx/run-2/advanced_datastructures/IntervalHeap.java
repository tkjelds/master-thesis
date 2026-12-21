import java.util.Arrays;

@IntervalHeap.ThreadSafe
public class IntervalHeap<T> {
    @interface ThreadSafe {}

    private static final int DEFAULT_CAPACITY = 16;
    private Node[] nodes;
    private int size;
    private Order<T> order;

    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("Order cannot be null");
        }
        this.order = order;
        nodes = (Node[]) new Object[DEFAULT_CAPACITY];
    }

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }
        synchronized (this) {
            if (size == nodes.length) {
                grow();
            }
            int index = size++;
            while (index > 0 && order.compare(nodes[(index - 1) / 2].low, item) > 0) {
                nodes[index] = nodes[(index - 1) / 2];
                index = (index - 1) / 2;
            }
            nodes[index] = new Node(index, item);
            return new Handle<>(item, index);
        }
    }

    public T findMin() {
        if (size == 0) {
            throw new IllegalStateException("Cannot find min from an empty heap");
        }
        return nodes[0].low;
    }

    public T findMax() {
        if (size == 0) {
            throw new IllegalStateException("Cannot find max from an empty heap");
        }
        return nodes[size - 1].high;
    }

    public T deleteMin() {
        if (size == 0) {
            throw new IllegalStateException("Cannot delete min from an empty heap");
        }
        synchronized (this) {
            T result = nodes[0].low;
            deleteNode(0);
            return result;
        }
    }

    public T deleteMax() {
        if (size == 0) {
            throw new IllegalStateException("Cannot delete max from an empty heap");
        }
        synchronized (this) {
            T result = nodes[size - 1].high;
            deleteNode(size - 1);
            return result;
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException("Handle cannot be null");
        }
        synchronized (this) {
            if (handle.index >= size || handle.item != nodes[handle.index].low) {
                throw new IllegalArgumentException("Invalid or stale handle");
            }
            T result = nodes[handle.index].low;
            deleteNode(handle.index);
            return result;
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (item == null || handle == null) {
            throw new NullPointerException("Item and handle cannot be null");
        }
        synchronized (this) {
            if (handle.item != nodes[handle.index].low) {
                throw new IllegalArgumentException("Invalid or stale handle");
            }
            Node originalNode = nodes[handle.index];
            nodes[handle.index] = new Node(handle.index, item);
            if (order.compare(originalNode.low, item) > 0) {
                siftUp(handle.index);
            } else if (order.compare(originalNode.high, item) < 0 && handle.index != size - 1) {
                siftDown(handle.index);
            }
            return originalNode.low;
        }
    }

    public int size() {
        synchronized (this) {
            return size;
        }
    }

    private void grow() {
        int newCapacity = nodes.length * 2;
        Node[] newNodeArray = (Node[]) new Object[newCapacity];
        System.arraycopy(nodes, 0, newNodeArray, 0, size);
        nodes = newNodeArray;
    }

    private void deleteNode(int index) {
        if (index < 0 || index >= size) {
            return;
        }
        nodes[index] = nodes[--size];
        siftDown(index);
    }

    private void siftUp(int index) {
        while (index > 0) {
            int parentIndex = (index - 1) / 2;
            if (order.compare(nodes[index].low, nodes[parentIndex].low) < 0) {
                swap(index, parentIndex);
                index = parentIndex;
            } else if (order.compare(nodes[index].high, nodes[parentIndex].high) > 0) {
                swap(index, parentIndex);
                index = parentIndex;
            } else {
                break;
            }
        }
    }

    private void siftDown(int index) {
        while (index < size / 2) {
            int leftChildIndex = 2 * index + 1;
            int rightChildIndex = 2 * index + 2;
            int minIndex = index;

            if (leftChildIndex < size && order.compare(nodes[leftChildIndex].low, nodes[minIndex].low) < 0) {
                minIndex = leftChildIndex;
            }
            if (leftChildIndex < size && order.compare(nodes[leftChildIndex].high, nodes[minIndex].high) > 0) {
                minIndex = leftChildIndex;
            }

            if (rightChildIndex < size && order.compare(nodes[rightChildIndex].low, nodes[minIndex].low) < 0) {
                minIndex = rightChildIndex;
            }
            if (rightChildIndex < size && order.compare(nodes[rightChildIndex].high, nodes[minIndex].high) > 0) {
                minIndex = rightChildIndex;
            }

            if (minIndex != index) {
                swap(index, minIndex);
                index = minIndex;
            } else {
                break;
            }
        }
    }

    private void swap(int index1, int index2) {
        Node temp = nodes[index1];
        nodes[index1] = nodes[index2];
        nodes[index2] = temp;
    }

    private static class Node {
        int index;
        T low;
        T high;

        Node(int index, T item) {
            this.index = index;
            this.low = item;
            this.high = item;
        }
    }

    public interface Order<T> {
        int compare(T left, T right);
    }

    public static class Handle<T> implements Comparable<Handle<T>> {
        private T item;
        private int index;

        Handle(T item, int index) {
            this.item = item;
            this.index = index;
        }

        @Override
        public int compareTo(Handle<T> other) {
            return Integer.compare(this.index, other.index);
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (obj == null || getClass() != obj.getClass()) return false;
            Handle<?> handle = (Handle<?>) obj;
            return index == handle.index && item.equals(handle.item);
        }

        @Override
        public int hashCode() {
            return index * 31 + item.hashCode();
        }

        @Override
        public String toString() {
            return "Handle{" +
                    "item=" + item +
                    ", index=" + index +
                    '}';
        }
    }
}
