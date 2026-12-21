import java.util.ArrayList;
import java.util.List;

@DetachedReservation.ThreadSafe
class DetachedReservation {
    @interface ThreadSafe {}

    long start, end, id;

    DetachedReservation(long start, long end, long id) {
        this.start = start;
        this.end = end;
        this.id = id;
    }

    @Override
    public String toString() {
        return "DetachedReservation{" +
                "start=" + start +
                ", end=" + end +
                ", id=" + id +
                '}';
    }
}

@Snapshot.ThreadSafe
class Snapshot {
    @interface ThreadSafe {}

    List<String> paths;
    List<DetachedReservation> reservations;

    Snapshot(List<String> paths, List<DetachedReservation> reservations) {
        this.paths = new ArrayList<>(paths);
        this.reservations = new ArrayList<>(reservations);
    }

    @Override
    public String toString() {
        return "Snapshot{" +
                "paths=" + paths +
                ", reservations=" + reservations +
                '}';
    }
}

@HierarchicalScheduler.ThreadSafe
class HierarchicalScheduler {
    @interface ThreadSafe {}

    private final String name;
    private final List<HierarchicalScheduler> children = new ArrayList<>();
    private final Map<Long, DetachedReservation> reservations = new HashMap<>();
    private long nextId = 1;

    public HierarchicalScheduler(String name) {
        this.name = name;
    }

    synchronized HierarchicalScheduler child(String name) {
        for (HierarchicalScheduler child : children) {
            if (child.name.equals(name)) {
                return child;
            }
        }
        HierarchicalScheduler newChild = new HierarchicalScheduler(name);
        children.add(newChild);
        return newChild;
    }

    synchronized long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("Invalid interval: start must be less than end");
        }
        for (HierarchicalScheduler node = this; node != null; node = node.parent()) {
            if (!node.reserveInterval(start, end)) {
                return -1;
            }
        }
        long id = nextId++;
        reservations.put(id, new DetachedReservation(start, end, id));
        return id;
    }

    private boolean reserveInterval(long start, long end) {
        for (DetachedReservation reservation : reservations.values()) {
            if (overlaps(reservation.start, reservation.end, start, end)) {
                return false;
            }
        }
        return true;
    }

    private boolean overlaps(long start1, long end1, long start2, long end2) {
        return start1 < end2 && start2 < end1;
    }

    synchronized boolean cancel(long reservationId) {
        return reservations.remove(reservationId) != null;
    }

    synchronized Snapshot snapshot() {
        List<String> paths = new ArrayList<>();
        buildPaths(this, "", paths);
        List<DetachedReservation> reservations = new ArrayList<>(this.reservations.values());
        return new Snapshot(paths, reservations);
    }

    private void buildPaths(HierarchicalScheduler node, String path, List<String> paths) {
        if (!path.isEmpty()) {
            paths.add(path);
        }
        for (HierarchicalScheduler child : node.children) {
            buildPaths(child, path + "/" + child.name, paths);
        }
    }

    HierarchicalScheduler parent() {
        return null;
    }
}
