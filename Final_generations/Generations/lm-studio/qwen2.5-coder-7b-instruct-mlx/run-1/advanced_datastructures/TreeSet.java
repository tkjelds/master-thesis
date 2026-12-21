import java.util.NoSuchElementException;

interface Order<T> {
    int compare(T left, T right);
}

@TreeSet.ThreadSafe
class TreeSet<T> {
    @interface ThreadSafe {}

    private static class Node<T> {
        final T item;
        Node<T> left, right, parent;
        int size = 1;
        boolean color; // true for red, false for black

        Node(T item, Node<T> parent) {
            this.item = item;
            this.parent = parent;
        }
    }

    private final Order<T> order;
    private Node<T> root = null;
    private volatile int size = 0;

    public TreeSet(Order<T> order) {
        if (order == null) throw new NullPointerException("Order cannot be null");
        this.order = order;
    }

    public synchronized boolean add(T item) {
        if (item == null) throw new NullPointerException("Item cannot be null");
        Node<T> current = root, parent = null;
        while (current != null) {
            int cmp = order.compare(item, current.item);
            if (cmp == 0) return false;
            parent = current;
            current = cmp < 0 ? current.left : current.right;
        }
        Node<T> newNode = new Node<>(item, parent);
        if (parent == null) {
            root = newNode;
        } else {
            if (order.compare(item, parent.item) < 0) parent.left = newNode;
            else parent.right = newNode;
        }
        fixAfterInsertion(newNode);
        size++;
        return true;
    }

    private void fixAfterInsertion(Node<T> node) {
        while (node != null && node.parent.color) {
            if (node.parent == node.parent.parent.left) {
                Node<T> uncle = node.parent.parent.right;
                if (uncle != null && uncle.color) {
                    uncle.color = false;
                    node.parent.color = false;
                    node.parent.parent.color = true;
                    node = node.parent.parent;
                } else {
                    if (node == node.parent.right) {
                        node = node.parent;
                        rotateLeft(node);
                    }
                    node.parent.color = false;
                    node.parent.parent.color = true;
                    rotateRight(node.parent.parent);
                }
            } else {
                Node<T> uncle = node.parent.parent.left;
                if (uncle != null && uncle.color) {
                    uncle.color = false;
                    node.parent.color = false;
                    node.parent.parent.color = true;
                    node = node.parent.parent;
                } else {
                    if (node == node.parent.left) {
                        node = node.parent;
                        rotateRight(node);
                    }
                    node.parent.color = false;
                    node.parent.parent.color = true;
                    rotateLeft(node.parent.parent);
                }
            }
        }
        root.color = false;
    }

    public synchronized boolean remove(T item) {
        if (item == null) throw new NullPointerException("Item cannot be null");
        Node<T> node = root;
        while (node != null) {
            int cmp = order.compare(item, node.item);
            if (cmp == 0) break;
            node = cmp < 0 ? node.left : node.right;
        }
        if (node == null) return false;
        Node<T> toBeDeleted = node;
        boolean color = toBeDeleted.color;
        if (node.left == null) {
            Node<T> child = node.right;
            replaceNode(node, child);
        } else if (node.right == null) {
            Node<T> child = node.left;
            replaceNode(node, child);
        } else {
            Node<T> successor = getSuccessor(node);
            boolean successorColor = successor.color;
            Node<T> child = successor.right;
            replaceNode(successor, child);
            successor.color = node.color;
            node.item = successor.item;
        }
        if (color) fixAfterDeletion(toBeDeleted);
        size--;
        return true;
    }

    private void fixAfterDeletion(Node<T> node) {
        while (node != null && !node.color) {
            if (node == root) break;
            Node<T> parent = node.parent, sibling = getSibling(node);
            boolean siblingColor = sibling.color;
            if (siblingColor) {
                parent.color = true;
                sibling.color = false;
                rotate(dir(parent, node), parent);
                sibling = getSibling(node);
            }
            Node<T> leftChild = sibling.left, rightChild = sibling.right;
            boolean leftChildColor = leftChild != null ? leftChild.color : false,
                    rightChildColor = rightChild != null ? rightChild.color : false;
            if (!leftChildColor && !rightChildColor) {
                sibling.color = true;
                node = parent;
            } else {
                if (!rightChildColor) {
                    leftChild.color = false;
                    sibling.color = true;
                    rotate(dir(parent, sibling), sibling);
                    sibling = parent.right;
                }
                sibling.color = parent.color;
                parent.color = false;
                rightChildColor = sibling.right != null ? sibling.right.color : false;
                if (rightChildColor) {
                    leftChild = sibling.left;
                    leftChild.color = false;
                    sibling.right.color = false;
                    rotate(0, parent);
                }
                node = root;
            }
        }
        if (node != null) node.color = false;
    }

    private Node<T> getSuccessor(Node<T> node) {
        Node<T> current = node.right;
        while (current.left != null) current = current.left;
        return current;
    }

    private void replaceNode(Node<T> old, Node<T> newChild) {
        if (old.left != null) old.left.parent = newChild;
        if (old.right != null) old.right.parent = newChild;
        if (old == root) {
            root = newChild;
        } else {
            int dir = dir(old.parent, old), parentColor = old.color;
            if (newChild != null) newChild.color = parentColor;
            replace(old, dir, newChild);
        }
    }

    private int dir(Node<T> parent, Node<T> child) {
        return parent.left == child ? 0 : 1;
    }

    private Node<T> getSibling(Node<T> node) {
        return dir(node.parent, node) == 0 ? node.parent.right : node.parent.left;
    }

    private void rotate(int dir, Node<T> x) {
        int othDir = 1 - dir;
        Node<T> parent = x.parent, y = x.children[othDir];
        replace(x, dir, y);
        Node<T> tmp1 = y.children[othDir], tmp2 = parent.children[dir];
        replace(x, othDir, null);
        replace(y, dir, tmp2);
        replace(tmp1, 0, x);
        y.color = x.color;
        x.color = true;
    }

    private void replace(Node<T> old, int dir, Node<T> newChild) {
        if (newChild != null) newChild.parent = old;
        Node<T> parent = old.parent;
        if (parent != null) parent.children[dir] = newChild;
        else root = newChild;
    }

    public synchronized boolean contains(T item) {
        if (item == null) throw new NullPointerException("Item cannot be null");
        Node<T> current = root;
        while (current != null) {
            int cmp = order.compare(item, current.item);
            if (cmp == 0) return true;
            current = cmp < 0 ? current.left : current.right;
        }
        return false;
    }

    public synchronized int size() {
        return size;
    }

    public synchronized T get(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException("Index out of bounds");
        Node<T> current = root;
        while (true) {
            int leftSize = (current.left != null) ? current.left.size : 0;
            int rank = leftSize + (current == root ? 0 : 1);
            if (index == rank - 1) return current.item;
            else if (index < rank - 1) {
                if (current.left == null) throw new NoSuchElementException("Item not found");
                current = current.left;
            } else {
                index -= rank;
                if (current.right == null) throw new NoSuchElementException("Item not found");
                current = current.right;
            }
        }
    }

    public synchronized int rank(T item) {
        if (item == null) throw new NullPointerException("Item cannot be null");
        Node<T> current = root;
        int rank = 0;
        while (current != null) {
            int cmp = order.compare(item, current.item);
            if (cmp == 0) return rank;
            else if (cmp < 0) {
                if (current.left == null) break;
                current = current.left;
            } else {
                rank += (current.left != null ? current.left.size : 0) + 1;
                if (current.right == null) break;
                current = current.right;
            }
        }
        throw new NoSuchElementException("Item not found");
    }

    public synchronized Snapshot<T> snapshot() {
        return new Snapshot<>(this);
    }

    private static class Snapshot<T> {
        private final TreeSet<T> set;
        private final int size;

        public Snapshot(TreeSet<T> set) {
            this.set = set;
            this.size = set.size();
        }

        public int size() {
            return size;
        }

        public T get(int index) {
            if (index < 0 || index >= size) throw new IndexOutOfBoundsException("Index out of bounds");
            Node<T> current = set.root;
            while (true) {
                int leftSize = (current.left != null) ? current.left.size : 0;
                int rank = leftSize + (current == set.root ? 0 : 1);
                if (index == rank - 1) return current.item;
                else if (index < rank - 1) {
                    if (current.left == null) break;
                    current = current.left;
                } else {
                    index -= rank;
                    if (current.right == null) break;
                    current = current.right;
                }
            }
            throw new NoSuchElementException("Item not found");
        }

        public boolean contains(T item) {
            if (item == null) throw new NullPointerException("Item cannot be null");
            Node<T> current = set.root;
            while (current != null) {
                int cmp = set.order.compare(item, current.item);
                if (cmp == 0) return true;
                else if (cmp < 0) {
                    if (current.left == null) break;
                    current = current.left;
                } else {
                    if (current.right == null) break;
                    current = current.right;
                }
            }
            return false;
        }
    }
}
