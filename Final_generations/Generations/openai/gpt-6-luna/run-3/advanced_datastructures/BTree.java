interface Order<T> {
    int compare(T left, T right);
}

@BTree.ThreadSafe
public class BTree<T> {
    @interface ThreadSafe {}

    private static final class Node {
        final Object[] keys;
        final Node[] children;
        int keyCount;
        boolean leaf;

        Node(int maxKeys, int maxChildren, boolean leaf) {
            this.keys = new Object[maxKeys];
            this.children = new Node[maxChildren];
            this.leaf = leaf;
        }
    }

    private final int minimumDegree;
    private final int maxKeys;
    private final int maxChildren;
    private final Order<T> order;

    private final Object lockMonitor = new Object();
    private int activeReaders;
    private int waitingWriters;
    private boolean writerActive;

    private Node root;
    private int elementCount;

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2 || 2L * minimumDegree > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid minimum degree");
        }
        if (order == null) {
            throw new NullPointerException("order");
        }

        this.minimumDegree = minimumDegree;
        this.maxKeys = 2 * minimumDegree - 1;
        this.maxChildren = 2 * minimumDegree;
        this.order = order;
        this.root = new Node(maxKeys, maxChildren, true);
    }

    private void enterRead() {
        boolean interrupted = false;
        synchronized (lockMonitor) {
            while (writerActive || waitingWriters != 0) {
                try {
                    lockMonitor.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeReaders++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void exitRead() {
        synchronized (lockMonitor) {
            activeReaders--;
            if (activeReaders == 0) {
                lockMonitor.notifyAll();
            }
        }
    }

    private void enterWrite() {
        boolean interrupted = false;
        synchronized (lockMonitor) {
            waitingWriters++;
            try {
                while (writerActive || activeReaders != 0) {
                    try {
                        lockMonitor.wait();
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

    private void exitWrite() {
        synchronized (lockMonitor) {
            writerActive = false;
            lockMonitor.notifyAll();
        }
    }

    private int compare(Object left, T right) {
        @SuppressWarnings("unchecked")
        T typedLeft = (T) left;
        return order.compare(typedLeft, right);
    }

    private int findKey(Node node, T item) {
        int index = 0;
        while (index < node.keyCount && compare(node.keys[index], item) < 0) {
            index++;
        }
        return index;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        enterWrite();
        try {
            if (root.keyCount == maxKeys) {
                Node newRoot = new Node(maxKeys, maxChildren, false);
                newRoot.children[0] = root;
                splitChild(newRoot, 0);
                root = newRoot;
            }

            boolean added = insertNonFull(root, item);
            if (added) {
                elementCount++;
            }
            return added;
        } finally {
            exitWrite();
        }
    }

    private boolean insertNonFull(Node node, T item) {
        int index = findKey(node, item);
        if (index < node.keyCount && compare(node.keys[index], item) == 0) {
            return false;
        }

        if (node.leaf) {
            for (int i = node.keyCount; i > index; i--) {
                node.keys[i] = node.keys[i - 1];
            }
            node.keys[index] = item;
            node.keyCount++;
            return true;
        }

        if (node.children[index].keyCount == maxKeys) {
            splitChild(node, index);
            int comparison = compare(node.keys[index], item);
            if (comparison == 0) {
                return false;
            }
            if (comparison < 0) {
                index++;
            }
        }
        return insertNonFull(node.children[index], item);
    }

    private void splitChild(Node parent, int childIndex) {
        Node full = parent.children[childIndex];
        Node right = new Node(maxKeys, maxChildren, full.leaf);
        right.keyCount = minimumDegree - 1;

        for (int i = 0; i < minimumDegree - 1; i++) {
            right.keys[i] = full.keys[i + minimumDegree];
            full.keys[i + minimumDegree] = null;
        }

        if (!full.leaf) {
            for (int i = 0; i < minimumDegree; i++) {
                right.children[i] = full.children[i + minimumDegree];
                full.children[i + minimumDegree] = null;
            }
        }

        Object promoted = full.keys[minimumDegree - 1];
        full.keys[minimumDegree - 1] = null;
        full.keyCount = minimumDegree - 1;

        for (int i = parent.keyCount; i > childIndex; i--) {
            parent.children[i + 1] = parent.children[i];
        }
        parent.children[childIndex + 1] = right;

        for (int i = parent.keyCount; i > childIndex; i--) {
            parent.keys[i] = parent.keys[i - 1];
        }
        parent.keys[childIndex] = promoted;
        parent.keyCount++;
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        enterWrite();
        try {
            if (root.keyCount == 0) {
                return false;
            }

            boolean removed = deleteFromNode(root, item);
            if (removed) {
                elementCount--;
                if (!root.leaf && root.keyCount == 0) {
                    root = root.children[0];
                }
            }
            return removed;
        } finally {
            exitWrite();
        }
    }

    private boolean deleteFromNode(Node node, T item) {
        int index = findKey(node, item);

        if (index < node.keyCount && compare(node.keys[index], item) == 0) {
            if (node.leaf) {
                removeKeyAt(node, index);
                return true;
            }

            Node left = node.children[index];
            Node right = node.children[index + 1];
            if (left.keyCount >= minimumDegree) {
                Object predecessor = maximumKey(left);
                node.keys[index] = predecessor;
                @SuppressWarnings("unchecked")
                T predecessorItem = (T) predecessor;
                deleteFromNode(left, predecessorItem);
            } else if (right.keyCount >= minimumDegree) {
                Object successor = minimumKey(right);
                node.keys[index] = successor;
                @SuppressWarnings("unchecked")
                T successorItem = (T) successor;
                deleteFromNode(right, successorItem);
            } else {
                mergeChildren(node, index);
                deleteFromNode(node.children[index], item);
            }
            return true;
        }

        if (node.leaf) {
            return false;
        }

        if (node.children[index].keyCount == minimumDegree - 1) {
            ensureChildHasExtraKey(node, index);
            if (index > node.keyCount) {
                index = node.keyCount;
            }
        }
        return deleteFromNode(node.children[index], item);
    }

    private Object minimumKey(Node node) {
        while (!node.leaf) {
            node = node.children[0];
        }
        return node.keys[0];
    }

    private Object maximumKey(Node node) {
        while (!node.leaf) {
            node = node.children[node.keyCount];
        }
        return node.keys[node.keyCount - 1];
    }

    private void removeKeyAt(Node node, int index) {
        for (int i = index; i < node.keyCount - 1; i++) {
            node.keys[i] = node.keys[i + 1];
        }
        node.keys[node.keyCount - 1] = null;
        node.keyCount--;
    }

    private void ensureChildHasExtraKey(Node parent, int index) {
        if (index > 0 && parent.children[index - 1].keyCount >= minimumDegree) {
            Node child = parent.children[index];
            Node left = parent.children[index - 1];

            for (int i = child.keyCount; i > 0; i--) {
                child.keys[i] = child.keys[i - 1];
            }
            if (!child.leaf) {
                for (int i = child.keyCount + 1; i > 0; i--) {
                    child.children[i] = child.children[i - 1];
                }
                child.children[0] = left.children[left.keyCount];
                left.children[left.keyCount] = null;
            }

            child.keys[0] = parent.keys[index - 1];
            parent.keys[index - 1] = left.keys[left.keyCount - 1];
            left.keys[left.keyCount - 1] = null;
            child.keyCount++;
            left.keyCount--;
        } else if (index < parent.keyCount
                && parent.children[index + 1].keyCount >= minimumDegree) {
            Node child = parent.children[index];
            Node right = parent.children[index + 1];

            child.keys[child.keyCount] = parent.keys[index];
            if (!child.leaf) {
                child.children[child.keyCount + 1] = right.children[0];
                for (int i = 0; i < right.keyCount; i++) {
                    right.children[i] = right.children[i + 1];
                }
                right.children[right.keyCount] = null;
            }
            parent.keys[index] = right.keys[0];

            for (int i = 0; i < right.keyCount - 1; i++) {
                right.keys[i] = right.keys[i + 1];
            }
            right.keys[right.keyCount - 1] = null;
            child.keyCount++;
            right.keyCount--;
        } else if (index < parent.keyCount) {
            mergeChildren(parent, index);
        } else {
            mergeChildren(parent, index - 1);
        }
    }

    private void mergeChildren(Node parent, int index) {
        Node left = parent.children[index];
        Node right = parent.children[index + 1];

        left.keys[minimumDegree - 1] = parent.keys[index];
        for (int i = 0; i < right.keyCount; i++) {
            left.keys[i + minimumDegree] = right.keys[i];
            right.keys[i] = null;
        }
        if (!left.leaf) {
            for (int i = 0; i <= right.keyCount; i++) {
                left.children[i + minimumDegree] = right.children[i];
                right.children[i] = null;
            }
        }
        left.keyCount += right.keyCount + 1;

        for (int i = index; i < parent.keyCount - 1; i++) {
            parent.keys[i] = parent.keys[i + 1];
        }
        parent.keys[parent.keyCount - 1] = null;

        for (int i = index + 1; i < parent.keyCount; i++) {
            parent.children[i] = parent.children[i + 1];
        }
        parent.children[parent.keyCount] = null;
        parent.keyCount--;
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        enterRead();
        try {
            Node node = root;
            while (true) {
                int index = findKey(node, item);
                if (index < node.keyCount && compare(node.keys[index], item) == 0) {
                    return true;
                }
                if (node.leaf) {
                    return false;
                }
                node = node.children[index];
            }
        } finally {
            exitRead();
        }
    }

    public T first() {
        enterRead();
        try {
            if (elementCount == 0) {
                throw new IllegalStateException("Tree is empty");
            }
            Node node = root;
            while (!node.leaf) {
                node = node.children[0];
            }
            @SuppressWarnings("unchecked")
            T result = (T) node.keys[0];
            return result;
        } finally {
            exitRead();
        }
    }

    public T last() {
        enterRead();
        try {
            if (elementCount == 0) {
                throw new IllegalStateException("Tree is empty");
            }
            Node node = root;
            while (!node.leaf) {
                node = node.children[node.keyCount];
            }
            @SuppressWarnings("unchecked")
            T result = (T) node.keys[node.keyCount - 1];
            return result;
        } finally {
            exitRead();
        }
    }

    public int size() {
        enterRead();
        try {
            return elementCount;
        } finally {
            exitRead();
        }
    }

    public Object[] snapshot() {
        enterRead();
        try {
            Object[] result = new Object[elementCount];
            int[] position = new int[] { 0 };
            copyInOrder(root, result, position);
            return result;
        } finally {
            exitRead();
        }
    }

    private void copyInOrder(Node node, Object[] output, int[] position) {
        for (int i = 0; i < node.keyCount; i++) {
            if (!node.leaf) {
                copyInOrder(node.children[i], output, position);
            }
            output[position[0]++] = node.keys[i];
        }
        if (!node.leaf) {
            copyInOrder(node.children[node.keyCount], output, position);
        }
    }
}
