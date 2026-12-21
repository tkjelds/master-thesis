@BitmaskedTimelineStage.ThreadSafe
public final class BitmaskedTimelineStage {
    @interface ThreadSafe {}

    public static final int INITIAL = 2;
    public static final int SUCCESS = 4;
    public static final int WARNING = 8;
    public static final int FAILURE = 16;
    public static final int SKIPPED = 32;
    public static final int LOGGED = 64;

    public interface Timeline {
        void report(Event event);
    }

    public static final class Event {
        public final int mask;
        public final String message;
        public final String label;
        public final long revision;

        private Event(int mask, String message, String label, long revision) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
        }
    }

    public static final class Snapshot {
        public final int mask;
        public final String message;
        public final String label;
        public final long revision;
        public final Event[] pendingEvents;
        public final boolean dispatchActive;

        private Snapshot(
                int mask,
                String message,
                String label,
                long revision,
                Event[] pendingEvents,
                boolean dispatchActive) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
            this.pendingEvents = pendingEvents;
            this.dispatchActive = dispatchActive;
        }
    }

    private static final class Node {
        private final Event event;
        private Node next;

        private Node(Event event) {
            this.event = event;
        }
    }

    private final Timeline timeline;
    private final Object monitor = new Object();

    private int mask = INITIAL;
    private String message = "";
    private String label = "INITIAL";
    private long revision = 0;
    private Node head;
    private Node tail;
    private boolean dispatchActive;

    public BitmaskedTimelineStage(Timeline timeline) {
        if (timeline == null) {
            throw new NullPointerException("timeline");
        }
        this.timeline = timeline;
    }

    public void success(String message) {
        setOutcome(SUCCESS, "SUCCESS", message);
    }

    public void warning(String message) {
        setOutcome(WARNING, "WARNING", message);
    }

    public void failure(String message) {
        setOutcome(FAILURE, "FAILURE", message);
    }

    public void skip(String message) {
        setOutcome(SKIPPED, "SKIPPED", message);
    }

    private void setOutcome(int outcome, String outcomeLabel, String newMessage) {
        if (newMessage == null) {
            throw new NullPointerException("message");
        }
        synchronized (monitor) {
            checkRevision();
            mask = (mask & LOGGED) | outcome;
            message = newMessage;
            label = outcomeLabel;
            revision++;
        }
    }

    public void log() {
        synchronized (monitor) {
            checkRevision();
            int newMask = mask | LOGGED;
            long newRevision = revision + 1;
            Event event = new Event(newMask, message, label, newRevision);
            Node node = new Node(event);

            mask = newMask;
            revision = newRevision;
            if (tail == null) {
                head = node;
            } else {
                tail.next = node;
            }
            tail = node;
        }
    }

    public boolean dispatchNext() {
        Event event;
        synchronized (monitor) {
            if (dispatchActive || head == null) {
                return false;
            }
            Node claimed = head;
            head = claimed.next;
            if (head == null) {
                tail = null;
            }
            dispatchActive = true;
            event = claimed.event;
        }

        try {
            timeline.report(event);
            return true;
        } finally {
            synchronized (monitor) {
                dispatchActive = false;
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            int count = 0;
            for (Node node = head; node != null; node = node.next) {
                if (count == Integer.MAX_VALUE) {
                    throw new IllegalStateException("Too many pending events");
                }
                count++;
            }

            Event[] events = new Event[count];
            int index = 0;
            for (Node node = head; node != null; node = node.next) {
                Event event = node.event;
                events[index++] = new Event(
                        event.mask, event.message, event.label, event.revision);
            }

            return new Snapshot(mask, message, label, revision, events, dispatchActive);
        }
    }

    private void checkRevision() {
        if (revision == Long.MAX_VALUE) {
            throw new IllegalStateException("Revision overflow");
        }
    }
}
