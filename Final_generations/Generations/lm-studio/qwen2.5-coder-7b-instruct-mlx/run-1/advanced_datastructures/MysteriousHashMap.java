import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    private final int stripes;
    private Stripe[] stripeArray;

    public MysteriousHashMap() {
        this.stripes = 16; // Default number of stripes
        stripeArray = new Stripe[stripes];
        for (int i = 0; i < stripes; i++) {
            stripeArray[i] = new Stripe();
        }
    }

    private int hash(Object key) {
        return Math.abs(key.hashCode()) % stripes;
    }

    public boolean containsKey(K k) {
        int index = hash(k);
        Stripe stripe = stripeArray[index];
        return stripe.containsKey(k);
    }

    public V get(K k) {
        int index = hash(k);
        Stripe stripe = stripeArray[index];
        return stripe.get(k);
    }

    public V put(K k, V v) {
        int index = hash(k);
        return stripeArray[index].put(k, v);
    }

    public V remove(K k) {
        int index = hash(k);
        return stripeArray[index].remove(k);
    }

    public int size() {
        int size = 0;
        for (Stripe stripe : stripeArray) {
            size += stripe.size();
        }
        return size;
    }

    public void forEach(BiConsumer<? super K, ? super V> consumer) {
        for (Stripe stripe : stripeArray) {
            stripe.forEach(consumer);
        }
    }

    private static class Stripe {
        private Node head;
        private final AtomicInteger size = new AtomicInteger(0);

        public boolean containsKey(Object key) {
            Node current = head;
            while (current != null) {
                if (current.key.equals(key)) {
                    return true;
                }
                current = current.next;
            }
            return false;
        }

        public V get(Object key) {
            Node current = head;
            while (current != null) {
                if (current.key.equals(key)) {
                    return current.value;
                }
                current = current.next;
            }
            return null;
        }

        public V put(K key, V value) {
            synchronized (this) {
                int index = size.get();
                if (index >= 4096) { // Reallocate if the stripe becomes too full
                    reallocate();
                }
                V oldValue = get(key);
                Node newNode = new Node(key, value);
                newNode.next = head;
                head = newNode;
                size.incrementAndGet();
                return oldValue;
            }
        }

        public V remove(Object key) {
            synchronized (this) {
                Node current = head;
                Node previous = null;
                while (current != null) {
                    if (current.key.equals(key)) {
                        V oldValue = current.value;
                        if (previous == null) {
                            head = current.next;
                        } else {
                            previous.next = current.next;
                        }
                        size.decrementAndGet();
                        return oldValue;
                    }
                    previous = current;
                    current = current.next;
                }
                return null;
            }
        }

        public int size() {
            return size.get();
        }

        public void forEach(BiConsumer<? super K, ? super V> consumer) {
            Node current = head;
            while (current != null) {
                consumer.accept((K) current.key, (V) current.value);
                current = current.next;
            }
        }

        private void reallocate() {
            Node[] newArray = new Node[size.get()];
            int index = 0;
            Node current = head;
            while (current != null) {
                newArray[index++] = current;
                current = current.next;
            }
            head = null;
            size.set(0);
            for (Node node : newArray) {
                put(node.key, node.value);
            }
        }

        private static class Node<K, V> {
            final K key;
            final V value;
            Node next;

            Node(K key, V value) {
                this.key = key;
                this.value = value;
            }
        }
    }
}
