import java.util.concurrent.locks.ReentrantLock;

interface Order<K> {
    int compare(K left, K right);
}

@Entry.ThreadSafe
class Entry<K, V> {
    @interface ThreadSafe {}

    private final K key;
    private final V value;

    public Entry(K key, V value) {
        this.key = key;
        this.value = value;
    }

    public K key() {
        return key;
    }

    public V value() {
        return value;
    }
}

@Snapshot.ThreadSafe
class Snapshot<K, V> {
    @interface ThreadSafe {}

    private final int size;
    private final TreeDictionary<K, V> dictionary;

    public Snapshot(int size, TreeDictionary<K, V> dictionary) {
        this.size = size;
        this.dictionary = new TreeDictionary<>(dictionary.order);
    }

    public int size() {
        return size;
    }

    public V get(K key) {
        return dictionary.get(key);
    }

    public Entry<K, V> entryAt(int index) {
        return dictionary.entryAt(index);
    }
}

@Node.ThreadSafe
class Node<K, V> {
    @interface ThreadSafe {}

    private final K key;
    private V value;
    private int count;
    private Node<K, V> left, right, parent;
    private boolean color;

    public Node(K key, V value) {
        this.key = key;
        this.value = value;
        this.count = 1;
        this.color = true; // Red
    }

    public K getKey() {
        return key;
    }

    public V getValue() {
        return value;
    }

    public void setValue(V value) {
        this.value = value;
    }

    public int getCount() {
        return count;
    }

    public void setCount(int count) {
        this.count = count;
    }

    public Node<K, V> getLeft() {
        return left;
    }

    public void setLeft(Node<K, V> left) {
        this.left = left;
    }

    public Node<K, V> getRight() {
        return right;
    }

    public void setRight(Node<K, V> right) {
        this.right = right;
    }

    public Node<K, V> getParent() {
        return parent;
    }

    public void setParent(Node<K, V> parent) {
        this.parent = parent;
    }

    public boolean isColor() {
        return color;
    }

    public void setColor(boolean color) {
        this.color = color;
    }
}

@TreeDictionary.ThreadSafe
class TreeDictionary<K, V> {
    @interface ThreadSafe {}

    private final Order<K> order;
    private Node<K, V> root;
    private int size;

    public TreeDictionary(Order<K> order) {
        this.order = order;
        this.root = null;
        this.size = 0;
    }

    private Node<K, V> rotateLeft(Node<K, V> node) {
        Node<K, V> right = node.getRight();
        node.setRight(right.getLeft());
        if (right.getLeft() != null) {
            right.getLeft().setParent(node);
        }
        right.setParent(node.getParent());
        if (node.getParent() == null) {
            this.root = right;
        } else if (node.equals(node.getParent().getLeft())) {
            node.getParent().setLeft(right);
        } else {
            node.getParent().setRight(right);
        }
        right.setLeft(node);
        node.setParent(right);
        right.setCount(node.getCount() + (node.getLeft() != null ? node.getLeft().getCount() : 0));
        node.setCount((node.getLeft() != null ? node.getLeft().getCount() : 0) + (node.getRight() != null ? node.getRight().getCount() : 1));
        return right;
    }

    private Node<K, V> rotateRight(Node<K, V> node) {
        Node<K, V> left = node.getLeft();
        node.setLeft(left.getRight());
        if (left.getRight() != null) {
            left.getRight().setParent(node);
        }
        left.setParent(node.getParent());
        if (node.getParent() == null) {
            this.root = left;
        } else if (node.equals(node.getParent().getRight())) {
            node.getParent().setRight(left);
        } else {
            node.getParent().setLeft(left);
        }
        left.setRight(node);
        node.setParent(left);
        left.setCount(node.getCount() + (node.getRight() != null ? node.getRight().getCount() : 0));
        node.setCount((node.getLeft() != null ? node.getLeft().getCount() : 0) + (node.getRight() != null ? node.getRight().getCount() : 1));
        return left;
    }

    private void flipColors(Node<K, V> node) {
        if (node == null || node.getParent() == null) return;
        node.setColor(!node.isColor());
        node.getLeft().setColor(!node.getLeft().isColor());
        node.getRight().setColor(!node.getRight().isColor());
    }

    private void fixUp(Node<K, V> node) {
        while (node != null && !node.isColor() && node.getParent() != null && !node.getParent().isColor()) {
            Node<K, V> parent = node.getParent();
            Node<K, V> grandparent = parent.getParent();
            if (parent.equals(grandparent.getLeft())) {
                Node<K, V> uncle = grandparent.getRight();
                if (uncle != null && !uncle.isColor()) {
                    parent.setColor(true);
                    uncle.setColor(true);
                    grandparent.setColor(false);
                    node = grandparent;
                } else {
                    if (node.equals(parent.getRight())) {
                        node = parent;
                        rotateLeft(node);
                    }
                    parent.setColor(true);
                    grandparent.setColor(false);
                    node = rotateRight(grandparent);
                }
            } else {
                Node<K, V> uncle = grandparent.getLeft();
                if (uncle != null && !uncle.isColor()) {
                    parent.setColor(true);
                    uncle.setColor(true);
                    grandparent.setColor(false);
                    node = grandparent;
                } else {
                    if (node.equals(parent.getLeft())) {
                        node = parent;
                        rotateRight(node);
                    }
                    parent.setColor(true);
                    grandparent.setColor(false);
                    node = rotateLeft(grandparent);
                }
            }
        }
    }

    private Node<K, V> insert(Node<K, V> node, K key, V value) {
        if (node == null) return new Node<>(key, value);
        int cmp = order.compare(key, node.getKey());
        if (cmp < 0) {
            Node<K, V> left = insert(node.getLeft(), key, value);
            node.setLeft(left);
            left.setParent(node);
        } else if (cmp > 0) {
            Node<K, V> right = insert(node.getRight(), key, value);
            node.setRight(right);
            right.setParent(node);
        } else {
            V oldValue = node.getValue();
            node.setValue(value);
            return node;
        }
        node.setCount(1 + (node.getLeft() != null ? node.getLeft().getCount() : 0) + (node.getRight() != null ? node.getRight().getCount() : 1));
        return fixUp(node);
    }

    private V get(Node<K, V> node, K key) {
        if (node == null) return null;
        int cmp = order.compare(key, node.getKey());
        if (cmp < 0) return get(node.getLeft(), key);
        else if (cmp > 0) return get(node.getRight(), key);
        return node.getValue();
    }

    private Node<K, V> delete(Node<K, V> node, K key) {
        if (node == null) return null;
        int cmp = order.compare(key, node.getKey());
        if (cmp < 0) {
            Node<K, V> left = delete(node.getLeft(), key);
            node.setLeft(left);
            if (left != null) left.setParent(node);
        } else if (cmp > 0) {
            Node<K, V> right = delete(node.getRight(), key);
            node.setRight(right);
            if (right != null) right.setParent(node);
        } else {
            if (node.getLeft() == null) return node.getRight();
            else if (node.getRight() == null) return node.getLeft();

            Node<K, V> successor = getMinNode(node.getRight());
            node.setKey(successor.getKey());
            node.setValue(successor.getValue());
            Node<K, V> right = delete(node.getRight(), successor.getKey());
            node.setRight(right);
            if (right != null) right.setParent(node);
        }
        return balance(node);
    }

    private Node<K, V> balance(Node<K, V> node) {
        if (node == null) return null;
        if (isRed(node.getRight()) && !isRed(node.getLeft())) {
            node = rotateLeft(node);
        }
        if (isRed(node.getLeft()) && isRed(node.getLeft().getLeft())) {
            node = rotateRight(node);
        }
        if (isRed(node.getLeft()) && isRed(node.getRight())) {
            flipColors(node);
        }
        node.setCount(1 + (node.getLeft() != null ? node.getLeft().getCount() : 0) + (node.getRight() != null ? node.getRight().getCount() : 1));
        return node;
    }

    private Node<K, V> getMinNode(Node<K, V> node) {
        while (node.getLeft() != null) {
            node = node.getLeft();
        }
        return node;
    }

    private boolean isRed(Node<K, V> node) {
        if (node == null) return false;
        return !node.isColor();
    }

    public V put(K key, V value) {
        if (key == null || value == null) throw new NullPointerException();
        ReentrantLock lock = new ReentrantLock();
        lock.lock();
        try {
            V oldValue = get(key);
            root = insert(root, key, value);
            size++;
        } finally {
            lock.unlock();
        }
        return oldValue;
    }

    public V get(K key) {
        if (key == null) throw new NullPointerException();
        ReentrantLock lock = new ReentrantLock();
        lock.lock();
        try {
            return get(root, key);
        } finally {
            lock.unlock();
        }
    }

    public V remove(K key) {
        if (key == null) throw new NullPointerException();
        ReentrantLock lock = new ReentrantLock();
        lock.lock();
        try {
            V value = get(key);
            root = delete(root, key);
            if (root != null) root.setColor(true);
            if (value != null) size--;
        } finally {
            lock.unlock();
        }
        return value;
    }

    public boolean containsKey(K key) {
        if (key == null) throw new NullPointerException();
        ReentrantLock lock = new ReentrantLock();
        lock.lock();
        try {
            return get(key) != null;
        } finally {
            lock.unlock();
        }
    }

    public int size() {
        return size;
    }

    private Node<K, V> entryAt(Node<K, V> node, int index) {
        if (node == null) return null;
        int leftCount = node.getLeft() != null ? node.getLeft().getCount() : 0;
        if (index == leftCount) return new Entry<>(node.getKey(), node.getValue());
        else if (index < leftCount) return entryAt(node.getLeft(), index);
        else return entryAt(node.getRight(), index - leftCount - 1);
    }

    public Entry<K, V> entryAt(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        ReentrantLock lock = new ReentrantLock();
        lock.lock();
        try {
            return entryAt(root, index);
        } finally {
            lock.unlock();
        }
    }

    private int rank(Node<K, V> node, K key) {
        if (node == null) return 0;
        int cmp = order.compare(key, node.getKey());
        if (cmp < 0) return rank(node.getLeft(), key);
        else if (cmp > 0) return 1 + (node.getLeft() != null ? node.getLeft().getCount() : 0) + rank(node.getRight(), key);
        else return (node.getLeft() != null ? node.getLeft().getCount() : 0);
    }

    public int rank(K key) {
        if (key == null) throw new NullPointerException();
        ReentrantLock lock = new ReentrantLock();
        lock.lock();
        try {
            return rank(root, key);
        } finally {
            lock.unlock();
        }
    }

    public Snapshot<K, V> snapshot() {
        ReentrantLock lock = new ReentrantLock();
        lock.lock();
        try {
            return new Snapshot<>(size, this);
        } finally {
            lock.unlock();
        }
    }
}
