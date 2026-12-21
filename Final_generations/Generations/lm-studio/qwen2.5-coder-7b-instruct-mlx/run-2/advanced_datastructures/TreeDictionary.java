import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@Order.ThreadSafe
class Order<K> {
    @interface ThreadSafe {}

    public abstract int compare(K left, K right);
}

interface Entry<K, V> {
    K key();
    V value();
    boolean equals(Object obj);
    int hashCode();
}

@Snapshot.ThreadSafe
class Snapshot<K, V> {
    @interface ThreadSafe {}

    public abstract int size();
    public abstract V get(K key);
    public abstract Entry<K, V> entryAt(int index);
}

@TreeDictionary.ThreadSafe
class TreeDictionary<K, V> {
    @interface ThreadSafe {}

    private static final int RED = 0;
    private static final int BLACK = 1;

    private static class TreeNode<K, V> {
        K key;
        V value;
        int color;
        AtomicInteger size;
        AtomicReference<TreeNode<K, V>> left;
        AtomicReference<TreeNode<K, V>> right;

        TreeNode(K key, V value) {
            this.key = key;
            this.value = value;
            this.color = BLACK;
            this.size = new AtomicInteger(1);
            this.left = new AtomicReference<>(null);
            this.right = new AtomicReference<>(null);
        }

        int getColor() {
            return color;
        }

        void setColor(int color) {
            this.color = color;
        }

        TreeNode<K, V> getLeft() {
            return left.get();
        }

        void setLeft(TreeNode<K, V> left) {
            this.left.set(left);
            updateSize();
        }

        TreeNode<K, V> getRight() {
            return right.get();
        }

        void setRight(TreeNode<K, V> right) {
            this.right.set(right);
            updateSize();
        }

        int getSize() {
            return size.get();
        }

        void updateSize() {
            size.set(1 + (getLeft() != null ? getLeft().getSize() : 0) + (getRight() != null ? getRight().getSize() : 0));
        }
    }

    private final Order<K> order;
    private AtomicReference<TreeNode<K, V>> root;

    public TreeDictionary(Order<K> order) {
        this.order = order;
        this.root = new AtomicReference<>(null);
    }

    private TreeNode<K, V> rotateLeft(TreeNode<K, V> node) {
        TreeNode<K, V> right = node.getRight();
        TreeNode<K, V> leftOfRight = right.getLeft();

        right.setLeft(node);
        node.setRight(leftOfRight);

        node.updateSize();
        right.updateSize();

        return right;
    }

    private TreeNode<K, V> rotateRight(TreeNode<K, V> node) {
        TreeNode<K, V> left = node.getLeft();
        TreeNode<K, V> rightOfLeft = left.getRight();

        left.setRight(node);
        node.setLeft(rightOfLeft);

        node.updateSize();
        left.updateSize();

        return left;
    }

    private TreeNode<K, V> balance(TreeNode<K, V> node) {
        if (node == null) return null;

        int leftColor = (node.getLeft() != null ? node.getLeft().getColor() : BLACK);
        int rightColor = (node.getRight() != null ? node.getRight().getColor() : BLACK);

        if (rightColor == RED && leftColor != RED) {
            if ((node.getRight().getLeft() != null ? node.getRight().getLeft().getColor() : BLACK) == RED) {
                node.setRight(rotateRight(node.getRight()));
            }
            node = rotateLeft(node);
        }

        if (leftColor == RED && leftColor == (node.getLeft().getLeft() != null ? node.getLeft().getLeft().getColor() : BLACK)) {
            node.setLeft(rotateRight(node.getLeft()));
            node = rotateLeft(node);
        }

        if (leftColor == RED && rightColor == BLACK) {
            node.setColor(RED);
            node.getLeft().setColor(BLACK);
        }

        return node;
    }

    public V put(K key, V value) {
        if (key == null || value == null) throw new NullPointerException();

        root = new AtomicReference<>(put(root.get(), key, value));
    }

    private TreeNode<K, V> put(TreeNode<K, V> node, K key, V value) {
        if (node == null) return new TreeNode<>(key, value);

        int cmp = order.compare(key, node.key);
        if (cmp < 0) {
            node.setLeft(put(node.getLeft(), key, value));
        } else if (cmp > 0) {
            node.setRight(put(node.getRight(), key, value));
        } else {
            V oldValue = node.value;
            node.setValue(value);
            return node;
        }

        return balance(node);
    }

    public V get(K key) {
        if (key == null) throw new NullPointerException();

        return get(root.get(), key);
    }

    private V get(TreeNode<K, V> node, K key) {
        if (node == null) return null;

        int cmp = order.compare(key, node.key);
        if (cmp < 0) {
            return get(node.getLeft(), key);
        } else if (cmp > 0) {
            return get(node.getRight(), key);
        } else {
            return node.value;
        }
    }

    public V remove(K key) {
        if (key == null) throw new NullPointerException();

        TreeNode<K, V> node = root.get();
        if (node != null) {
            TreeNode<K, V> result = remove(node, key);
            root.set(result);
            return node.value;
        }
        return null;
    }

    private TreeNode<K, V> remove(TreeNode<K, V> node, K key) {
        if (node == null) return null;

        int cmp = order.compare(key, node.key);
        if (cmp < 0) {
            node.setLeft(remove(node.getLeft(), key));
        } else if (cmp > 0) {
            node.setRight(remove(node.getRight(), key));
        } else {
            if (node.getLeft() == null) {
                return node.getRight();
            } else if (node.getRight() == null) {
                return node.getLeft();
            } else {
                TreeNode<K, V> successor = getMin(node.getRight());
                node.key = successor.key;
                node.value = successor.value;
                node.setRight(remove(node.getRight(), successor.key));
            }
        }

        return balance(node);
    }

    private TreeNode<K, V> getMin(TreeNode<K, V> node) {
        while (node.getLeft() != null) {
            node = node.getLeft();
        }
        return node;
    }

    public boolean containsKey(K key) {
        if (key == null) throw new NullPointerException();

        return get(root.get(), key) != null;
    }

    public int size() {
        if (root.get() == null) return 0;
        return root.get().getSize();
    }

    public Entry<K, V> entryAt(int index) {
        if (index < 0 || index >= size()) throw new IndexOutOfBoundsException();

        return entryAt(root.get(), index);
    }

    private Entry<K, V> entryAt(TreeNode<K, V> node, int index) {
        if (node == null) return null;

        int leftSize = (node.getLeft() != null ? node.getLeft().getSize() : 0);
        if (index < leftSize) {
            return entryAt(node.getLeft(), index);
        } else if (index > leftSize) {
            return entryAt(node.getRight(), index - leftSize - 1);
        } else {
            return new Entry<K, V>() {
                @Override
                public K key() {
                    return node.key;
                }

                @Override
                public V value() {
                    return node.value;
                }

                @Override
                public boolean equals(Object obj) {
                    if (this == obj) return true;
                    if (obj == null || getClass() != obj.getClass()) return false;
                    Entry<?, ?> entry = (Entry<?, ?>) obj;
                    return key.equals(entry.key()) && value.equals(entry.value());
                }

                @Override
                public int hashCode() {
                    return key.hashCode() ^ value.hashCode();
                }
            };
        }
    }

    public int rank(K key) {
        if (key == null) throw new NullPointerException();

        return rank(root.get(), key, 0);
    }

    private int rank(TreeNode<K, V> node, K key, int count) {
        if (node == null) return count;

        int cmp = order.compare(key, node.key);
        if (cmp < 0) {
            return rank(node.getLeft(), key, count);
        } else if (cmp > 0) {
            return rank(node.getRight(), key, count + 1 + (node.getLeft() != null ? node.getLeft().getSize() : 0));
        } else {
            return count + (node.getLeft() != null ? node.getLeft().getSize() : 0);
        }
    }

    public Snapshot<K, V> snapshot() {
        return new Snapshot<K, V>() {
            @Override
            public int size() {
                return TreeDictionary.this.size();
            }

            @Override
            public V get(K key) {
                return TreeDictionary.this.get(key);
            }

            @Override
            public Entry<K, V> entryAt(int index) {
                return TreeDictionary.this.entryAt(index);
            }
        };
    }
}
