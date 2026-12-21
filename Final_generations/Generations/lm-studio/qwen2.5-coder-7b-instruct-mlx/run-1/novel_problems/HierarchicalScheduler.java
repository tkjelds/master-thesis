@HierarchicalScheduler.ThreadSafe
class HierarchicalScheduler {
    @interface ThreadSafe {}

    private final String name;
    private Hierarchy parent = null;
    private Reservation[] reservations = new Reservation[0];
    private volatile long nextId = 1;
    private final Object lock = new Object();

    public HierarchicalScheduler(String name) {
        this.name = name;
    }

    public HierarchicalScheduler child(String name) {
        Hierarchy child = new Hierarchy(name, this);
        return child;
    }

    public long reserve(long start, long end) {
        synchronized (lock) {
            if (start >= end) throw new IllegalArgumentException("Invalid interval");
            return reserveRecursive(this, start, end);
        }
    }

    private long reserveRecursive(Hierarchy node, long start, long end) {
        for (Reservation r : node.reservations) {
            if (r.start < end && start < r.end) return -1;
        }
        for (Hierarchy child : node.children()) {
            long conflict = reserveRecursive(child, start, end);
            if (conflict != -1) return conflict;
        }
        long id = node.nextId++;
        Reservation newRes = new Reservation(id, start, end);
        Reservation[] oldReservations = node.reservations;
        int newSize = oldReservations.length + 1;
        Reservation[] newReservations = new Reservation[newSize];
        System.arraycopy(oldReservations, 0, newReservations, 0, oldReservations.length);
        newReservations[newSize - 1] = newRes;
        node.reservations = newReservations;
        return id;
    }

    public boolean cancel(long reservationId) {
        synchronized (lock) {
            for (int i = 0; i < reservations.length; i++) {
                if (reservations[i].id == reservationId) {
                    Reservation[] oldReservations = reservations;
                    int newSize = oldReservations.length - 1;
                    Reservation[] newReservations = new Reservation[newSize];
                    System.arraycopy(oldReservations, 0, newReservations, 0, i);
                    System.arraycopy(oldReservations, i + 1, newReservations, i, newSize - i);
                    reservations = newReservations;
                    return true;
                }
            }
            return false;
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            String path = buildPath(this);
            Reservation[] resArray = new Reservation[reservations.length];
            System.arraycopy(reservations, 0, resArray, 0, reservations.length);
            return new Snapshot(path, resArray);
        }
    }

    private String buildPath(Hierarchy node) {
        if (node.parent == null) return "/" + node.name;
        return buildPath(node.parent) + "/" + node.name;
    }

    private Hierarchy[] children() {
        if (parent == null) throw new IllegalStateException("Cannot call on root node");
        return parent.children;
    }

    private static class Reservation {
        final long id;
        final long start;
        final long end;

        Reservation(long id, long start, long end) {
            this.id = id;
            this.start = start;
            this.end = end;
        }
    }

    private static class Snapshot {
        final String path;
        final Reservation[] reservations;

        Snapshot(String path, Reservation[] reservations) {
            this.path = path;
            this.reservations = reservations.clone();
        }
    }
}
