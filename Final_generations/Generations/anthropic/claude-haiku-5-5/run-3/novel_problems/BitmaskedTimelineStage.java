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

    private static final String LABEL_INITIAL = "INITIAL";
    private static final String LABEL_SUCCESS = "SUCCESS";
    private static final String LABEL_WARNING = "WARNING";
    private static final String LABEL_FAILURE = "FAILURE";
    private static final String LABEL_SKIPPED = "SKIPPED";

    public interface Timeline {
        void report(Event event);
    }

    public static final class Event {
        private final int mask;
        private final String message;
        private final String label;
        private final long revision;

        Event(int mask, String message, String label, long revision) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
        }

        public int mask() {
            return mask;
        }

        public String message() {
            return message;
        }

        public String label() {
            return label;
        }

        public long revision() {
            return revision;
        }
    }

    public static final class Snapshot {
        private final int mask;
        private final String message;
        private final String label;
        private final long revision;
        private final Event[] pending;
        private final boolean dispatchActive;

        private Snapshot(int mask, String message, String label, long revision,
                         Event[] pending, boolean dispatchActive) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
            this.pending = pending;
            this.dispatchActive = dispatchActive;
        }

        public int mask() {
            return mask;
        }

        public String message() {
            return message;
        }

        public String label() {
            return label;
        }

        public long revision() {
            return revision;
        }

        public Event[] pendingEvents() {
            return pending.clone();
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
    private String label = LABEL_INITIAL;
    private long revision = 0L;
    private Node head;
    private Node tail;
    private boolean dispatchActive = false;

    public BitmaskedTimelineStage(Timeline timeline) {
        if (timeline == null) {
            throw new NullPointerException("timeline");
        }
        this.timeline = timeline;
    }

    public void success(String message) {
        applyOutcome(SUCCESS, LABEL_SUCCESS, message);
    }

    public void warning(String message) {
        applyOutcome(WARNING, LABEL_WARNING, message);
    }

    public void failure(String message) {
        applyOutcome(FAILURE, LABEL_FAILURE, message);
    }

    public void skip(String message) {
        applyOutcome(SKIPPED, LABEL_SKIPPED, message);
    }

    public void log() {
        synchronized (lock) {
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            mask |= LOGGED;
            revision++;
            Event event = new Event(mask, message, label, revision);
            enqueue(event);
        }
    }

    public boolean dispatchNext() {
        Event event;
        synchronized (lock) {
            if (dispatchActive || head == null) {
                return false;
            }
            event = dequeue();
            dispatchActive = true;
        }
        try {
            timeline.report(event);
        } finally {
            synchronized (lock) {
                dispatchActive = false;
            }
        }
        return true;
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            int count = 0;
            for (Node n = head; n != null; n = n.next) {
                count++;
            }
            Event[] pending = new Event[count];
            int i = 0;
            for (Node n = head; n != null; n = n.next) {
                Event e = n.event;
                pending[i++] = new Event(e.mask, e.message, e.label, e.revision);
            }
            return new Snapshot(mask, message, label, revision, pending, dispatchActive);
        }
    }

    private void applyOutcome(int outcomeBit, String outcomeLabel, String newMessage) {
        if (newMessage == null) {
            throw new NullPointerException("message");
        }
        synchronized (lock) {
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            mask = (mask & LOGGED) | outcomeBit;
            message = newMessage;
            label = outcomeLabel;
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
    }

    // Must be called while holding lock and only when head != null.
    private Event dequeue() {
        Node n = head;
        head = n.next;
        if (head == null) {
            tail = null;
        }
        n.next = null;
        return n.event;
    }
}
