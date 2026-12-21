import java.util.Objects;

@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}


    // Locking design:
    //  - The hash index is split into SEGMENTS independently locked segments.
    //    Each segment owns its own bucket table, count and resize.
    //  - A short-held listLock guards all links, endpoints and the size.
    //  - Lock order is always: segment(s) in ascending id, then listLock.
    //  - Operations on items in different segments run in parallel except for
    //    the brief list relinking step.
    //  - Positional operations first locate a node under listLock, release it,
    //    then take the needed segment lock followed by listLock, and re-validate.
    //    They retry if the list changed in between.

    private static final int SEGMENTS = 64;
    private static final int END = -1;

    private static final class Node<T> {
        T item;
        int hash;
        Node<T> prev;
        Node<T> next;
        Node<T> hashNext;
    }

    private static final class Segment<T> {
        final int id;
        Node<T>[] table;
        int count;

        @SuppressWarnings("unchecked")
        Segment(int id) {
            this.id = id;
            this.table = (Node<T>[]) new Node[8];
        }

        Node<T> find(Object item, int h) {
            Node<T> n = table[h & (table.length - 1)];
            while (n != null) {
                if (n.hash == h && (n.item == item || n.item.equals(item))) {
                    return n;
                }
                n = n.hashNext;
            }
            return null;
        }

        void insert(Node<T> node) {
            if (count + 1 > table.length - (table.length >> 2)) {
                resize();
            }
            int i = node.hash & (table.length - 1);
            node.hashNext = table[i];
            table[i] = node;
            count++;
        }

        void removeNode(Node<T> node) {
            int i = node.hash & (table.length - 1);
            Node<T> cur = table[i];
            Node<T> prev = null;
            while (cur != null) {
                if (cur == node) {
                    if (prev == null) {
                        table[i] = cur.hashNext;
                    } else {
                        prev.hashNext = cur.hashNext;
                    }
                    cur.hashNext = null;
                    count--;
                    return;
                }
                prev = cur;
                cur = cur.hashNext;
            }
        }

        @SuppressWarnings("unchecked")
        private void resize() {
            Node<T>[] old = table;
            Node<T>[] nt = (Node<T>[]) new Node[old.length * 2];
            int mask = nt.length - 1;
            for (int i = 0; i < old.length; i++) {
                Node<T> n = old[i];
                while (n != null) {
                    Node<T> nx = n.hashNext;
                    int j = n.hash & mask;
                    n.hashNext = nt[j];
                    nt[j] = n;
                    n = nx;
                }
            }
            table = nt;
        }
    }

    private final Segment<T>[] segments;
    private final Object listLock = new Object();
    private Node<T> head;
    private Node<T> tail;
    private volatile int size;

    @SuppressWarnings("unchecked")
    public HashedLinkedList() {
        segments = (Segment<T>[]) new Segment[SEGMENTS];
        for (int i = 0; i < SEGMENTS; i++) {
            segments[i] = new Segment<T>(i);
        }
    }

    private static int spread(Object item) {
        int h = item.hashCode() * 0x9E3779B9;
        return h ^ (h >>> 15);
    }

    private Segment<T> segFor(int spreadHash) {
        return segments[spreadHash >>> 26];
    }

    // Must hold listLock.
    private Node<T> nodeAt(int index) {
        int s = size;
        if (index < 0 || index >= s) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + s);
        }
        Node<T> n;
        if (index < (s >> 1)) {
            n = head;
            for (int i = 0; i < index; i++) n = n.next;
        } else {
            n = tail;
            for (int i = s - 1; i > index; i--) n = n.prev;
        }
        return n;
    }

    // Must hold listLock.
    private void unlink(Node<T> n) {
        if (n.prev == null) head = n.next; else n.prev.next = n.next;
        if (n.next == null) tail = n.prev; else n.next.prev = n.prev;
        n.prev = null;
        n.next = null;
        size = size - 1;
    }

    private boolean addInternal(int pos, T item) {
        if (item == null) throw new NullPointerException("item");
        int h = spread(item);
        Segment<T> seg = segFor(h);
        synchronized (seg) {
            synchronized (listLock) {
                if (pos != END && (pos < 0 || pos > size)) {
                    throw new IndexOutOfBoundsException("Index: " + pos + ", Size: " + size);
                }
                if (seg.find(item, h) != null) return false;
                Node<T> n = new Node<T>();
                n.item = item;
                n.hash = h;
                if (pos == END || pos == size) {
                    n.prev = tail;
                    if (tail == null) head = n; else tail.next = n;
                    tail = n;
                } else {
                    Node<T> at = nodeAt(pos);
                    n.next = at;
                    n.prev = at.prev;
                    if (at.prev == null) head = n; else at.prev.next = n;
                    at.prev = n;
                }
                size = size + 1;
                seg.insert(n);
                return true;
            }
        }
    }

    public boolean add(T item) {
        return addInternal(END, item);
    }

    public boolean addFirst(T item) {
        return addInternal(0, item);
    }

    public boolean insert(int index, T item) {
        if (item == null) throw new NullPointerException("item");
        if (index < 0) throw new IndexOutOfBoundsException("Index: " + index);
        return addInternal(index, item);
    }

    public T get(int index) {
        synchronized (listLock) {
            return nodeAt(index).item;
        }
    }

    public T set(int index, T item) {
        if (item == null) throw new NullPointerException("item");
        if (index < 0) throw new IndexOutOfBoundsException("Index: " + index);
        int h = spread(item);
        Segment<T> segNew = segFor(h);
        while (true) {
            Node<T> node;
            int oldHash;
            synchronized (listLock) {
                node = nodeAt(index);
                oldHash = node.hash;
            }
            Segment<T> segOld = segFor(oldHash);
            Segment<T> first = segOld.id <= segNew.id ? segOld : segNew;
            Segment<T> second = first == segOld ? segNew : segOld;
            synchronized (first) {
                synchronized (second) {
                    synchronized (listLock) {
                        Node<T> cur = nodeAt(index);
                        if (cur != node || node.hash != oldHash) {
                            continue; // changed concurrently; retry
                        }
                        Node<T> existing = segNew.find(item, h);
                        if (existing != null) {
                            if (existing != node) {
                                throw new IllegalArgumentException("Item already present at another position");
                            }
                            T prev = node.item;
                            node.item = item;
                            return prev;
                        }
                        T prev = node.item;
                        segOld.removeNode(node);
                        node.item = item;
                        node.hash = h;
                        segNew.insert(node);
                        return prev;
                    }
                }
            }
        }
    }

    public T removeAt(int index) {
        if (index < 0) throw new IndexOutOfBoundsException("Index: " + index);
        while (true) {
            Node<T> node;
            int h;
            synchronized (listLock) {
                node = nodeAt(index);
                h = node.hash;
            }
            Segment<T> seg = segFor(h);
            synchronized (seg) {
                synchronized (listLock) {
                    Node<T> cur = nodeAt(index);
                    if (cur != node || node.hash != h) continue;
                    unlink(node);
                    seg.removeNode(node);
                    return node.item;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException("item");
        int h = spread(item);
        Segment<T> seg = segFor(h);
        synchronized (seg) {
            Node<T> n = seg.find(item, h);
            if (n == null) return false;
            synchronized (listLock) {
                unlink(n);
            }
            seg.removeNode(n);
            return true;
        }
    }

    private T removeEnd(boolean first) {
        while (true) {
            Node<T> node;
            int h;
            synchronized (listLock) {
                node = first ? head : tail;
                if (node == null) throw new IllegalStateException("List is empty");
                h = node.hash;
            }
            Segment<T> seg = segFor(h);
            synchronized (seg) {
                synchronized (listLock) {
                    Node<T> cur = first ? head : tail;
                    if (cur == null) throw new IllegalStateException("List is empty");
                    if (cur != node || node.hash != h) continue;
                    unlink(node);
                    seg.removeNode(node);
                    return node.item;
                }
            }
        }
    }

    public T removeFirst() {
        return removeEnd(true);
    }

    public T removeLast() {
        return removeEnd(false);
    }

    public boolean contains(T item) {
        if (item == null) throw new NullPointerException("item");
        int h = spread(item);
        Segment<T> seg = segFor(h);
        synchronized (seg) {
            return seg.find(item, h) != null;
        }
    }

    public int size() {
        return size;
    }

    public Object[] snapshot() {
        synchronized (listLock) {
            Object[] arr = new Object[size];
            Node<T> n = head;
            int i = 0;
            while (n != null) {
                arr[i++] = n.item;
                n = n.next;
            }
            return arr;
        }
    }
}
