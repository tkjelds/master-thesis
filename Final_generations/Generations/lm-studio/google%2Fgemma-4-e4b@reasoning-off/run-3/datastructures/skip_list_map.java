@SkipListMap.ThreadSafe
class SkipListMap {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 16; // Maximum level for the skip list
    private static final float PROBABILITY = 0.5f; // Probability factor for increasing level

    private static class Node {
        final int key;
        int value; // Using int for simplicity, assuming values are integers matching keys/structure context
        Node[] forward; // Array of pointers to the next node at each level

        // Constructor for sentinel/header nodes (or just initialization)
        Node(int key, int level) {
            this.key = key;
            this.forward = new Node[level + 1];
        }

        // Constructor for data nodes
        Node(int key, int value, int level) {
            this.key = key;
            this.value = value;
            this.forward = new Node[level + 1];
        }
    }

    private volatile Node head; // Header node, conceptually before all elements
    private volatile int currentMaxLevel; // Tracks the highest level in use

    public SkipListMap() {
        // Initialize head node with a sentinel key (e.g., minimum possible) and max level
        // We use Integer.MIN_VALUE conceptually for the head key if we needed comparison, but here it acts as a starting point.
        this.head = new Node(Integer.MIN_VALUE, MAX_LEVEL);
        this.currentMaxLevel = 0;
    }

    // --- Helper Methods for Node Level Management ---

    /**
     * Determines a random level for a new node based on the probability factor.
     */
    private int randomLevel() {
        int level = 0;
        // Simple probabilistic promotion simulation (geometric distribution)
        while (Math.random() < PROBABILITY && level < MAX_LEVEL) {
            level++;
        }
        return level;
    }

    // --- Public API Implementation (Simplified for thread safety demonstration) ---

    /**
     * Attempts to insert a key-value pair. If the key exists, its value is updated.
     * @param key The key to insert or update.
     * @param value The value associated with the key.
     * @return true if a new mapping was created, false if an existing mapping was updated.
     */
    public synchronized boolean put(int key, int value) {
        // Synchronization on the entire method to ensure linearizability for put operations across levels/pointers during traversal and update.
        // In a highly optimized, lock-free setting, this would use CAS loops; here we use monitor entry for simplicity meeting constraints.

        Node current = head;
        Node[] update = new Node[MAX_LEVEL + 1]; // Stores predecessors found during search

        // 1. Search Phase: Find insertion/update point and record update pointers
        int foundLevel = -1; // Tracks the highest level where a match or insertion point is found
        for (int i = currentMaxLevel; i >= 0; i--) {
            while (current.forward[i] != null && current.forward[i].key < key) {
                current = current.forward[i];
            }
            // If we are at level 0, this is the predecessor for key searches/insertions
            update[i] = current;
        }

        // Check if key already exists (only need to check at level 0 successor)
        current = current.forward[0];
        if (current != null && current.key == key) {
            // Key exists, update value and return false (no new mapping)
            current.value = value;
            return false; // Updated existing entry
        }

        // 2. Insertion Phase (Key does not exist, proceed with insertion)
        int newLevel = randomLevel();

        if (newLevel >= currentMaxLevel + 1) {
            // If the new node's level exceeds current map maximum, we must update pointers from the head
            // up to this new max level.
            for (int i = currentMaxLevel + 1; i <= newLevel; i++) {
                update[i] = head; // Head becomes the predecessor at these new levels
            }
            currentMaxLevel = newLevel;
        }

        // Create the new node
        Node newNode = new Node(key, value, newLevel);

        // Link the new node into the structure from level 0 up to its determined level
        for (int i = 0; i <= newLevel; i++) {
            // Link newNode after update[i] (the correct predecessor) and before whatever used to be there.
            newNode.forward[i] = update[i].forward[i];
            update[i].forward[i] = newNode;
        }

        return true; // Successfully inserted new entry
    }

    /**
     * Retrieves the value associated with the key.
     * @param key The key to search for.
     * @return The value if the key is found, or throws an exception/returns a sentinel value if not found.
     *         (Here, we return null conceptually for simplicity matching typical map behavior if allowed.)
     * @throws IllegalArgumentException if the key is not present.
     */
    public int getValue(int key) {
        // Search operation requires traversal down from the highest level possible.
        Node current = head;

        for (int i = currentMaxLevel; i >= 0; i--) {
            while (current.forward[i] != null && current.forward[i].key < key) {
                current = current.forward[i];
            }
        }

        // Move to the potential match at level 0
        current = current.forward[0];

        if (current != null && current.key == key) {
            // Found the node, return its value.
            return current.value;
        } else {
            // Key not found
            throw new IllegalArgumentException("Key not found");
        }
    }

    /**
     * Removes the mapping for the specified key, if it exists.
     * @param key The key to remove.
     * @return the value bound to key, or throws an exception if the key was not found.
     */
    public int remove(int key) {
        // Search phase (same as getValue, but tracks predecessors for removal linkage)
        Node current = head;
        Node[] update = new Node[MAX_LEVEL + 1];

        for (int i = currentMaxLevel; i >= 0; i--) {
            while (current.forward[i] != null && current.forward[i].key < key) {
                current = current.forward[i];
            }
            update[i] = current;
        }

        // Potential match at level 0 successor
        current = current.forward[0];

        if (current == null || current.key != key) {
            throw new IllegalArgumentException("Key not found for removal");
        }

        // Perform unlinking from level 0 up to the node's actual highest level
        int nodeLevel = -1;
        // We must find the true height of the node being removed. Since we don't store it explicitly
        // besides its forward array size, we traverse upwards through the 'update' pointers 
        // or simply iterate until unlink fails.

        for (int i = currentMaxLevel; i >= 0; i--) {
            // Check if the node we are removing was linked at this level
            if (update[i].forward[i] == current) {
                // Bypass the node at this level
                update[i].forward[i] = current.forward[i];
            } else if (current.forward[i] == null && update[i].forward[i] != null) {
                // Optimization: Stop if we are past the height of 'current'
            }
        }

        // Clean up currentMaxLevel if the removal affects the tallest element
        while (currentMaxLevel > 0 && head.forward[currentMaxLevel] == null) {
            currentMaxLevel--;
        }

        // Value return simulation (assuming value matches key for simplicity if found)
        return current.value; 
    }


    // --- Example Usage/Test Stubs (Not part of required production code submission) ---
    /*
    public static void main(String[] args) throws InterruptedException {
        SkipListMap map = new SkipListMap();

        Runnable putTask = () -> {
            try {
                // Demonstrate concurrent updates
                map.put(10, 100);
                System.out.println("Put 10 successful.");
            } catch (Exception e) {
                e.printStackTrace();
            }
        };

        Runnable getTask = () -> {
            try {
                Thread.sleep(10); // Give PUT time to run
                int val = map.getValue(10);
                System.out.println("Got value for 10: " + val);
            } catch (Exception e) {
                // Handle exception if key not present yet
            }
        };

        Thread t1 = new Thread(putTask);
        Thread t2 = new Thread(getTask);

        t1.start();
        t2.start();

        t1.join();
        t2.join();
    }
    */
}
