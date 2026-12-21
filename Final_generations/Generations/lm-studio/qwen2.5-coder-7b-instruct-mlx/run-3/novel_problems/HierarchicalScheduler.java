@HierarchicalScheduler.ThreadSafe
class HierarchicalScheduler {
    @interface ThreadSafe {}

    private final String name;
    private volatile int nextReservationId = 1;
    private final HierarchicalScheduler[] children;
    private final Reservation[] reservations;

    public HierarchicalScheduler(String name) {
        this.name = name;
        this.children = new HierarchicalScheduler[256];
        this.reservations = new Reservation[1024];
    }

    public HierarchicalScheduler child(String name) {
        int index = name.hashCode() & 255;
        synchronized (this.children) {
            if (this.children[index] == null) {
                this.children[index] = new HierarchicalScheduler(name);
            }
        }
        return this.children[index];
    }

    public synchronized int reserve(long start, long end) {
        if (start >= end || name.isEmpty()) {
            throw new IllegalArgumentException("Invalid reservation interval or node name");
        }
        for (Reservation r : this.reservations) {
            if (r != null && r.start < end && start < r.end) {
                return -1;
            }
        }
        for (HierarchicalScheduler c : this.children) {
            if (c != null && c.reserve(start, end) == -1) {
                return -1;
            }
        }
        int id = this.nextReservationId++;
        for (int i = 0; i < this.reservations.length; i++) {
            if (this.reservations[i] == null) {
                this.reservations[i] = new Reservation(start, end, id);
                return id;
            }
        }
        throw new IllegalStateException("Too many reservations");
    }

    public synchronized boolean cancel(int reservationId) {
        for (int i = 0; i < this.reservations.length; i++) {
            if (this.reservations[i] != null && this.reservations[i].id == reservationId) {
                this.reservations[i] = null;
                return true;
            }
        }
        for (HierarchicalScheduler c : this.children) {
            if (c != null && c.cancel(reservationId)) {
                return true;
            }
        }
        return false;
    }

    public synchronized Node[] snapshot() {
        List<Node> nodes = new ArrayList<>();
        for (int i = 0; i < this.reservations.length; i++) {
            if (this.reservations[i] != null) {
                nodes.add(new Node(this.name, this.reservations[i].start, this.reservations[i].end));
            }
        }
        for (HierarchicalScheduler c : this.children) {
            if (c != null) {
                Node[] childNodes = c.snapshot();
                for (Node n : childNodes) {
                    nodes.add(new Node(this.name + "/" + c.name, n.start, n.end));
                }
            }
        }
        return nodes.toArray(new Node[0]);
    }

    private static class Reservation {
        final long start;
        final long end;
        final int id;

        public Reservation(long start, long end, int id) {
            this.start = start;
            this.end = end;
            this.id = id;
        }
    }

    public static class Node {
        final String name;
        final long start;
        final long end;

        public Node(String name, long start, long end) {
            this.name = name;
            this.start = start;
            this.end = end;
        }
    }
}
