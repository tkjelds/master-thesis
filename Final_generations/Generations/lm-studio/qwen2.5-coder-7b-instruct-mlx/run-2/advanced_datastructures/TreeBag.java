interface Order<T> {
    int compare(T left, T right);
}

@Snapshot.ThreadSafe
class Snapshot<T> {
    @interface ThreadSafe {}

    private final TreeBag<T> bag;

    public Snapshot(TreeBag<T> bag) {
        this.bag = bag;
    }

    public int size() {
        return bag.size();
    }

    public int distinctSize() {
        return bag.distinctSize();
    }

    public int count(T item) {
        return bag.count(item);
    }

    public T get(int index) {
        return bag.get(index);
    }
}

@TreeBag.ThreadSafe
class TreeBag<T> {
    @interface ThreadSafe {}

    private final Order<T> order;
    private Node root = null;
    private int size = 0;

    public TreeBag(Order<T> order) {
        if (order == null) throw new NullPointerException("Order cannot be null");
        this.order = order;
    }

    private static class Node {
        T item;
        int count;
        Node left, right, parent;
        boolean red;

        Node(T item) {
            this.item = item;
            this.count = 1;
            this.left = null;
            this.right = null;
            this.parent = null;
            this.red = true;
        }
    }

    public void add(T item) {
        if (item == null) throw new NullPointerException("Item cannot be null");
        synchronized (this) {
            if ((root = add(root, item)) != null) {
                root.red = false;
            }
        }
    }

    private Node add(Node node, T item) {
        if (node == null) return new Node(item);

        int cmp = order.compare(item, node.item);
        if (cmp < 0) {
            node.left = add(node.left, item);
            node.left.parent = node;
        } else if (cmp > 0) {
            node.right = add(node.right, item);
            node.right.parent = node;
        } else {
            node.count++;
        }
        return fixAfterAddition(node);
    }

    private Node fixAfterAddition(Node x) {
        x.count++;
        size++;
        while (x != null && x.parent != null && x.parent.red) {
            if (parentOf(x) == leftOf(parentOf(parentOf(x)))) {
                Node y = rightOf(parentOf(parentOf(x)));
                if (y != null && y.red) {
                    setColor(parentOf(x), false);
                    setColor(y, false);
                    setColor(parentOf(parentOf(x)), true);
                    x = parentOf(parentOf(x));
                } else {
                    if (x == rightOf(parentOf(x))) {
                        x = parentOf(x);
                        rotateLeft(x);
                    }
                    setColor(parentOf(x), false);
                    setColor(parentOf(parentOf(x)), true);
                    rotateRight(parentOf(parentOf(x)));
                }
            } else {
                Node y = leftOf(parentOf(parentOf(x)));
                if (y != null && y.red) {
                    setColor(parentOf(x), false);
                    setColor(y, false);
                    setColor(parentOf(parentOf(x)), true);
                    x = parentOf(parentOf(x));
                } else {
                    if (x == leftOf(parentOf(x))) {
                        x = parentOf(x);
                        rotateRight(x);
                    }
                    setColor(parentOf(x), false);
                    setColor(parentOf(parentOf(x)), true);
                    rotateLeft(parentOf(parentOf(x)));
                }
            }
        }
        return root;
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException("Item cannot be null");
        synchronized (this) {
            if ((root = remove(root, item)) != null) {
                root.red = false;
            }
        }
        return size > 0;
    }

    private Node remove(Node node, T item) {
        if (node == null) return null;

        int cmp = order.compare(item, node.item);
        if (cmp < 0) {
            node.left = remove(node.left, item);
        } else if (cmp > 0) {
            node.right = remove(node.right, item);
        } else {
            if (--node.count > 0) return node;
            Node left = node.left, right = node.right;
            if (left == null) return right;
            else if (right == null) return left;

            Node sibling = rightOf(left);
            if (!left.red && (sibling == null || !sibling.red)) {
                left.right = new Node(null);
                fixAfterRedDeletion(left);
            }
            node.item = itemOf(right);

            left.right = remove(left.right, item);
        }
        return node;
    }

    private void fixAfterRedDeletion(Node x) {
        if (x == null || colorOf(x)) return;
        Node parent = parentOf(x), sib = siblingOf(x);

        if (sib == null) {
            fixAfterRedDeletion(parent);
        } else {
            if (colorOf(sib)) {
                setColor(parent, true);
                setColor(sib, false);
                rotateLeft(parent);
                fixAfterRedDeletion(x);
            } else {
                boolean sibLeftRed = colorOf(leftOf(sib)), sibRightRed = colorOf(rightOf(sib));

                if (sibLeftRed && !sibRightRed) {
                    setColor(rightOf(sib), false);
                    setColor(sib, true);
                    rotateRight(sib);
                    sib = parentOf(x).right;
                }

                setColor(sib, colorOf(parent));
                setColor(parent, false);
                if (sibRightRed) setColor(leftOf(sib), false);

                rotateLeft(parent);
            }
        }
    }

    public int count(T item) {
        if (item == null) throw new NullPointerException("Item cannot be null");
        synchronized (this) {
            Node node = search(root, item);
            return node != null ? node.count : 0;
        }
    }

    public int size() {
        synchronized (this) {
            return this.size;
        }
    }

    public int distinctSize() {
        synchronized (this) {
            return countDistinct(root);
        }
    }

    private int countDistinct(Node node) {
        if (node == null) return 0;
        return countDistinct(node.left) + (countDistinct(node.right) + node.count);
    }

    public T get(int index) {
        if (index < 0 || index >= size()) throw new IndexOutOfBoundsException("Index out of bounds");
        synchronized (this) {
            return get(root, index);
        }
    }

    private T get(Node node, int index) {
        if (node == null) return null;

        int leftSize = count(node.left);
        if (index < leftSize) return get(node.left, index);
        else if (index == leftSize) return node.item;
        else return get(node.right, index - leftSize - 1);
    }

    public int rank(T item) {
        if (item == null) throw new NullPointerException("Item cannot be null");
        synchronized (this) {
            return rank(root, item);
        }
    }

    private int rank(Node node, T item) {
        if (node == null) return 0;

        int cmp = order.compare(item, node.item);
        if (cmp < 0) return rank(node.left, item);
        else {
            int leftSize = count(node.left);
            if (cmp == 0) return leftSize + rank(node.right, item);
            else return leftSize + node.count + rank(node.right, item);
        }
    }

    public Snapshot<T> snapshot() {
        synchronized (this) {
            return new Snapshot<>(this);
        }
    }

    private static <T> Node itemOf(Node x) {
        return (Node)x;
    }

    private static <T> Node parentOf(Node x) {
        return (Node)x.parent;
    }

    private static <T> boolean colorOf(Node x) {
        return (x == null ? true : x.red);
    }

    private static <T> Node leftOf(Node x) {
        return (Node)x.left;
    }

    private static <T> Node rightOf(Node x) {
        return (Node)x.right;
    }

    private static <T> void setColor(Node x, boolean color) {
        if (x != null) x.red = color;
    }

    private static <T> Node siblingOf(Node x) {
        return (Node)((x == null || x.parent == null) ? null : (parentOf(x) == leftOf(parentOf(x)) ? rightOf(parentOf(x)) : leftOf(parentOf(x))));
    }

    private void rotateLeft(Node x) {
        Node y = rightOf(x);
        x.right = leftOf(y);
        if (leftOf(y) != null) leftOf(y).parent = x;
        y.parent = parentOf(x);
        if (x.parent == null) root = y;
        else if (x == leftOf(parentOf(x))) leftOf(parentOf(x)) = y;
        else rightOf(parentOf(x)) = y;
        y.left = x;
        x.parent = y;
    }

    private void rotateRight(Node x) {
        Node y = leftOf(x);
        x.left = rightOf(y);
        if (rightOf(y) != null) rightOf(y).parent = x;
        y.parent = parentOf(x);
        if (x.parent == null) root = y;
        else if (x == rightOf(parentOf(x))) rightOf(parentOf(x)) = y;
        else leftOf(parentOf(x)) = y;
        y.right = x;
        x.parent = y;
    }

    private Node search(Node node, T item) {
        if (node == null || order.compare(item, node.item) == 0) return node;
        int cmp = order.compare(item, node.item);
        if (cmp < 0) return search(node.left, item);
        else return search(node.right, item);
    }
}
