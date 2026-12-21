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

        Node(int keyCapacity, int childCapacity, boolean leaf) {
            this.keys = new Object[keyCapacity];
            this.children = new Node[childCapacity];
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
     * Readers may traverse concurrently. Writers have exclusive access.
     * The monitor is held only for admission and departure, not traversal.
     * Waiting writers have priority over new readers.
     *
     * Operations wait uninterruptibly for admission and restore interrupt
     * status afterward. Empty first/last calls do not wait for an insertion.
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

    private void acquireRead() {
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

    private void releaseRead() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void acquireWrite() {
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

    private void releaseWrite() {
        synchronized (gate) {
            writerActive = false;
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

    private boolean containsInternal(T item) {
        Node node = root;
        while (node != null) {
            int index = lowerBound(node, item);
            if (index < node.count && order.compare(key(node, index), item) == 0) {
                return true;
            }
            if (node.leaf) {
                return false;
            }
            node = node.children[index];
        }
        return false;
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        acquireRead();
        try {
            return containsInternal(item);
        } finally {
            releaseRead();
        }
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        acquireWrite();
        try {
            if (containsInternal(item)) {
                return false;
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
            elementCount++;
            return true;
        } finally {
            releaseWrite();
        }
    }

    private void splitChild(Node parent, int index) {
        Node left = parent.children[index];
        Node right = new Node(maxKeys, maxChildren, left.leaf);
        right.count = degree - 1;

        for (int i = 0; i < degree - 1; i++) {
            right.keys[i] = left.keys[i + degree];
            left.keys[i + degree] = null;
        }
        if (!left.leaf) {
            for (int i = 0; i < degree; i++) {
                right.children[i] = left.children[i + degree];
                left.children[i + degree] = null;
            }
        }

        Object separator = left.keys[degree - 1];
        left.keys[degree - 1] = null;
        left.count = degree - 1;

        for (int i = parent.count; i >= index + 1; i--) {
            parent.children[i + 1] = parent.children[i];
        }
        parent.children[index + 1] = right;

        for (int i = parent.count - 1; i >= index; i--) {
            parent.keys[i + 1] = parent.keys[i];
        }
        parent.keys[index] = separator;
        parent.count++;
    }

    private void insertNonFull(Node node, T item) {
        int index = lowerBound(node, item);
        if (node.leaf) {
            for (int i = node.count; i > index; i--) {
                node.keys[i] = node.keys[i - 1];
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
        insertNonFull(node.children[index], item);
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        acquireWrite();
        try {
            if (!containsInternal(item)) {
                return false;
            }

            deleteExisting(root, item);
            if (root.count == 0) {
                root = root.leaf ? null : root.children[0];
            }
            elementCount--;
            return true;
        } finally {
            releaseWrite();
        }
    }

    private void deleteExisting(Node node, T item) {
        int index = lowerBound(node, item);

        if (index < node.count && order.compare(key(node, index), item) == 0) {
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
                Node predecessorNode = left;
                while (!predecessorNode.leaf) {
                    predecessorNode = predecessorNode.children[predecessorNode.count];
                }
                T predecessor = key(predecessorNode, predecessorNode.count - 1);
                node.keys[index] = predecessor;
                deleteExisting(left, predecessor);
            } else if (right.count >= degree) {
                Node successorNode = right;
                while (!successorNode.leaf) {
                    successorNode = successorNode.children[0];
                }
                T successor = key(successorNode, 0);
                node.keys[index] = successor;
                deleteExisting(right, successor);
            } else {
                mergeChildren(node, index);
                deleteExisting(left, item);
            }
            return;
        }

        Node child = node.children[index];
        if (child.count == degree - 1) {
            if (index > 0 && node.children[index - 1].count >= degree) {
                borrowFromLeft(node, index);
            } else if (index < node.count && node.children[index + 1].count >= degree) {
                borrowFromRight(node, index);
            } else if (index < node.count) {
                mergeChildren(node, index);
            } else {
                mergeChildren(node, index - 1);
                child = node.children[index - 1];
            }
        }
        deleteExisting(child, item);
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
        int siblingCount = sibling.count;

        child.keys[child.count] = parent.keys[index];
        if (!child.leaf) {
            child.children[child.count + 1] = sibling.children[0];
        }
        parent.keys[index] = sibling.keys[0];

        for (int i = 0; i < siblingCount - 1; i++) {
            sibling.keys[i] = sibling.keys[i + 1];
        }
        sibling.keys[siblingCount - 1] = null;

        if (!sibling.leaf) {
            for (int i = 0; i < siblingCount; i++) {
                sibling.children[i] = sibling.children[i + 1];
            }
            sibling.children[siblingCount] = null;
        }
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

    public T first() {
        acquireRead();
        try {
            if (root == null) {
                throw new IllegalStateException("Tree is empty");
            }
            Node node = root;
            while (!node.leaf) {
                node = node.children[0];
            }
            return key(node, 0);
        } finally {
            releaseRead();
        }
    }

    public T last() {
        acquireRead();
        try {
            if (root == null) {
                throw new IllegalStateException("Tree is empty");
            }
            Node node = root;
            while (!node.leaf) {
                node = node.children[node.count];
            }
            return key(node, node.count - 1);
        } finally {
            releaseRead();
        }
    }

    public int size() {
        acquireRead();
        try {
            return elementCount;
        } finally {
            releaseRead();
        }
    }

    public Object[] snapshot() {
        acquireRead();
        try {
            Object[] result = new Object[elementCount];
            if (root != null) {
                fillSnapshot(root, result, 0);
            }
            return result;
        } finally {
            releaseRead();
        }
    }

    private int fillSnapshot(Node node, Object[] result, int offset) {
        for (int i = 0; i < node.count; i++) {
            if (!node.leaf) {
                offset = fillSnapshot(node.children[i], result, offset);
            }
            result[offset++] = node.keys[i];
        }
        if (!node.leaf) {
            offset = fillSnapshot(node.children[node.count], result, offset);
        }
        return offset;
    }
}
