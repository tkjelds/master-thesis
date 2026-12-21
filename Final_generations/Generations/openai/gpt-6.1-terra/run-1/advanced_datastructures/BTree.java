interface Order<T> {
    int compare(T left, T right);
}

@BTree.ThreadSafe
public class BTree<T> {
    @interface ThreadSafe {}

    private static final class Node {
        final boolean leaf;
        final Object[] keys;
        final Node[] children;
        int count;

        Node(boolean leaf, int keyCapacity, int childCapacity) {
            this.leaf = leaf;
            this.keys = new Object[keyCapacity];
            this.children = leaf ? null : new Node[childCapacity];
        }
    }

    /*
     * Readers may run concurrently. Writers have exclusive access, and waiting
     * writers are preferred over newly arriving readers.
     */
    private static final class ReadWriteGate {
        private final Object monitor = new Object();
        private long readers;
        private long waitingWriters;
        private boolean writer;

        void readLock() {
            boolean interrupted = false;
            synchronized (monitor) {
                while (writer || waitingWriters != 0) {
                    try {
                        monitor.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                readers++;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void readUnlock() {
            synchronized (monitor) {
                readers--;
                if (readers == 0) {
                    monitor.notifyAll();
                }
            }
        }

        void writeLock() {
            boolean interrupted = false;
            synchronized (monitor) {
                waitingWriters++;
                try {
                    while (writer || readers != 0) {
                        try {
                            monitor.wait();
                        } catch (InterruptedException e) {
                            interrupted = true;
                        }
                    }
                    writer = true;
                } finally {
                    waitingWriters--;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void writeUnlock() {
            synchronized (monitor) {
                writer = false;
                monitor.notifyAll();
            }
        }
    }

    private final int degree;
    private final int keyCapacity;
    private final int childCapacity;
    private final Order<T> order;
    private final ReadWriteGate gate = new ReadWriteGate();

    private Node root;
    private int size;

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2 || minimumDegree > Integer.MAX_VALUE / 2) {
            throw new IllegalArgumentException("Invalid minimum degree");
        }
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.degree = minimumDegree;
        this.childCapacity = minimumDegree * 2;
        this.keyCapacity = childCapacity - 1;
        this.order = order;
    }

    public boolean contains(T item) {
        requireItem(item);
        gate.readLock();
        try {
            return find(item);
        } finally {
            gate.readUnlock();
        }
    }

    public boolean add(T item) {
        requireItem(item);
        gate.writeLock();
        try {
            if (find(item)) {
                return false;
            }
            if (size == Integer.MAX_VALUE) {
                throw new IllegalStateException("Set size exceeds int capacity");
            }

            if (root == null) {
                root = newNode(true);
                root.keys[0] = item;
                root.count = 1;
            } else {
                if (root.count == keyCapacity) {
                    Node newRoot = newNode(false);
                    newRoot.children[0] = root;
                    splitChild(newRoot, 0);
                    root = newRoot;
                }
                insertNonFull(root, item);
            }
            size++;
            return true;
        } finally {
            gate.writeUnlock();
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        gate.writeLock();
        try {
            if (!find(item)) {
                return false;
            }
            delete(root, item);
            size--;
            if (root.count == 0) {
                root = root.leaf ? null : root.children[0];
            }
            return true;
        } finally {
            gate.writeUnlock();
        }
    }

    public T first() {
        gate.readLock();
        try {
            if (root == null) {
                throw new IllegalStateException("Empty tree");
            }
            Node node = root;
            while (!node.leaf) {
                node = node.children[0];
            }
            return key(node, 0);
        } finally {
            gate.readUnlock();
        }
    }

    public T last() {
        gate.readLock();
        try {
            if (root == null) {
                throw new IllegalStateException("Empty tree");
            }
            Node node = root;
            while (!node.leaf) {
                node = node.children[node.count];
            }
            return key(node, node.count - 1);
        } finally {
            gate.readUnlock();
        }
    }

    public int size() {
        gate.readLock();
        try {
            return size;
        } finally {
            gate.readUnlock();
        }
    }

    public Object[] snapshot() {
        gate.readLock();
        try {
            Object[] result = new Object[size];
            if (root != null) {
                copyInOrder(root, result, 0);
            }
            return result;
        } finally {
            gate.readUnlock();
        }
    }

    private void requireItem(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private Node newNode(boolean leaf) {
        return new Node(leaf, keyCapacity, childCapacity);
    }

    @SuppressWarnings("unchecked")
    private T key(Node node, int index) {
        return (T) node.keys[index];
    }

    private int lowerBound(Node node, T item) {
        int low = 0;
        int high = node.count;
        while (low < high) {
            int mid = low + (high - low) / 2;
            if (order.compare(key(node, mid), item) < 0) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    private boolean find(T item) {
        Node node = root;
        while (node != null) {
            int index = lowerBound(node, item);
            if (index < node.count && order.compare(key(node, index), item) == 0) {
                return true;
            }
            node = node.leaf ? null : node.children[index];
        }
        return false;
    }

    private void splitChild(Node parent, int index) {
        Node left = parent.children[index];
        Node right = newNode(left.leaf);
        int medianIndex = degree - 1;
        Object median = left.keys[medianIndex];

        right.count = degree - 1;
        for (int j = 0; j < degree - 1; j++) {
            right.keys[j] = left.keys[j + degree];
            left.keys[j + degree] = null;
        }
        if (!left.leaf) {
            for (int j = 0; j < degree; j++) {
                right.children[j] = left.children[j + degree];
                left.children[j + degree] = null;
            }
        }
        left.keys[medianIndex] = null;
        left.count = degree - 1;

        for (int j = parent.count; j >= index + 1; j--) {
            parent.children[j + 1] = parent.children[j];
        }
        parent.children[index + 1] = right;
        for (int j = parent.count - 1; j >= index; j--) {
            parent.keys[j + 1] = parent.keys[j];
        }
        parent.keys[index] = median;
        parent.count++;
    }

    private void insertNonFull(Node node, T item) {
        while (!node.leaf) {
            int index = lowerBound(node, item);
            if (node.children[index].count == keyCapacity) {
                splitChild(node, index);
                if (order.compare(item, key(node, index)) > 0) {
                    index++;
                }
            }
            node = node.children[index];
        }

        int index = lowerBound(node, item);
        for (int j = node.count; j > index; j--) {
            node.keys[j] = node.keys[j - 1];
        }
        node.keys[index] = item;
        node.count++;
    }

    private void delete(Node node, T item) {
        int index = lowerBound(node, item);

        if (index < node.count && order.compare(key(node, index), item) == 0) {
            if (node.leaf) {
                for (int j = index; j < node.count - 1; j++) {
                    node.keys[j] = node.keys[j + 1];
                }
                node.keys[--node.count] = null;
                return;
            }

            Node left = node.children[index];
            Node right = node.children[index + 1];
            if (left.count >= degree) {
                Node predecessor = left;
                while (!predecessor.leaf) {
                    predecessor = predecessor.children[predecessor.count];
                }
                T replacement = key(predecessor, predecessor.count - 1);
                node.keys[index] = replacement;
                delete(left, replacement);
            } else if (right.count >= degree) {
                Node successor = right;
                while (!successor.leaf) {
                    successor = successor.children[0];
                }
                T replacement = key(successor, 0);
                node.keys[index] = replacement;
                delete(right, replacement);
            } else {
                mergeChildren(node, index);
                delete(left, item);
            }
            return;
        }

        Node child = node.children[index];
        if (child.count == degree - 1) {
            if (index > 0 && node.children[index - 1].count >= degree) {
                borrowFromLeft(node, index);
            } else if (index < node.count
                    && node.children[index + 1].count >= degree) {
                borrowFromRight(node, index);
            } else if (index < node.count) {
                mergeChildren(node, index);
            } else {
                mergeChildren(node, index - 1);
                child = node.children[index - 1];
            }
        }
        delete(child, item);
    }

    private void borrowFromLeft(Node parent, int index) {
        Node child = parent.children[index];
        Node sibling = parent.children[index - 1];

        for (int j = child.count; j > 0; j--) {
            child.keys[j] = child.keys[j - 1];
        }
        if (!child.leaf) {
            for (int j = child.count + 1; j > 0; j--) {
                child.children[j] = child.children[j - 1];
            }
            child.children[0] = sibling.children[sibling.count];
            sibling.children[sibling.count] = null;
        }

        child.keys[0] = parent.keys[index - 1];
        parent.keys[index - 1] = sibling.keys[sibling.count - 1];
        sibling.keys[sibling.count - 1] = null;
        sibling.count--;
        child.count++;
    }

    private void borrowFromRight(Node parent, int index) {
        Node child = parent.children[index];
        Node sibling = parent.children[index + 1];

        child.keys[child.count] = parent.keys[index];
        if (!child.leaf) {
            child.children[child.count + 1] = sibling.children[0];
        }
        parent.keys[index] = sibling.keys[0];

        for (int j = 0; j < sibling.count - 1; j++) {
            sibling.keys[j] = sibling.keys[j + 1];
        }
        sibling.keys[sibling.count - 1] = null;
        if (!sibling.leaf) {
            for (int j = 0; j < sibling.count; j++) {
                sibling.children[j] = sibling.children[j + 1];
            }
            sibling.children[sibling.count] = null;
        }
        sibling.count--;
        child.count++;
    }

    private void mergeChildren(Node parent, int index) {
        Node left = parent.children[index];
        Node right = parent.children[index + 1];
        int leftCount = left.count;

        left.keys[leftCount] = parent.keys[index];
        for (int j = 0; j < right.count; j++) {
            left.keys[leftCount + 1 + j] = right.keys[j];
        }
        if (!left.leaf) {
            for (int j = 0; j <= right.count; j++) {
                left.children[leftCount + 1 + j] = right.children[j];
            }
        }
        left.count = leftCount + 1 + right.count;

        for (int j = index; j < parent.count - 1; j++) {
            parent.keys[j] = parent.keys[j + 1];
        }
        parent.keys[parent.count - 1] = null;
        for (int j = index + 1; j < parent.count; j++) {
            parent.children[j] = parent.children[j + 1];
        }
        parent.children[parent.count] = null;
        parent.count--;
    }

    private int copyInOrder(Node node, Object[] destination, int position) {
        for (int i = 0; i < node.count; i++) {
            if (!node.leaf) {
                position = copyInOrder(node.children[i], destination, position);
            }
            destination[position++] = node.keys[i];
        }
        if (!node.leaf) {
            position = copyInOrder(node.children[node.count], destination, position);
        }
        return position;
    }
}
