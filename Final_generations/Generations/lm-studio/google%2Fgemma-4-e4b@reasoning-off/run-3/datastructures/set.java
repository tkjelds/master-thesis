@MySet.ThreadSafe
class MySet implements Runnable {
    @interface ThreadSafe {}


    // Internal representation of the set using a simple array/list approach,
    // but we need to manage concurrency around it.
    private Object[] elements;
    private int size;
    private final int capacity;

    // Lock object for synchronization primitives (wait/notify) if needed,
    // though 'this' object can serve as the monitor.

    /**
     * Constructor initializes the set with a given capacity.
     */
    public MySet(int capacity) {
        this.capacity = capacity;
        this.elements = new Object[capacity];
        this.size = 0;
    }

    /**
     * Adds an element to the set if it is not already present.
     * If the set is full and we are using a blocking add, this method would wait.
     * For simplicity in demonstrating the base structure under concurrency constraints,
     * we implement a non-blocking add assuming success if space exists or matching element isn't found.
     * If the underlying structure relies on availability, this must block until successful or decided otherwise.
     * Given no specific blocking/failure requirement for Add, we implement a standard CAS-like behavior
     * regarding success/failure based on finding space and uniqueness.
     */
    public synchronized boolean add(Object element) {
        // Check if the element already exists (Linearizability consideration: read must be synchronized)
        for (int i = 0; i < size; i++) {
            if (elements[i] != null && element.equals(elements[i])) {
                return false; // Already present
            }
        }

        // Check if the set is full (assuming capacity defines maximum size)
        if (size >= capacity) {
            return false; // Cannot add, assuming fixed capacity and no blocking add implemented/required
        }

        // Add the element (Linearizability consideration: write must be synchronized)
        int newIndex = size;
        elements[newIndex] = element;
        size++;
        return true;
    }

    /**
     * Removes an element from the set if it is present.
     * @return true if the element was successfully removed, false otherwise.
     */
    public synchronized boolean remove(Object element) {
        for (int i = 0; i < size; i++) {
            if (elements[i] != null && element.equals(elements[i])) {
                // Found the element, remove it by setting to null and decrementing size.
                elements[i] = null;
                size--;
                return true;
            }
        }
        return false; // Element not found
    }

    /**
     * Checks if the set contains the specified element.
     * @return true if the element is present, false otherwise.
     */
    public synchronized boolean contains(Object element) {
        for (int i = 0; i < size; i++) {
            if (elements[i] != null && element.equals(elements[i])) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the current size of the set.
     * @return the number of elements in the set.
     */
    public synchronized int size() {
        return this.size;
    }

    /**
     * Runnable implementation required by the template, demonstrating usage context.
     */
    @Override
    public void run() {
        // This method body is context-dependent on the problem usage.
        // For this problem (implementing a thread-safe set), we fulfill the API requirements.
    }

    // --- Example Usage/Testing Block (Commented out for strict output requirement) ---
    /*
    public static void main(String[] args) throws InterruptedException {
        MySet mySet = new MySet(5);

        Runnable task = () -> {
            // Try adding elements concurrently
            mySet.add("A");
            mySet.add("B");

            // Concurrent checks
            while (mySet.size() < 5) {
                if (mySet.contains("C")) {
                    System.out.println("Thread found C");
                    break;
                }
            }
        };

        Thread t1 = new Thread(task);
        Thread t2 = new Thread(task);

        t1.start();
        t2.start();
        t1.join();
        t2.join();
    }
    */
}
