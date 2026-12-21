@SkipListSet.ThreadSafe
public class SkipListSet {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 16;
    private Node head;

    public SkipListSet() {
        head = new Node(Integer.MIN_VALUE, MAX_LEVEL);
    }

    public boolean add(int value) {
        synchronized (head) {
            Node[] update = new Node[MAX_LEVEL];
            Node current = head;
            for (int i = MAX_LEVEL - 1; i >= 0; i--) {
                while (current.forward[i] != null && current.forward[i].value < value) {
                    current = current.forward[i];
                }
                update[i] = current;
            }
            current = current.forward[0];
            if (current == null || current.value != value) {
                int level = randomLevel();
                if (level > MAX_LEVEL - 1) {
                    for (int i = MAX_LEVEL; i < level; i++) {
                        update[i] = head;
                    }
                }
                Node newNode = new Node(value, level);
                for (int i = 0; i < level; i++) {
                    newNode.forward[i] = update[i].forward[i];
                    update[i].forward[i] = newNode;
                }
                return true;
            }
            return false;
        }
    }

    public boolean remove(int value) {
        synchronized (head) {
            Node[] update = new Node[MAX_LEVEL];
            Node current = head;
            for (int i = MAX_LEVEL - 1; i >= 0; i--) {
                while (current.forward[i] != null && current.forward[i].value < value) {
                    current = current.forward[i];
                }
                update[i] = current;
            }
            current = current.forward[0];
            if (current != null && current.value == value) {
                for (int i = 0; i < current.level; i++) {
                    update[i].forward[i] = current.forward[i];
                }
                return true;
            }
            return false;
        }
    }

    public boolean contains(int value) {
        synchronized (head) {
            Node current = head;
            for (int i = MAX_LEVEL - 1; i >= 0; i--) {
                while (current.forward[i] != null && current.forward[i].value < value) {
                    current = current.forward[i];
                }
            }
            current = current.forward[0];
            return current != null && current.value == value;
        }
    }

    private int randomLevel() {
        int level = 1;
        while (level < MAX_LEVEL && Math.random() < 0.5) {
            level++;
        }
        return level;
    }

    private static class Node {
        int value;
        int level;
        Node[] forward;

        Node(int value, int level) {
            this.value = value;
            this.level = level;
            this.forward = new Node[level];
        }
    }
}
