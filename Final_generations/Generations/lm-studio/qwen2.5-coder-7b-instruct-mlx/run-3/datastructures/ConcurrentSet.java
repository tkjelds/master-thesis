@ConcurrentSet.ThreadSafe
public class ConcurrentSet {
    @interface ThreadSafe {}

    private final Node head;
    private int size;

    public ConcurrentSet() {
        this.head = new Node();
        this.size = 0;
    }

    public void add(int value) {
        Node newNode = new Node(value);
        while (true) {
            Node current = head;
            Node next = null;

            synchronized (current.lock) {
                if ((next = current.next) != null && next.value >= value) {
                    continue;
                }
            }

            if (tryAdd(current, newNode)) {
                synchronized (newNode.lock) {
                    newNode.value = value;
                }
                return;
            }
        }
    }

    public boolean remove(int value) {
        while (true) {
            Node current = head;
            Node next = null;

            synchronized (current.lock) {
                if ((next = current.next) != null && next.value == value) {
                    break;
                } else if (next == null) {
                    return false;
                }
            }

            if (tryRemove(current, next)) {
                return true;
            }
        }
    }

    public boolean contains(int value) {
        Node current = head;
        while ((current = current.next) != null) {
            synchronized (current.lock) {
                if (current.value == value) {
                    return true;
                }
            }
        }
        return false;
    }

    public int size() {
        return size;
    }

    private boolean tryAdd(Node pred, Node succ) {
        synchronized (pred.lock) {
            if (pred.next == succ) {
                pred.next = succ;
                size++;
                return true;
            }
        }
        return false;
    }

    private boolean tryRemove(Node pred, Node succ) {
        synchronized (pred.lock) {
            if (pred.next == succ) {
                pred.next = succ.next;
                size--;
                return true;
            }
        }
        return false;
    }

    private static class Node {
        final Object lock = new Object();
        int value;
        Node next;

        Node() {}

        Node(int value) {
            this.value = value;
        }
    }

    public static void main(String[] args) {
        ConcurrentSet set = new ConcurrentSet();
        set.add(1);
        set.add(2);
        System.out.println(set.contains(1)); // true
        System.out.println(set.remove(2)); // true
        System.out.println(set.contains(2)); // false
    }
}
