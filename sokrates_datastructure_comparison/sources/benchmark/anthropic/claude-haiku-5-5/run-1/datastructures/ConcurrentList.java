@ConcurrentList.ThreadSafe
public class ConcurrentList {
    @interface ThreadSafe {}


    /*
     * Concurrency design:
     *
     * - The list contents are stored in an Object[] that is never modified after it is
     *   published. Every mutation builds a new array and then publishes it by writing the
     *   volatile field 'elements'. Readers take one volatile read and then work on an
     *   immutable snapshot, so read operations (get, size, indexOf, contains, toArray,
     *   isEmpty) never block and never observe a partially updated list.
     *
     * - Mutations are serialized by the private monitor 'writeLock' (synchronized blocks,
     *   no synchronized methods). Only writers contend with each other; readers run in
     *   parallel with writers.
     *
     * - Blocking/failure policy: the list is unbounded, so add operations never block.
     *   Operations that cannot complete because of the state of the list (an index out of
     *   range) fail immediately with IndexOutOfBoundsException. Nothing waits, so there are
     *   no wait/notifyAll conditions and no busy-waiting or sleeping.
     *
     * - Null elements are permitted. Equality for indexOf/remove(Object) uses equals()
     *   with null-safe comparison.
     *
     * - Every operation is linearizable: reads linearize at the volatile read of the array
     *   reference, and writes linearize at the volatile publication of the new array.
     */

    private final Object writeLock = new Object();

    // Never mutated after publication; replaced wholesale by writers.
    private volatile Object[] elements;

    public ConcurrentList() {
        elements = new Object[0];
    }

    // ---------------------------------------------------------------- reads (lock-free)

    public int size() {
        return elements.length;
    }

    public boolean isEmpty() {
        return elements.length == 0;
    }

    public Object get(int index) {
        Object[] snap = elements;
        checkElementIndex(index, snap.length);
        return snap[index];
    }

    public int indexOf(Object o) {
        return indexOfIn(elements, o);
    }

    public boolean contains(Object o) {
        return indexOfIn(elements, o) >= 0;
    }

    public Object[] toArray() {
        return elements.clone();
    }

    @Override
    public String toString() {
        Object[] snap = elements;
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        for (int i = 0; i < snap.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(snap[i] == null ? "null" : snap[i].toString());
        }
        sb.append(']');
        return sb.toString();
    }

    // ---------------------------------------------------------------- writes (serialized by writeLock)

    /** Appends e at the end of the list. Always returns true. */
    public boolean add(Object e) {
        synchronized (writeLock) {
            Object[] old = elements;
            Object[] next = new Object[old.length + 1];
            System.arraycopy(old, 0, next, 0, old.length);
            next[old.length] = e;
            elements = next;
            return true;
        }
    }

    /** Inserts e at position index (0 <= index <= size). Shifts later elements right. */
    public void add(int index, Object e) {
        synchronized (writeLock) {
            Object[] old = elements;
            checkPositionIndex(index, old.length);
            Object[] next = new Object[old.length + 1];
            System.arraycopy(old, 0, next, 0, index);
            next[index] = e;
            System.arraycopy(old, index, next, index + 1, old.length - index);
            elements = next;
        }
    }

    /** Replaces the element at index and returns the previous element. */
    public Object set(int index, Object e) {
        synchronized (writeLock) {
            Object[] old = elements;
            checkElementIndex(index, old.length);
            Object previous = old[index];
            Object[] next = old.clone();
            next[index] = e;
            elements = next;
            return previous;
        }
    }

    /** Removes the element at index and returns it. */
    public Object remove(int index) {
        synchronized (writeLock) {
            Object[] old = elements;
            checkElementIndex(index, old.length);
            Object removed = old[index];
            elements = removeAt(old, index);
            return removed;
        }
    }

    /** Removes the first occurrence of o. Returns true if an element was removed. */
    public boolean remove(Object o) {
        synchronized (writeLock) {
            Object[] old = elements;
            int idx = indexOfIn(old, o);
            if (idx < 0) {
                return false;
            }
            elements = removeAt(old, idx);
            return true;
        }
    }

    /** Removes all elements. */
    public void clear() {
        synchronized (writeLock) {
            elements = new Object[0];
        }
    }

    // ---------------------------------------------------------------- helpers

    private static int indexOfIn(Object[] arr, Object o) {
        for (int i = 0; i < arr.length; i++) {
            if (o == null ? arr[i] == null : o.equals(arr[i])) {
                return i;
            }
        }
        return -1;
    }

    private static Object[] removeAt(Object[] old, int index) {
        Object[] next = new Object[old.length - 1];
        System.arraycopy(old, 0, next, 0, index);
        System.arraycopy(old, index + 1, next, index, old.length - index - 1);
        return next;
    }

    private static void checkElementIndex(int index, int length) {
        if (index < 0 || index >= length) {
            throw new IndexOutOfBoundsException(
                    "Index: " + index + ", Size: " + length);
        }
    }

    private static void checkPositionIndex(int index, int length) {
        if (index < 0 || index > length) {
            throw new IndexOutOfBoundsException(
                    "Index: " + index + ", Size: " + length);
        }
    }
}
