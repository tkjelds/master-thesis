interface Order<T> {
    int compare(T left, T right);
}

@BTree.ThreadSafe
public class BTree<T> {
    @interface ThreadSafe {}

    private static final class Node {
        final Object[] keys;
        final Node[] children;
        final boolean leaf;
        int count;

        Node(int maxKeys, int maxChildren, boolean leaf) {
            keys = new Object[maxKeys];
            children = new Node[maxChildren];
            this.leaf = leaf;
        }
    }

    private final int degree;
    private final int maxKeys;
    private final int maxChildren;
    private final Order<T> order;
    private Node root;
    private int size;

    /*
     * Writers have priority over new readers. Lock acquisition is
     * uninterruptible, but restores the interrupt status after entry.
     * Empty first/last calls fail rather than waiting for an insertion.
     */
    private final Object gate = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writer;

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2 || minimumDegree > Integer.MAX_VALUE / 2) {
            throw new IllegalArgumentException("Invalid minimum degree");
        }
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.degree = minimumDegree;
        this.maxChildren = minimumDegree * 2;
        this.maxKeys = maxChildren - 1;
        this.order = order;
    }

    private void readLock() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writer || waitingWriters != 0) {
                try {
                    gate.wait();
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

    private void readUnlock() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void writeLock() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            try {
                while (writer || readers != 0) {
                    try {
                        gate.wait();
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

    private void writeUnlock() {
        synchronized (gate) {
            writer = false;
            gate.notifyAll();
        }
    }

    @SuppressWarnings("unchecked")
    private T key(Node node, int index) {
        return (T) node.keys[index];
    }

    private int lowerBound(Node node, T item) {
        int low = 0;
        int high = node.count;
        while (low < high) {
            int middle = low + (high - low) / 2;
            if (order.compare(key(node, middle), item) < 0) {
                low = middle + 1;
            } else {
                high = middle;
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

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        readLock();
        try {
            return find(item);
        } finally {
            readUnlock();
        }
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        writeLock();
        try {
            if (find(item)) {
                return false;
            }
            if (size == Integer.MAX_VALUE) {
                throw new IllegalStateException("Tree size exceeds int capacity");
            }
            if (root == null) {
                root = new Node(maxKeys, maxChildren, true);
                root.keys[0] = item;
                root.count = 1;
            } else {
                if (root.count == maxKeys) {
                    Node newRoot = new Node(maxKeys, maxChildren, false);
                    newRoot.children[0] = root;
                    splitChild(newRoot, 0);
                    root = newRoot;
                }
                insertNonFull(root, item);
            }
            size++;
            return true;
        } finally {
            writeUnlock();
        }
    }

    private void splitChild(Node parent, int index) {
        Node left = parent.children[index];
        Node right = new Node(maxKeys, maxChildren, left.leaf);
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
        Object separator = left.keys[degree - 1];
        left.keys[degree - 1] = null;
        left.count = degree - 1;
        for (int j = parent.count; j >= index + 1; j--) {
            parent.children[j + 1] = parent.children[j];
        }
        parent.children[index + 1] = right;
        for (int j = parent.count - 1; j >= index; j--) {
            parent.keys[j + 1] = parent.keys[j];
        }
        parent.keys[index] = separator;
        parent.count++;
    }

    private void insertNonFull(Node node, T item) {
        while (true) {
            int index = lowerBound(node, item);
            if (node.leaf) {
                for (int j = node.count; j > index; j--) {
                    node.keys[j] = node.keys[j - 1];
                }
                node.keys[index] = item;
                node.count++;
                return;
            }
            if (node.children[index].count == maxKeys) {
                splitChild(node, index);
                if (order.compare(item, key(node, index)) > 0) {
                    index++;
                }
            }
            node = node.children[index];
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        writeLock();
        try {
            if (root == null) {
                return false;
            }
            boolean removed = delete(root, item);
            if (root.count == 0) {
                root = root.leaf ? null : root.children[0];
            }
            if (removed) {
                size--;
            }
            return removed;
        } finally {
            writeUnlock();
        }
    }

    private boolean delete(Node node, T item) {
        int index = lowerBound(node, item);
        if (index < node.count && order.compare(key(node, index), item) == 0) {
            if (node.leaf) {
                for (int j = index; j < node.count - 1; j++) {
                    node.keys[j] = node.keys[j + 1];
                }
                node.keys[--node.count] = null;
            } else if (node.children[index].count >= degree) {
                T predecessor = extreme(node.children[index], false);
                node.keys[index] = predecessor;
                delete(node.children[index], predecessor);
            } else if (node.children[index + 1].count >= degree) {
                T successor = extreme(node.children[index + 1], true);
                node.keys[index] = successor;
                delete(node.children[index + 1], successor);
            } else {
                Node merged = merge(node, index);
                delete(merged, item);
            }
            return true;
        }
        if (node.leaf) {
            return false;
        }
        if (node.children[index].count == degree - 1) {
            if (index > 0 && node.children[index - 1].count >= degree) {
                borrowLeft(node, index);
            } else if (index < node.count && node.children[index + 1].count >= degree) {
                borrowRight(node, index);
            } else if (index < node.count) {
                merge(node, index);
            } else {
                merge(node, index - 1);
                index--;
            }
        }
        return delete(node.children[index], item);
    }

    private void borrowLeft(Node parent, int index) {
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
        sibling.keys[--sibling.count] = null;
        child.count++;
    }

    private void borrowRight(Node parent, int index) {
        Node child = parent.children[index];
        Node sibling = parent.children[index + 1];
        child.keys[child.count] = parent.keys[index];
        if (!child.leaf) {
            child.children[child.count + 1] = sibling.children[0];
            for (int j = 0; j < sibling.count; j++) {
                sibling.children[j] = sibling.children[j + 1];
            }
            sibling.children[sibling.count] = null;
        }
        parent.keys[index] = sibling.keys[0];
        for (int j = 0; j < sibling.count - 1; j++) {
            sibling.keys[j] = sibling.keys[j + 1];
        }
        sibling.keys[--sibling.count] = null;
        child.count++;
    }

    private Node merge(Node parent, int index) {
        Node left = parent.children[index];
        Node right = parent.children[index + 1];
        int base = left.count;
        left.keys[base] = parent.keys[index];
        for (int j = 0; j < right.count; j++) {
            left.keys[base + 1 + j] = right.keys[j];
        }
        if (!left.leaf) {
            for (int j = 0; j <= right.count; j++) {
                left.children[base + 1 + j] = right.children[j];
            }
        }
        left.count = base + 1 + right.count;
        for (int j = index; j < parent.count - 1; j++) {
            parent.keys[j] = parent.keys[j + 1];
            parent.children[j + 1] = parent.children[j + 2];
        }
        parent.keys[parent.count - 1] = null;
        parent.children[parent.count] = null;
        parent.count--;
        return left;
    }

    private T extreme(Node node, boolean first) {
        while (!node.leaf) {
            node = node.children[first ? 0 : node.count];
        }
        return key(node, first ? 0 : node.count - 1);
    }

    public T first() {
        readLock();
        try {
            if (root == null) {
                throw new IllegalStateException("Tree is empty");
            }
            return extreme(root, true);
        } finally {
            readUnlock();
        }
    }

    public T last() {
        readLock();
        try {
            if (root == null) {
                throw new IllegalStateException("Tree is empty");
            }
            return extreme(root, false);
        } finally {
            readUnlock();
        }
    }

    public int size() {
        readLock();
        try {
            return size;
        } finally {
            readUnlock();
        }
    }

    public Object[] snapshot() {
        readLock();
        try {
            Object[] result = new Object[size];
            if (root != null) {
                snapshot(root, result, 0);
            }
            return result;
        } finally {
            readUnlock();
        }
    }

    private int snapshot(Node node, Object[] result, int offset) {
        for (int i = 0; i < node.count; i++) {
            if (!node.leaf) {
                offset = snapshot(node.children[i], result, offset);
            }
            result[offset++] = node.keys[i];
        }
        if (!node.leaf) {
            offset = snapshot(node.children[node.count], result, offset);
        }
        return offset;
    }
}
