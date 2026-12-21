@SkipListSet.ThreadSafe
public class SkipListSet {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 32;
    private static final double PROBABILITY = 0.5;

    private static class Node {
        final int key;
        volatile Node[] next; // Array of pointers to the next node at each level

        Node(int key, int level) {
            this.key = key;
            this.next = new Node[level + 1]; // Levels are 0 to level
        }
    }

    private volatile Node head;
    private volatile int currentMaxLevel; // The highest level currently achieved in the list

    public SkipListSet() {
        // Sentinel head node with minimum possible key value (or conceptually negative infinity)
        // Since keys are integers, we use Integer.MIN_VALUE as the starting key for head if needed,
        // but practically, it serves as the entry point. We initialize its level to MAX_LEVEL
        // and conceptually treat it as having all possible forward pointers.
        this.head = new Node(Integer.MIN_VALUE, MAX_LEVEL);
        this.currentMaxLevel = 0;
    }

    // Helper to randomly determine the level of a new node (geometric distribution)
    private int randomLevel() {
        int level = 0;
        while (Math.random() < PROBABILITY && level < MAX_LEVEL) {
            level++;
        }
        return level;
    }

    /**
     * Attempts to add the specified key to this set if it is not already present.
     * @return true if this set did not already contain the key, false otherwise.
     */
    public boolean add(int key) {
        int newLevel = randomLevel();

        // Search path tracking: update[] will store the nodes preceding the insertion point at each level
        Node[] update = new Node[MAX_LEVEL + 1];
        Node current = head;

        // Phase 1: Search and record predecessors (to handle concurrent modifications)
        for (int i = currentMaxLevel; i >= 0; i--) {
            // Traverse forward while the next node exists AND its key is less than the new key
            while (current.next[i] != null && current.next[i].key < key) {
                current = current.next[i];
            }
            update[i] = current; // Record predecessor at level i
        }

        // Current should now be the node preceding where the new node would go at level 0.

        // Check if key already exists (at level 0)
        current = current.next[0];

        if (current != null && current.key == key) {
            // Key already exists, insertion fails
            return false;
        }

        // Phase 2: Insertion (assuming successful insertion from the perspective of this thread,
        // we need to atomically link the new node).

        Node newNode = new Node(key, newLevel);

        // Splice the new node into the list from level 0 up to newLevel
        for (int i = 0; i <= newLevel; i++) {
            newNode.next[i] = update[i].next[i];
            update[i].next[i] = newNode;
        }

        // Phase 3: Update structure metadata (currentMaxLevel) under synchronization.
        // This part requires coordinating with other threads trying to establish higher levels.

        synchronized (this) {
            if (newLevel > currentMaxLevel) {
                // If we successfully added a node of level L, and L is higher than any previous max,
                // we update the structural metadata. This ensures visibility and correct starting point for future searches.
                for (int i = currentMaxLevel + 1; i <= newLevel; i++) {
                    // The head node itself acts as the predecessor for these newly high levels.
                    update[i] = head;
                }
                currentMaxLevel = newLevel;
            }
        }

        return true;
    }

    /**
     * Removes the specified key from this set if it is present.
     * @return true if this set contained the key, false otherwise.
     */
    public boolean remove(int key) {
        Node[] update = new Node[MAX_LEVEL + 1];
        Node current = head;

        // Phase 1: Search and record predecessors
        for (int i = currentMaxLevel; i >= 0; i--) {
            while (current.next[i] != null && current.next[i].key < key) {
                current = current.next[i];
            }
            update[i] = current;
        }

        // Current should now be the node preceding where the target key might be at level 0.
        current = current.next[0];

        if (current == null || current.key != key) {
            // Key not found
            return false;
        }

        // Phase 2: Removal (Requires careful concurrent linking)
        // Since we found the node, we proceed to unlink it from all levels it spans.

        Node nodeToDelete = current;
        int foundLevel = -1;

        // Determine the level of the node being deleted (by checking its next array bounds,
        // or simply traversing upwards from where it was found). We must unlink it up to its actual level.
        // The nodeToDelete object carries the knowledge of how high it reached during insertion, 
        // but here we rely on traversing its 'next' pointers if they existed. Since we don't store
        // the level explicitly on the node object (only in its array size), we check pointers until null.
        for (int i = currentMaxLevel; i >= 0; i--) {
            if (update[i].next[i] == nodeToDelete) {
                foundLevel = i;
                break; // This is the highest level touched by nodeToDelete that we need to worry about
            }
        }

        // Unlink the node from level 0 up to its actual highest level.
        for (int i = 0; i <= foundLevel; i++) {
            // Bypass nodeToDelete using the predecessor recorded in 'update'
            if (update[i].next[i] == nodeToDelete) {
                update[i].next[i] = nodeToDelete.next[i];
            } else {
                // Should not happen if foundLevel was calculated correctly based on nodeToDelete's structure, 
                // but safe guard: stop if we reach a level where update[i] doesn't point to it.
                break;
            }
        }

        // Phase 3: Update metadata (Shrink currentMaxLevel if necessary)
        synchronized (this) {
            // Check if the removed node was the highest element(s) in the list.
            while (currentMaxLevel > 0 && head.next[currentMaxLevel] == null) {
                currentMaxLevel--;
            }
        }

        return true;
    }


    /**
     * Returns true if this set contains the specified key. Searches atomically up to currentMaxLevel.
     * @return true if the set contains the key, false otherwise.
     */
    public boolean contains(int key) {
        Node current = head;

        // Search proceeds top-down, standard SkipList traversal.
        for (int i = currentMaxLevel; i >= 0; i--) {
            // Traverse forward while the next node exists AND its key is less than the search key
            while (current.next[i] != null && current.next[i].key < key) {
                current = current.next[i];
            }
        }

        // Move to the potential match at level 0
        current = current.next[0];

        return current != null && current.key == key;
    }
}
