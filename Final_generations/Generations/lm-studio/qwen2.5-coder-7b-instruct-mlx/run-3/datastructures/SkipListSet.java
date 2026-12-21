@SkipListSet.ThreadSafe
public class SkipListSet<E extends Comparable<E>> {
    @interface ThreadSafe {}

    static final int MAX_LEVEL = 16;
    private Node<E> head;

    public SkipListSet() {
        head = new Node<>(null, MAX_LEVEL);
    }

    private static class Node<E> {
        E value;
        Node<E>[] next;

        @SuppressWarnings("unchecked")
        Node(E value, int level) {
            this.value = value;
            next = new Node[level];
        }
    }

    public synchronized boolean add(E element) {
        if (contains(element)) {
            return false;
        }

        Node<E>[] update = new Node[MAX_LEVEL];
        Node<E> current = head;
        int level = MAX_LEVEL - 1;

        while (level >= 0) {
            while (current.next[level] != null && current.next[level].value.compareTo(element) < 0) {
                current = current.next[level];
            }
            update[level] = current;
            level--;
        }

        int newLevel = randomLevel();
        if (newLevel > MAX_LEVEL - 1) {
            newLevel = MAX_LEVEL - 1;
        }

        Node<E> newNode = new Node<>(element, newLevel + 1);

        for (int i = 0; i <= newLevel; i++) {
            newNode.next[i] = update[i].next[i];
            update[i].next[i] = newNode;
        }

        return true;
    }

    public synchronized boolean remove(E element) {
        Node<E>[] update = new Node[MAX_LEVEL];
        Node<E> current = head;
        int level = MAX_LEVEL - 1;

        while (level >= 0) {
            while (current.next[level] != null && current.next[level].value.compareTo(element) < 0) {
                current = current.next[level];
            }
            update[level] = current;
            level--;
        }

        if (current.next[0] == null || !element.equals(current.next[0].value)) {
            return false;
        }

        for (int i = 0; i <= current.next[0].next.length - 1; i++) {
            if (update[i].next[i] != current.next[0]) {
                break;
            }
            update[i].next[i] = current.next[0].next[i];
        }

        return true;
    }

    public synchronized boolean contains(E element) {
        Node<E> current = head;
        int level = MAX_LEVEL - 1;

        while (level >= 0) {
            while (current.next[level] != null && current.next[level].value.compareTo(element) < 0) {
                current = current.next[level];
            }
            level--;
        }

        return current.next[0] != null && element.equals(current.next[0].value);
    }

    private int randomLevel() {
        int level = 0;
        while (level < MAX_LEVEL - 1 && (Math.random() < 0.5)) {
            level++;
        }
        return level;
    }

    public synchronized int size() {
        Node<E> current = head.next[0];
        int count = 0;
        while (current != null) {
            count++;
            current = current.next[0];
        }
        return count;
    }

    public synchronized boolean isEmpty() {
        return head.next[0] == null;
    }
}
