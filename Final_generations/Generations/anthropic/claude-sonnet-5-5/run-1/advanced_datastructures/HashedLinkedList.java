import java.lang.reflect.Array;

@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}


    private static final int SEGMENTS = 64; // power of two
    private static final int INITIAL_TABLE = 8;

    private static final class Node<T> {
        T item;
        int hash;
        Node<T> prev;
        Node<T> next;
        Node<T> hashNext;

        Node(T item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    // Each segment is its own hash table, guarded by its own monitor.
    private static final class Segment<T> {
        Node<T>[] table;
        int count;

        @SuppressWarnings("unchecked")
        Segment() {
            table = (Node<T>[]) new Node[INITIAL_TABLE];
        }

        Node<T> find(Object item, int h) {
            Node<T>[] t = table;
            for (Node<T> n = t[h & (t.length - 1)]; n != null; n = n.hashNext) {
                if (n.hash == h && (n.item == item || item.equals(n.item))) {
                    return n;
                }
            }
            return null;
        }

        void put(Node<T> node) {
            if (count + 1 > table.length - (table.length >>> 2)) {
                resize();
            }
            int idx = node.hash & (table.length - 1);
            node.hashNext = table[idx];
            table[idx] = node;
            count++;
        }

        void remove(Node<T> node) {
            int idx = node.hash & (table.length - 1);
            Node<T> prev = null;
            for (Node<T> n = table[idx]; n != null; prev = n, n = n.hashNext) {
                if (n == node) {
                    if (prev == null) {
                        table[idx] = n.hashNext;
                    } else {
                        prev.hashNext = n.hashNext;
                    }
                    n.hashNext = null;
                    count--;
                    return;
                }
            }
        }

        @SuppressWarnings("unchecked")
        private void resize() {
            Node<T>[] old = table;
            Node<T>[] nt = (Node<T>[]) new Node[old.length * 2];
            for (int i = 0; i < old.length; i++) {
                Node<T> n = old[i];
                while (n != null) {
                    Node<T> nx = n.hashNext;
                    int idx = n.hash & (nt.length - 1);
                    n.hashNext = nt[idx];
                    nt[idx] = n;
                    n = nx;
                }
            }
            table = nt;
        }
    }

    private final Segment<T>[] segments;
    private final Object listLock = new Object(); // guards links, head, tail, size
    private Node<T> head;
    private Node<T> tail;
    private volatile int size;

    @SuppressWarnings("unchecked")
    public HashedLinkedList() {
        segments = (Segment<T>[]) new Segment[SEGMENTS];
        for (int i = 0; i < SEGMENTS; i++) {
            segments[i] = new Segment<T>();
        }
    }

    private static int hash(Object o) {
        int h = o.hashCode();
        h *= 0x9E3779B9;
        h ^= (h >>> 16);
        return h;
    }

    private static int segIndex(int h) {
        return (h >>> 26) & (SEGMENTS - 1);
    }

    // ---- list helpers; callers hold listLock ----

    private Node<T> nodeAt(int index) {
        Node<T> n;
        if (index < (size >>> 1)) {
            n = head;
            for (int i = 0; i < index; i++) n = n.next;
        } else {
            n = tail;
            for (int i = size - 1; i > index; i--) n = n.prev;
        }
        return n;
    }

    private void linkBefore(Node<T> node, Node<T> succ) {
        if (succ == null) {
            node.prev = tail;
            node.next = null;
            if (tail == null) head = node; else tail.next = node;
            tail = node;
        } else {
            Node<T> p = succ.prev;
            node.prev = p;
            node.next = succ;
            succ.prev = node;
            if (p == null) head = node; else p.next = node;
        }
        size++;
    }

    private void unlink(Node<T> n) {
        Node<T> p = n.prev, x = n.next;
        if (p == null) head = x; else p.next = x;
        if (x == null) tail = p; else x.prev = p;
        n.prev = null;
        n.next = null;
        size--;
    }

    // ---- public operations ----

    public boolean add(T item) {
        if (item == null) throw new NullPointerException();
        return insertImpl(-1, item, false);
    }

    public boolean addFirst(T item) {
        if (item == null) throw new NullPointerException();
        return insertImpl(0, item, true);
    }

    public boolean insert(int index, T item) {
        if (item == null) throw new NullPointerException();
        return insertImpl(index, item, true);
    }

    // index == -1 with positional == false means append
    private boolean insertImpl(int index, T item, boolean positional) {
        int h = hash(item);
        Segment<T> seg = segments[segIndex(h)];
        synchronized (seg) {
            synchronized (listLock) {
                if (positional && (index < 0 || index > size)) {
                    throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
                }
                if (seg.find(item, h) != null) return false;
                Node<T> node = new Node<T>(item, h);
                Node<T> succ = (!positional || index == size) ? null : (index == 0 ? head : nodeAt(index));
                linkBefore(node, succ);
                seg.put(node);
                return true;
            }
        }
    }

    public T get(int index) {
        synchronized (listLock) {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
            }
            return nodeAt(index).item;
        }
    }

    public T set(int index, T item) {
        if (item == null) throw new NullPointerException();
        int h = hash(item);
        int newSeg = segIndex(h);
        for (;;) {
            Node<T> node;
            T old;
            synchronized (listLock) {
                if (index < 0 || index >= size) {
                    throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
                }
                node = nodeAt(index);
                old = node.item;
            }
            int oldSeg = segIndex(hash(old));
            int lo = Math.min(newSeg, oldSeg);
            int hi = Math.max(newSeg, oldSeg);
            synchronized (segments[lo]) {
                synchronized (segments[hi]) {
                    synchronized (listLock) {
                        if (index >= size) continue;
                        if (nodeAt(index) != node || node.item != old) continue;
                        Segment<T> ns = segments[newSeg];
                        Node<T> existing = ns.find(item, h);
                        if (existing != null && existing != node) {
                            throw new IllegalArgumentException("Item already present at another position");
                        }
                        if (existing == node) {
                            node.item = item;
                            return old;
                        }
                        segments[oldSeg].remove(node);
                        node.item = item;
                        node.hash = h;
                        ns.put(node);
                        return old;
                    }
                }
            }
        }
    }

    public T removeAt(int index) {
        for (;;) {
            Node<T> node;
            T old;
            synchronized (listLock) {
                if (index < 0 || index >= size) {
                    throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
                }
                node = nodeAt(index);
                old = node.item;
            }
            Segment<T> seg = segments[segIndex(hash(old))];
            synchronized (seg) {
                synchronized (listLock) {
                    if (index < size && nodeAt(index) == node && node.item == old) {
                        unlink(node);
                        seg.remove(node);
                        return old;
                    }
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException();
        int h = hash(item);
        Segment<T> seg = segments[segIndex(h)];
        synchronized (seg) {
            Node<T> node = seg.find(item, h);
            if (node == null) return false;
            synchronized (listLock) {
                unlink(node);
            }
            seg.remove(node);
            return true;
        }
    }

    public T removeFirst() {
        return removeEnd(true);
    }

    public T removeLast() {
        return removeEnd(false);
    }

    private T removeEnd(boolean first) {
        for (;;) {
            Node<T> node;
            T old;
            synchronized (listLock) {
                node = first ? head : tail;
                if (node == null) throw new IllegalStateException("List is empty");
                old = node.item;
            }
            Segment<T> seg = segments[segIndex(hash(old))];
            synchronized (seg) {
                synchronized (listLock) {
                    Node<T> cur = first ? head : tail;
                    if (cur == node && node.item == old) {
                        unlink(node);
                        seg.remove(node);
                        return old;
                    }
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) throw new NullPointerException();
        int h = hash(item);
        Segment<T> seg = segments[segIndex(h)];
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
            int i = 0;
            for (Node<T> n = head; n != null; n = n.next) {
                arr[i++] = n.item;
            }
            return arr;
        }
    }
}
