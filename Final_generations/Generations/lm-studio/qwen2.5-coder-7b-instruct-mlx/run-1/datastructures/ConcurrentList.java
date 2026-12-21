@ConcurrentList.ThreadSafe
public class ConcurrentList<E> {
    @interface ThreadSafe {}

    private static final Object[] EMPTY_ARRAY = new Object[0];
    private transient Object[] elementData;
    private volatile int size;

    public ConcurrentList() {
        this(10);
    }

    public ConcurrentList(int initialCapacity) {
        if (initialCapacity > 0) {
            elementData = new Object[initialCapacity];
        } else if (initialCapacity == 0) {
            elementData = EMPTY_ARRAY;
        } else {
            throw new IllegalArgumentException("Illegal Capacity: " + initialCapacity);
        }
    }

    public boolean add(E e) {
        synchronized (this) {
            Object[] newElements = Arrays.copyOf(elementData, elementData.length + 1);
            newElements[elementData.length] = e;
            elementData = newElements;
            size++;
            return true;
        }
    }

    public E get(int index) {
        synchronized (this) {
            checkElementIndex(index);
            return (E) elementData[index];
        }
    }

    public E remove(int index) {
        synchronized (this) {
            checkElementIndex(index);
            @SuppressWarnings("unchecked")
            E oldValue = (E) elementData[index];
            int numMoved = elementData.length - index - 1;
            if (numMoved > 0) {
                System.arraycopy(elementData, index + 1, elementData, index, numMoved);
            }
            elementData[--size] = null;
            return oldValue;
        }
    }

    public int size() {
        return size;
    }

    private void checkElementIndex(int index) {
        if (index >= size)
            throw new IndexOutOfBoundsException(outOfBoundsMsg(index));
    }

    private String outOfBoundsMsg(int index) {
        return "Index: " + index + ", Size: " + size;
    }
}
