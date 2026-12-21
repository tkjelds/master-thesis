@IntervalHeap.ThreadSafe
public class IntervalHeap<T> {
    @interface ThreadSafe {}

    private Node[] nodes;
    private Order<T> order;
    private Handle<T>[] handles;
    private int size;

    public IntervalHeap(Order<T> order) {
        this.order = order;
        nodes = new Node[16];
        handles = new Handle[16];
    }

    public Handle<T> add(T item) {
        synchronized (this) {
            ensureCapacity();
            int index = size++;
            nodes[index] = new Node(item, item);
            handles[index] = new Handle<>(index);
            swimLow(index);
            swimHigh(index);
            return handles[index];
        }
    }

    public T findMin() {
        synchronized (this) {
            if (size == 0) throw new IllegalStateException();
            return nodes[1].low;
        }
    }

    public T findMax() {
        synchronized (this) {
            if (size == 0) throw new IllegalStateException();
            return nodes[1].high;
        }
    }

    public T deleteMin() {
        synchronized (this) {
            if (size == 0) throw new IllegalStateException();
            T item = nodes[1].low;
            remove(1);
            return item;
        }
    }

    public T deleteMax() {
        synchronized (this) {
            if (size == 0) throw new IllegalStateException();
            T item = nodes[1].high;
            remove(size - 1);
            return item;
        }
    }

    public T delete(Handle<T> handle) {
        synchronized (this) {
            if (!validateHandle(handle)) throw new IllegalArgumentException();
            int index = handle.index;
            T item = nodes[index].low;
            remove(index);
            return item;
        }
    }

    public T replace(Handle<T> handle, T item) {
        synchronized (this) {
            if (!validateHandle(handle)) throw new IllegalArgumentException();
            int index = handle.index;
            T oldItem = nodes[index].low;
            nodes[index] = new Node(item, item);
            swimLow(index);
            swimHigh(index);
            return oldItem;
        }
    }

    public int size() {
        synchronized (this) {
            return size;
        }
    }

    private void ensureCapacity() {
        if (size >= nodes.length) {
            int newLength = Math.max(nodes.length * 2, 16);
            Node[] newNodes = new Node[newLength];
            Handle<T>[] newHandles = new Handle[newLength];
            System.arraycopy(nodes, 0, newNodes, 0, size);
            System.arraycopy(handles, 0, newHandles, 0, size);
            nodes = newNodes;
            handles = newHandles;
        }
    }

    private void swimLow(int index) {
        while (index > 1 && compare(nodes[index], nodes[parent(index)], false)) {
            swap(index, parent(index));
            index = parent(index);
        }
    }

    private void swimHigh(int index) {
        while (index > 1 && compare(nodes[index], nodes[parent(index)], true)) {
            swap(index, parent(index));
            index = parent(index);
        }
    }

    private void sinkLow(int index) {
        while (true) {
            int minIndex = index;
            if (leftChild(index) < size && compare(nodes[minIndex], nodes[leftChild(index)], false)) {
                minIndex = leftChild(index);
            }
            if (rightChild(index) < size && compare(nodes[minIndex], nodes[rightChild(index)], false)) {
                minIndex = rightChild(index);
            }
            if (minIndex == index) break;
            swap(minIndex, index);
            index = minIndex;
        }
    }

    private void sinkHigh(int index) {
        while (true) {
            int maxIndex = index;
            if (leftChild(index) < size && compare(nodes[maxIndex], nodes[leftChild(index)], true)) {
                maxIndex = leftChild(index);
            }
            if (rightChild(index) < size && compare(nodes[maxIndex], nodes[rightChild(index)], true)) {
                maxIndex = rightChild(index);
            }
            if (maxIndex == index) break;
            swap(maxIndex, index);
            index = maxIndex;
        }
    }

    private void remove(int index) {
        swap(index, size - 1);
        nodes[--size] = null;
        handles[size] = null;
        sinkLow(index);
        sinkHigh(index);
    }

    private boolean validateHandle(Handle<T> handle) {
        return handles[handle.index] == handle && handle.index < size;
    }

    private boolean compare(Node node1, Node node2, boolean useHigh) {
        return order.compare(node1.low, node2.low) == 0 ?
               (useHigh ? order.compare(node1.high, node2.high) : false) :
               (order.compare(node1.low, node2.low) < 0);
    }

    private void swap(int i, int j) {
        Node tempNode = nodes[i];
        handles[i] = handles[j];
        handles[j] = new Handle<>(i);
        nodes[i] = nodes[j];
        nodes[j] = tempNode;
    }

    private int parent(int index) {
        return index / 2;
    }

    private int leftChild(int index) {
        return index * 2;
    }

    private int rightChild(int index) {
        return (index * 2) + 1;
    }

    private static class Node {
        T low, high;

        Node(T low, T high) {
            this.low = low;
            this.high = high;
        }
    }

    public static class Handle<T> {
        final int index;

        private Handle(int index) {
            this.index = index;
        }
    }

    public interface Order<T> {
        int compare(T left, T right);
    }
}
