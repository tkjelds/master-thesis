@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}


    private static final int STRIPES = 16; // power of two

    private static final class Node {
        Object item;
        int hash;
        Node prev;      // protected by list lock
        Node next;      // protected by list lock
        Node hashNext;  // protected by owning segment lock

        Node(Object item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    /** One independently locked hash-table segment; chains consist of list nodes themselves. */
    private static final class Segment {
        Node[] table = new Node[8];
        int count;

        private static int bucket(int hash, int len) {
            return (hash >>> 4) & (len - 1);
        }

        Node find(Object item, int hash) {
            Node n = table[bucket(hash, table.length)];
            while (n != null) {
                if (n.hash == hash && (n.item == item || item.equals(n.item))) {
                    return n;
                }
                n = n.hashNext;
            }
            return null;
        }

        void put(Node node) {
            if (count + 1 > table.length - (table.length >>> 2)) {
                resize();
            }
            int b = bucket(node.hash, table.length);
            node.hashNext = table[b];
            table[b] = node;
            count++;
        }

        void unlink(Node node) {
            int b = bucket(node.hash, table.length);
            Node cur = table[b];
            Node prev = null;
            while (cur != null) {
                if (cur == node) {
                    if (prev == null) {
                        table[b] = cur.hashNext;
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

        private void resize() {
            Node[] old = table;
            Node[] nt = new Node[old.length * 2];
            for (int i = 0; i < old.length; i++) {
                Node n = old[i];
                while (n != null) {
                    Node nx = n.hashNext;
                    int b = bucket(n.hash, nt.length);
                    n.hashNext = nt[b];
                    nt[b] = n;
                    n = nx;
                }
            }
            table = nt;
        }
    }

    // Lock order: listLock -> segment locks (ascending index). Value-only
    // lookups take just one segment lock.
    private final Object listLock = new Object();
    private final Segment[] segments = new Segment[STRIPES];
    private Node head;
    private Node tail;
    private int size;

    public HashedLinkedList() {
        for (int i = 0; i < STRIPES; i++) {
            segments[i] = new Segment();
        }
    }

    private static int spread(Object item) {
        int h = item.hashCode();
        return h ^ (h >>> 16);
    }

    private static int stripeOf(int hash) {
        return hash & (STRIPES - 1);
    }

    private Segment segOf(int hash) {
        return segments[stripeOf(hash)];
    }

    // ---- list helpers (list lock held) ----

    private void linkLast(Node n) {
        n.prev = tail;
        n.next = null;
        if (tail == null) {
            head = n;
        } else {
            tail.next = n;
        }
        tail = n;
        size++;
    }

    private void linkFirst(Node n) {
        n.next = head;
        n.prev = null;
        if (head == null) {
            tail = n;
        } else {
            head.prev = n;
        }
        head = n;
        size++;
    }

    private void linkBefore(Node n, Node succ) {
        Node pred = succ.prev;
        n.next = succ;
        n.prev = pred;
        succ.prev = n;
        if (pred == null) {
            head = n;
        } else {
            pred.next = n;
        }
        size++;
    }

    private void unlinkList(Node n) {
        Node p = n.prev;
        Node x = n.next;
        if (p == null) {
            head = x;
        } else {
            p.next = x;
        }
        if (x == null) {
            tail = p;
        } else {
            x.prev = p;
        }
        n.prev = null;
        n.next = null;
        size--;
    }

    private Node nodeAt(int index) {
        if (index < (size >>> 1)) {
            Node n = head;
            for (int i = 0; i < index; i++) {
                n = n.next;
            }
            return n;
        } else {
            Node n = tail;
            for (int i = size - 1; i > index; i--) {
                n = n.prev;
            }
            return n;
        }
    }

    /** Fast check without list lock. */
    private boolean present(Object item, int h) {
        Segment s = segOf(h);
        synchronized (s) {
            return s.find(item, h) != null;
        }
    }

    // ---- public API ----

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        int h = spread(item);
        if (present(item, h)) {
            return false;
        }
        Segment s = segOf(h);
        synchronized (listLock) {
            synchronized (s) {
                if (s.find(item, h) != null) {
                    return false;
                }
                Node n = new Node(item, h);
                linkLast(n);
                s.put(n);
                return true;
            }
        }
    }

    public boolean addFirst(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        int h = spread(item);
        if (present(item, h)) {
            return false;
        }
        Segment s = segOf(h);
        synchronized (listLock) {
            synchronized (s) {
                if (s.find(item, h) != null) {
                    return false;
                }
                Node n = new Node(item, h);
                linkFirst(n);
                s.put(n);
                return true;
            }
        }
    }

    public boolean insert(int index, T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        int h = spread(item);
        Segment s = segOf(h);
        synchronized (listLock) {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
            }
            synchronized (s) {
                if (s.find(item, h) != null) {
                    return false;
                }
                Node n = new Node(item, h);
                if (index == size) {
                    linkLast(n);
                } else {
                    linkBefore(n, nodeAt(index));
                }
                s.put(n);
                return true;
            }
        }
    }

    @SuppressWarnings("unchecked")
    public T get(int index) {
        synchronized (listLock) {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
            }
            return (T) nodeAt(index).item;
        }
    }

    @SuppressWarnings("unchecked")
    public T set(int index, T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        int h = spread(item);
        synchronized (listLock) {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
            }
            Node n = nodeAt(index);
            int oi = stripeOf(n.hash);
            int ni = stripeOf(h);
            Segment so = segments[oi];
            Segment sn = segments[ni];
            Segment first = oi <= ni ? so : sn;
            Segment second = oi <= ni ? sn : so;
            synchronized (first) {
                synchronized (second) {
                    Node ex = sn.find(item, h);
                    if (ex != null && ex != n) {
                        throw new IllegalArgumentException("Equal item exists at another position");
                    }
                    Object old = n.item;
                    so.unlink(n);
                    n.item = item;
                    n.hash = h;
                    sn.put(n);
                    return (T) old;
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    public T removeAt(int index) {
        synchronized (listLock) {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
            }
            Node n = nodeAt(index);
            return (T) removeNode(n);
        }
    }

    // list lock held
    private Object removeNode(Node n) {
        Segment s = segOf(n.hash);
        synchronized (s) {
            s.unlink(n);
        }
        unlinkList(n);
        return n.item;
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        int h = spread(item);
        if (!present(item, h)) {
            return false;
        }
        Segment s = segOf(h);
        synchronized (listLock) {
            synchronized (s) {
                Node n = s.find(item, h);
                if (n == null) {
                    return false;
                }
                s.unlink(n);
                unlinkList(n);
                return true;
            }
        }
    }

    @SuppressWarnings("unchecked")
    public T removeFirst() {
        synchronized (listLock) {
            if (head == null) {
                throw new IllegalStateException("List is empty");
            }
            return (T) removeNode(head);
        }
    }

    @SuppressWarnings("unchecked")
    public T removeLast() {
        synchronized (listLock) {
            if (tail == null) {
                throw new IllegalStateException("List is empty");
            }
            return (T) removeNode(tail);
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        return present(item, spread(item));
    }

    public int size() {
        synchronized (listLock) {
            return size;
        }
    }

    public Object[] snapshot() {
        synchronized (listLock) {
            Object[] arr = new Object[size];
            Node n = head;
            int i = 0;
            while (n != null) {
                arr[i++] = n.item;
                n = n.next;
            }
            return arr;
        }
    }
}
