@BitmaskedTimelineStage.ThreadSafe
public final class BitmaskedTimelineStage {
    @interface ThreadSafe {}


    public static final int INITIAL = 2;
    public static final int SUCCESS = 4;
    public static final int WARNING = 8;
    public static final int FAILURE = 16;
    public static final int SKIPPED = 32;
    public static final int LOGGED = 64;

    private static final int OUTCOME_MASK = INITIAL | SUCCESS | WARNING | FAILURE | SKIPPED;

    public interface Timeline {
        void report(Event event);
    }

    public static final class Event {
        private final int mask;
        private final String message;
        private final String label;
        private final long revision;

        public Event(int mask, String message, String label, long revision) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
        }

        public int getMask() {
            return mask;
        }

        public String getMessage() {
            return message;
        }

        public String getLabel() {
            return label;
        }

        public long getRevision() {
            return revision;
        }
    }

    public static final class Snapshot {
        private final int mask;
        private final String message;
        private final String label;
        private final long revision;
        private final Event[] pendingEvents;
        private final boolean dispatchActive;

        Snapshot(int mask, String message, String label, long revision,
                 Event[] pendingEvents, boolean dispatchActive) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
            this.pendingEvents = pendingEvents;
            this.dispatchActive = dispatchActive;
        }

        public int getMask() {
            return mask;
        }

        public String getMessage() {
            return message;
        }

        public String getLabel() {
            return label;
        }

        public long getRevision() {
            return revision;
        }

        public Event[] getPendingEvents() {
            Event[] copy = new Event[pendingEvents.length];
            for (int i = 0; i < pendingEvents.length; i++) {
                Event e = pendingEvents[i];
                copy[i] = new Event(e.getMask(), e.getMessage(), e.getLabel(), e.getRevision());
            }
            return copy;
        }

        public boolean isDispatchActive() {
            return dispatchActive;
        }
    }

    private static final class Node {
        final Event event;
        Node next;

        Node(Event event) {
            this.event = event;
        }
    }

    private final Timeline timeline;
    private final Object lock = new Object();

    // All fields below are guarded by lock.
    private int mask = INITIAL;
    private String message = "";
    private String label = "INITIAL";
    private long revision = 0L;

    private Node head;
    private Node tail;
    private int pendingCount = 0;

    private boolean dispatchActive = false;

    public BitmaskedTimelineStage(Timeline timeline) {
        if (timeline == null) {
            throw new NullPointerException("timeline");
        }
        this.timeline = timeline;
    }

    public void success(String message) {
        outcome(SUCCESS, "SUCCESS", message);
    }

    public void warning(String message) {
        outcome(WARNING, "WARNING", message);
    }

    public void failure(String message) {
        outcome(FAILURE, "FAILURE", message);
    }

    public void skip(String message) {
        outcome(SKIPPED, "SKIPPED", message);
    }

    public void log() {
        synchronized (lock) {
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            mask |= LOGGED;
            revision++;
            enqueue(new Event(mask, message, label, revision));
        }
    }

    public boolean dispatchNext() {
        Event claimed;
        synchronized (lock) {
            if (dispatchActive || head == null) {
                return false;
            }
            claimed = head.event;
            head = head.next;
            if (head == null) {
                tail = null;
            }
            pendingCount--;
            dispatchActive = true;
        }
        try {
            timeline.report(claimed);
        } finally {
            synchronized (lock) {
                dispatchActive = false;
            }
        }
        return true;
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            Event[] events = new Event[pendingCount];
            Node n = head;
            int i = 0;
            while (n != null) {
                Event e = n.event;
                events[i++] = new Event(e.getMask(), e.getMessage(), e.getLabel(), e.getRevision());
                n = n.next;
            }
            return new Snapshot(mask, message, label, revision, events, dispatchActive);
        }
    }

    private void outcome(int bit, String upperLabel, String newMessage) {
        if (newMessage == null) {
            throw new NullPointerException("message");
        }
        synchronized (lock) {
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            mask = (mask & LOGGED) | bit;
            message = newMessage;
            label = upperLabel;
            revision++;
        }
    }

    // Must be called while holding lock.
    private void enqueue(Event event) {
        Node node = new Node(event);
        if (tail == null) {
            head = node;
            tail = node;
        } else {
            tail.next = node;
            tail = node;
        }
        pendingCount++;
    }
}
