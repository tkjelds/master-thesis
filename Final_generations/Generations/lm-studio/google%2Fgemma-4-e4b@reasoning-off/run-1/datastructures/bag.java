@Bag.ThreadSafe
class Bag {
    @interface ThreadSafe {}

    private int[] items;
    private int size;
    private int capacity;
    private boolean isFull = false;

    // Constants for initial setup, though variable size might be implied by usage pattern.
    // Since the problem describes a "bag" without explicit bounds enforcement during initial construction,
    // we will assume dynamic resizing or a reasonable initial capacity. For simplicity in meeting the constraints,
    // we'll implement resizing when adding to a full internal array.

    private static final int INITIAL_CAPACITY = 10;

    public Bag() {
        this.capacity = INITIAL_CAPACITY;
        this.items = new int[capacity];
        this.size = 0;
    }

    /**
     * Adds an item to the bag. Blocks if the bag is full (if bounded behavior is required).
     * Given no explicit boundary conditions in the prompt other than needing a policy for "full",
     * we assume unbounded addition until memory constraints are hit, but if array capacity is hit, it resizes.
     * This implementation models a dynamic bag that grows to accommodate additions.
     * If we strictly model the array as fixed-size, this operation blocks indefinitely if full.
     * Assuming dynamic growth for a typical "bag" implementation unless proven otherwise by usage context.
     */
    public synchronized void add(int item) throws InterruptedException {
        // Check if resizing is needed (array full)
        if (size == capacity) {
            int newCapacity = capacity * 2;
            int[] newItemArray = new int[newCapacity];
            // Copy existing elements
            for (int i = 0; i < size; i++) {
                newItemArray[i] = items[i];
            }
            this.items = newItemArray;
            this.capacity = newCapacity;
        }

        // Add the item in the next available slot (simple array append model for add)
        items[size] = item;
        size++;

        // Notify waiting threads that the bag has changed (though 'add' usually signals success)
        // We don't need to notify about fullness unless there was a fixed upper bound requiring consumers.
    }

    /**
     * Removes and returns an item from the bag. Blocks if the bag is empty.
     */
    public synchronized int remove() throws InterruptedException {
        // Wait while empty
        while (size == 0) {
            wait();
        }

        // Remove the item (assuming LIFO/FIFO behavior isn't strictly required for a generic bag,
        // we remove the "oldest" added item conceptually, which is at index 0 in this array model).
        int item = items[0];
        // Shift elements left to fill the gap opened by removal
        for (int i = 0; i < size - 1; i++) {
            items[i] = items[i + 1];
        }
        size--;

        // Notify producers (add operations) that space/capacity is available (though irrelevant here, it's about item removal signaling)
        notifyAll(); // Notifying waiting producers that an item slot might now be available if we had a fixed capacity limit.
        return item;
    }

    /**
     * Returns the current number of items in the bag. Does not block.
     */
    public synchronized int size() {
        return size;
    }

    /**
     * Checks if the bag contains any items. Does not block.
     */
    public synchronized boolean isEmpty() {
        return size == 0;
    }

    // --- Example usage demonstration structure (not part of the required API) ---
    /*
    public static void main(String[] args) throws InterruptedException {
        Bag b = new Bag();

        // Producer thread adds items
        Thread producer = new Thread(() -> {
            try {
                for (int i = 1; i <= 20; i++) {
                    System.out.println("Producing: " + i);
                    b.add(i);
                    Thread.sleep(50); // Simulate work time
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        // Consumer thread removes items
        Thread consumer = new Thread(() -> {
            try {
                for (int i = 0; i < 20; i++) {
                    int item = b.remove();
                    System.out.println("Consumed: " + item);
                    Thread.sleep(100); // Simulate slower consumption
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        producer.start();
        consumer.start();

        producer.join();
        consumer.join();
    }
    */
}
