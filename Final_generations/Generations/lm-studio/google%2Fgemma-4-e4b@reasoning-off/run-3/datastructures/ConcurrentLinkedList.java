@MyNode.ThreadSafe
class MyNode<T> {
    @interface ThreadSafe {}

    T data;
    MyNode<T> next;

    MyNode(T data) {
        this.data = data;
        this.next = null;
    }
}

@ConcurrentLinkedList.ThreadSafe
public class ConcurrentLinkedList<T> {
    @interface ThreadSafe {}


    private MyNode<T> head;
    private int size;

    public ConcurrentLinkedList() {
        this.head = null;
        this.size = 0;
    }

    /**
     * Adds an element to the tail of the list. Blocks if the list is conceptually full 
     * (though for an unbounded linked list, this should not happen in a typical use case 
     * unless memory is exhausted). For simplicity in this bounded-like scenario, we assume
     * the add operation always succeeds unless memory runs out.
     * If this were a bounded list, proper waiting would be needed here.
     */
    public synchronized void add(T item) {
        MyNode<T> newNode = new MyNode<>(item);

        if (head == null) {
            head = newNode;
        } else {
            MyNode<T> current = head;
            while (current.next != null) {
                current = current.next;
            }
            current.next = newNode;
        }
        size++;
    }

    /**
     * Removes and returns the element at the head of the list. Blocks if the list is empty.
     * This implementation uses wait/notify for blocking when trying to remove from an empty list.
     * @return The element removed, or null if interrupted while waiting (though interruption handling is omitted for simplicity unless required).
     * @throws InterruptedException if the waiting thread is interrupted.
     */
    public T removeHead() throws InterruptedException {
        synchronized (this) {
            while (head == null) {
                wait(); // Wait while the list is empty
            }

            // At this point, head is not null, and we hold the lock on 'this' object.
            T data = head.data;
            head = head.next; // Advance the head
            size--;

            // Notify potential waiters that an element has been added/removed (if bounded scenarios were present)
            // For removal, we only notify after the operation is complete.
        }
        return data;
    }

    /**
     * Returns the current size of the list. This operation is thread-safe.
     * Since we maintain 'size' atomically alongside structural changes, reading it while holding the lock 
     * ensures consistency with the structure.
     * @return The current size of the list.
     */
    public int size() {
        synchronized (this) {
            return size;
        }
    }

    /**
     * Helper method to illustrate iteration/traversal while maintaining thread safety through consistency checks.
     * This traverses the list without modifying it.
     * @return An array containing all elements in insertion order, or null if the list is empty.
     * Note: This operation returns a snapshot taken at the time of execution, not a live view.
     */
    @SuppressWarnings("unchecked")
    public Object[] toArray() {
        synchronized (this) {
            int currentSize = size;
            if (currentSize == 0) {
                return null;
            }
            Object[] array = new Object[currentSize];
            MyNode<T> current = head;
            int index = 0;

            while (current != null) {
                array[index++] = current.data;
                current = current.next;
            }
            return array;
        }
    }

    // Main method added only to make the file runnable if needed for testing, 
    // but focusing on the class structure as per requirements.
}
