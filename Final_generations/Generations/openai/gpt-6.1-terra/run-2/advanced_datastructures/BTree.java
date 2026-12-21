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
            this.keys = new Object[maxKeys];
            this.children = new Node[maxChildren];
            this.leaf = leaf;
        }
    }

    private final int degree;
    private final int maxKeys;
    private final int maxChildren;
    private final Order<T> order;

    private Node root;
    private int elementCount;

    /*
     * Readers may run concurrently. Writers have exclusive access; waiting
     * writers are given preference over newly arriving readers.
     */
    private final Object gate = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writerActive;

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

    public boolean add(T item) {
        requireItem(item);
        lockWrite();
        try {
            if (find(item)) {
                return false;
            }
            if (elementCount == Integer.MAX_VALUE) {
                throw new IllegalStateException("Set size exceeds int capacity");
            }

            if (root == null) {
                root = newNode(true);
                root.keys[0] = item;
                root.count = 1;
            } else {
                if (root.count == maxKeys) {
                    Node newRoot = newNode(false);
                    newRoot.children[0] = root;
                    splitChild(newRoot, 0);
                    root = newRoot;
                }
                insertNonFull(root, item);
            }
            elementCount++;
            return true;
        } finally {
            unlockWrite();
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        lockWrite();
        try {
            if (!find(item)) {
                return false;
            }

            delete(root, item);
            if (root.count == 0) {
                root = root.leaf ? null : root.children[0];
            }
            elementCount--;
            return true;
        } finally {
            unlockWrite();
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        lockRead();
        try {
            return find(item);
        } finally {
            unlockRead();
        }
    }

    public T first() {
        lockRead();
        try {
            if (root == null) {
                throw new IllegalStateException("Tree is empty");
            }
            Node node = root;
            while (!node.leaf) {
                node = node.children[0];
            }
            return keyAt(node, 0);
        } finally {
            unlockRead();
        }
    }

    public T last() {
        lockRead();
        try {
            if (root == null) {
                throw new IllegalStateException("Tree is empty");
            }
            Node node = root;
            while (!node.leaf) {
                node = node.children[node.count];
            }
            return keyAt(node, node.count - 1);
        } finally {
            unlockRead();
        }
    }

    public int size() {
        lockRead();
        try {
            return elementCount;
        } finally {
            unlockRead();
        }
    }

    public Object[] snapshot() {
        lockRead();
        try {
            Object[] result = new Object[elementCount];
            if (root != null) {
                copyInOrder(root, result, 0);
            }
            return result;
        } finally {
            unlockRead();
        }
    }

    private void requireItem(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private Node newNode(boolean leaf) {
        return new Node(maxKeys, maxChildren, leaf);
    }

    @SuppressWarnings("unchecked")
    private T keyAt(Node node, int index) {
        return (T) node.keys[index];
    }

    private int lowerBound(Node node, T item) {
        int low = 0;
        int high = node.count;
        while (low < high) {
            int middle = low + (high - low) / 2;
            if (order.compare(keyAt(node, middle), item) < 0) {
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
            if (index < node.count
                    && order.compare(keyAt(node, index), item) == 0) {
                return true;
            }
            node = node.leaf ? null : node.children[index];
        }
        return false;
    }

    private void splitChild(Node parent, int index) {
        Node left = parent.children[index];
        Node right = newNode(left.leaf);
        int rightCount = degree - 1;
        Object median = left.keys[degree - 1];

        for (int i = 0; i < rightCount; i++) {
            right.keys[i] = left.keys[i + degree];
            left.keys[i + degree] = null;
        }
        left.keys[degree - 1] = null;

        if (!left.leaf) {
            for (int i = 0; i < degree; i++) {
                right.children[i] = left.children[i + degree];
                left.children[i + degree] = null;
            }
        }

        left.count = rightCount;
        right.count = rightCount;

        for (int i = parent.count; i > index; i--) {
            parent.children[i + 1] = parent.children[i];
        }
        parent.children[index + 1] = right;

        for (int i = parent.count - 1; i >= index; i--) {
            parent.keys[i + 1] = parent.keys[i];
        }
        parent.keys[index] = median;
        parent.count++;
    }

    private void insertNonFull(Node node, T item) {
        while (!node.leaf) {
            int index = lowerBound(node, item);
            if (node.children[index].count == maxKeys) {
                splitChild(node, index);
                if (order.compare(item, keyAt(node, index)) > 0) {
                    index++;
                }
            }
            node = node.children[index];
        }

        int index = lowerBound(node, item);
        for (int i = node.count; i > index; i--) {
            node.keys[i] = node.keys[i - 1];
        }
        node.keys[index] = item;
        node.count++;
    }

    private void delete(Node node, T item) {
        int index = lowerBound(node, item);

        if (index < node.count
                && order.compare(keyAt(node, index), item) == 0) {
            if (node.leaf) {
                for (int i = index; i < node.count - 1; i++) {
                    node.keys[i] = node.keys[i + 1];
                }
                node.keys[node.count - 1] = null;
                node.count--;
                return;
            }

            Node left = node.children[index];
            Node right = node.children[index + 1];
            if (left.count >= degree) {
                Node predecessor = left;
                while (!predecessor.leaf) {
                    predecessor = predecessor.children[predecessor.count];
                }
                T replacement = keyAt(predecessor, predecessor.count - 1);
                node.keys[index] = replacement;
                delete(left, replacement);
            } else if (right.count >= degree) {
                Node successor = right;
                while (!successor.leaf) {
                    successor = successor.children[0];
                }
                T replacement = keyAt(successor, 0);
                node.keys[index] = replacement;
                delete(right, replacement);
            } else {
                mergeChildren(node, index);
                delete(left, item);
            }
            return;
        }

        if (node.leaf) {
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

        for (int i = child.count; i > 0; i--) {
            child.keys[i] = child.keys[i - 1];
        }
        if (!child.leaf) {
            for (int i = child.count + 1; i > 0; i--) {
                child.children[i] = child.children[i - 1];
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
            for (int i = 0; i < sibling.count; i++) {
                sibling.children[i] = sibling.children[i + 1];
            }
            sibling.children[sibling.count] = null;
        }

        parent.keys[index] = sibling.keys[0];
        for (int i = 0; i < sibling.count - 1; i++) {
            sibling.keys[i] = sibling.keys[i + 1];
        }
        sibling.keys[sibling.count - 1] = null;
        sibling.count--;
        child.count++;
    }

    private void mergeChildren(Node parent, int index) {
        Node left = parent.children[index];
        Node right = parent.children[index + 1];
        int leftCount = left.count;

        left.keys[leftCount] = parent.keys[index];
        for (int i = 0; i < right.count; i++) {
            left.keys[leftCount + 1 + i] = right.keys[i];
        }
        if (!left.leaf) {
            for (int i = 0; i <= right.count; i++) {
                left.children[leftCount + 1 + i] = right.children[i];
            }
        }
        left.count = leftCount + 1 + right.count;

        for (int i = index; i < parent.count - 1; i++) {
            parent.keys[i] = parent.keys[i + 1];
        }
        parent.keys[parent.count - 1] = null;

        for (int i = index + 1; i < parent.count; i++) {
            parent.children[i] = parent.children[i + 1];
        }
        parent.children[parent.count] = null;
        parent.count--;
    }

    private int copyInOrder(Node node, Object[] result, int position) {
        for (int i = 0; i < node.count; i++) {
            if (!node.leaf) {
                position = copyInOrder(node.children[i], result, position);
            }
            result[position++] = node.keys[i];
        }
        if (!node.leaf) {
            position = copyInOrder(node.children[node.count], result, position);
        }
        return position;
    }

    private void lockRead() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writerActive || waitingWriters != 0) {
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

    private void unlockRead() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void lockWrite() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            try {
                while (writerActive || readers != 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                writerActive = true;
            } finally {
                waitingWriters--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void unlockWrite() {
        synchronized (gate) {
            writerActive = false;
            gate.notifyAll();
        }
    }
}
