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

    /**
     * A detached event. Its fields are mutable, but changing them never changes
     * the stage or any event still in its queue.
     */
    public static class Event {
        public int mask;
        public String message;
        public String label;
        public long revision;

        public Event(int mask, String message, String label, long revision) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
        }
    }

    /**
     * A caller-owned, coherent copy of the stage state and pending events.
     */
    public static class Snapshot {
        public int mask;
        public String message;
        public String label;
        public long revision;
        public Event[] pendingEvents;
        public boolean dispatchActive;

        private Snapshot(int mask, String message, String label, long revision,
                         Event[] pendingEvents, boolean dispatchActive) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
            this.pendingEvents = pendingEvents;
            this.dispatchActive = dispatchActive;
        }
    }

    private static final class QueueNode {
        final Event event;
        QueueNode next;

        QueueNode(Event event) {
            this.event = event;
        }
    }

    private final Object stateMonitor = new Object();
    private final Timeline timeline;

    private int mask = INITIAL;
    private String message = "";
    private String label = "INITIAL";
    private long revision = 0L;

    private QueueNode queueHead;
    private QueueNode queueTail;
    private int pendingCount;
    private boolean dispatchActive;

    public BitmaskedTimelineStage(Timeline timeline) {
        if (timeline == null) {
            throw new NullPointerException("timeline");
        }
        this.timeline = timeline;
    }

    public void success(String message) {
        setOutcome(message, SUCCESS, "SUCCESS");
    }

    public void warning(String message) {
        setOutcome(message, WARNING, "WARNING");
    }

    public void failure(String message) {
        setOutcome(message, FAILURE, "FAILURE");
    }

    public void skip(String message) {
        setOutcome(message, SKIPPED, "SKIPPED");
    }

    private void setOutcome(String newMessage, int outcomeBit, String outcomeLabel) {
        if (newMessage == null) {
            throw new NullPointerException("message");
        }

        synchronized (stateMonitor) {
            ensureRevisionAvailable();
            mask = (mask & LOGGED) | outcomeBit;
            message = newMessage;
            label = outcomeLabel;
            revision++;
        }
    }

    public void log() {
        synchronized (stateMonitor) {
            ensureRevisionAvailable();

            int newMask = mask | LOGGED;
            long newRevision = revision + 1L;
            Event event = new Event(newMask, message, label, newRevision);
            QueueNode node = new QueueNode(event);

            if (queueTail == null) {
                queueHead = node;
            } else {
                queueTail.next = node;
            }
            queueTail = node;
            pendingCount++;

            mask = newMask;
            revision = newRevision;
        }
    }

    /**
     * Claims and reports the oldest queued event. The callback runs without
     * the state monitor held. A claimed event is consumed even if reporting
     * throws a RuntimeException.
     */
    public boolean dispatchNext() {
        Event event;

        synchronized (stateMonitor) {
            if (dispatchActive || queueHead == null) {
                return false;
            }

            QueueNode claimed = queueHead;
            queueHead = claimed.next;
            if (queueHead == null) {
                queueTail = null;
            }
            pendingCount--;
            dispatchActive = true;
            event = claimed.event;
        }

        try {
            timeline.report(event);
            return true;
        } finally {
            synchronized (stateMonitor) {
                dispatchActive = false;
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (stateMonitor) {
            Event[] copiedEvents = new Event[pendingCount];
            QueueNode node = queueHead;
            for (int i = 0; i < pendingCount; i++) {
                copiedEvents[i] = copyEvent(node.event);
                node = node.next;
            }

            return new Snapshot(mask, message, label, revision, copiedEvents,
                                dispatchActive);
        }
    }

    private static Event copyEvent(Event event) {
        return new Event(event.mask, event.message, event.label, event.revision);
    }

    private void ensureRevisionAvailable() {
        if (revision == Long.MAX_VALUE) {
            throw new IllegalStateException("revision overflow");
        }
    }
}
