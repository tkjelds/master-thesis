import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

interface Order<T> {
    int compare(T left, T right);
}

@BinarySearchTree.ThreadSafe
class BinarySearchTree<T> {
    @interface ThreadSafe {}

    private Node root;
    private Order<T> order;
    private final Lock lock = new ReentrantLock();
    private final Condition notEmpty = lock.newCondition();

    @SuppressWarnings("unchecked")
    public BinarySearchTree(Order<T> order) {
        if (order == null) throw new NullPointerException("Order must not be null");
        this.order = order;
    }

    private boolean isNull(Object o) {
        return o == null;
    }

    private Node newNode(T item, Node parent, int balance) {
        return new Node(item, parent, balance);
    }

    private static class Node {
        T item;
        Node left;
        Node right;
        Node parent;
        int balance;

        Node(T item, Node parent, int balance) {
            this.item = item;
            this.parent = parent;
            this.balance = balance;
        }
    }

    @SuppressWarnings("unchecked")
    public boolean add(T item) {
        if (isNull(item)) throw new NullPointerException("Item must not be null");
        lock.lock();
        try {
            if (root == null) {
                root = newNode(item, null, 0);
                return true;
            }
            Node node = findNode(root, item);
            if (node.item == null) {
                node.item = item;
                updateBalance(node);
                return true;
            }
            return false;
        } finally {
            lock.unlock();
        }
    }

    @SuppressWarnings("unchecked")
    public boolean remove(T item) {
        if (isNull(item)) throw new NullPointerException("Item must not be null");
        lock.lock();
        try {
            Node node = findNode(root, item);
            if (node.item == null) return false;
            removeNode(node);
            updateBalanceAfterRemove(node.parent);
            return true;
        } finally {
            lock.unlock();
        }
    }

    @SuppressWarnings("unchecked")
    public boolean contains(T item) {
        if (isNull(item)) throw new NullPointerException("Item must not be null");
        lock.lock();
        try {
            Node node = findNode(root, item);
            return node.item != null;
        } finally {
            lock.unlock();
        }
    }

    @SuppressWarnings("unchecked")
    public T first() {
        if (root == null) throw new IllegalStateException("Tree is empty");
        lock.lock();
        try {
            return findFirst(root);
        } finally {
            lock.unlock();
        }
    }

    @SuppressWarnings("unchecked")
    public T last() {
        if (root == null) throw new IllegalStateException("Tree is empty");
        lock.lock();
        try {
            return findLast(root);
        } finally {
            lock.unlock();
        }
    }

    public int size() {
        lock.lock();
        try {
            return countSize(root);
        } finally {
            lock.unlock();
        }
    }

    public Object[] snapshot() {
        if (root == null) return new Object[0];
        lock.lock();
        try {
            Node[] nodes = new Node[size()];
            flatten(root, nodes, 0);
            Object[] result = new Object[nodes.length];
            for (int i = 0; i < nodes.length; i++) {
                result[i] = nodes[i].item;
            }
            return result;
        } finally {
            lock.unlock();
        }
    }

    private Node findNode(Node node, T item) {
        while (true) {
            if (isNull(node.left) && isNull(node.right)) {
                return node;
            }
            int comparison = order.compare(item, node.item);
            if (comparison < 0) {
                if (!isNull(node.left)) {
                    node = node.left;
                } else {
                    return node;
                }
            } else if (comparison > 0) {
                if (!isNull(node.right)) {
                    node = node.right;
                } else {
                    return node;
                }
            } else {
                return findParent(node);
            }
        }
    }

    private Node findParent(Node node) {
        while (true) {
            if (isNull(node.parent)) return null;
            int comparison = order.compare(node.item, node.parent.item);
            if (comparison < 0) {
                return node.parent;
            } else {
                node = node.parent;
            }
        }
    }

    private T findFirst(Node node) {
        while (!isNull(node.left)) {
            node = node.left;
        }
        return node.item;
    }

    private T findLast(Node node) {
        while (!isNull(node.right)) {
            node = node.right;
        }
        return node.item;
    }

    private int countSize(Node node) {
        if (isNull(node)) return 0;
        return 1 + countSize(node.left) + countSize(node.right);
    }

    private void flatten(Node node, Node[] nodes, int index) {
        if (isNull(node)) return;
        flatten(node.left, nodes, index);
        nodes[index] = node;
        flatten(node.right, nodes, index + 1);
    }

    private void updateBalance(Node node) {
        while (true) {
            if (!updateRotation(node)) return;
            node = findParent(node.parent);
        }
    }

    @SuppressWarnings("unchecked")
    private boolean updateRotation(Node node) {
        if (isNull(node)) return false;
        int balance = getBalanceFactor(node);
        if (balance > 1) {
            if (order.compare(node.left.item, node.item) < 0) {
                rotateRight(node.left);
            }
            return rotateLeft(node);
        } else if (balance < -1) {
            if (order.compare(node.right.item, node.item) > 0) {
                rotateLeft(node.right);
            }
            return rotateRight(node);
        } else {
            node.balance = balance;
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private boolean rotateLeft(Node node) {
        Node right = node.right;
        if (right == null) return false;

        node.right = right.left;
        if (right.left != null) {
            right.left.parent = node;
        }
        updateParent(node, right);
        right.left = node;

        node.parent = right;
        node.balance = node.balance - 1 - Math.max(0, getBalanceFactor(right));
        right.balance = right.balance + 1 + Math.min(0, node.balance);

        return true;
    }

    @SuppressWarnings("unchecked")
    private boolean rotateRight(Node node) {
        Node left = node.left;
        if (left == null) return false;

        node.left = left.right;
        if (left.right != null) {
            left.right.parent = node;
        }
        updateParent(node, left);
        left.right = node;

        node.parent = left;
        node.balance = node.balance + 1 - Math.min(0, getBalanceFactor(left));
        left.balance = left.balance - 1 + Math.max(0, node.balance);

        return true;
    }

    @SuppressWarnings("unchecked")
    private void updateParent(Node oldNode, Node newNode) {
        if (oldNode.parent == null) {
            root = newNode;
            return;
        }
        Node parent = oldNode.parent;
        if (parent.left == oldNode) {
            parent.left = newNode;
        } else {
            parent.right = newNode;
        }
        newNode.parent = parent;
    }

    @SuppressWarnings("unchecked")
    private int getBalanceFactor(Node node) {
        if (isNull(node)) return 0;
        int leftHeight = height(node.left);
        int rightHeight = height(node.right);
        return leftHeight - rightHeight;
    }

    @SuppressWarnings("unchecked")
    private int height(Node node) {
        if (isNull(node)) return 0;
        return Math.max(height(node.left), height(node.right)) + 1;
    }

    @SuppressWarnings("unchecked")
    private void removeNode(Node node) {
        if (isNull(node.left)) {
            updateParent(node, node.right);
        } else if (isNull(node.right)) {
            updateParent(node, node.left);
        } else {
            Node successor = findSuccessor(node);
            removeNode(successor);

            updateParent(successor, node.right);
            if (node.right != null) {
                node.right.parent = successor;
            }
            updateParent(successor, node.left);
            if (node.left != null) {
                node.left.parent = successor;
            }
            updateParent(node, null);
            successor.left = node.left;
            successor.right = node.right;
        }
    }

    @SuppressWarnings("unchecked")
    private Node findSuccessor(Node node) {
        if (isNull(node.right)) return findParent(node);
        Node current = node.right;
        while (!isNull(current.left)) {
            current = current.left;
        }
        return current;
    }

    @SuppressWarnings("unchecked")
    private void updateBalanceAfterRemove(Node node) {
        while (true) {
            if (!updateRotation(node)) return;
            node = findParent(node.parent);
        }
    }
}
