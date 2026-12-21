@BitmaskedTimelineStage.ThreadSafe
public class BitmaskedTimelineStage {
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

    public static class Snapshot {
        public final int mask;
        public final String message;
        public final String label;
        public final long revision;
        public final Event[] pendingEvents;
        public final boolean dispatchActive;

        public Snapshot(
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

    private static final int OUTCOME_BITS = SUCCESS | WARNING | FAILURE | SKIPPED;

    private static final class QueueNode {
        final int mask;
        final String message;
        final String label;
        final long revision;
        QueueNode next;

        QueueNode(int mask, String message, String label, long revision) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
        }

        Event copyAsEvent() {
            return new Event(mask, message, label, revision);
        }
    }

    private final Object stateMonitor = new Object();
    private final Timeline timeline;

    private int mask = INITIAL;
    private String message = "";
    private String label = "INITIAL";
    private long revision = 0;

    private QueueNode queueHead;
    private QueueNode queueTail;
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

    private void setOutcome(int outcomeBit, String outcomeLabel, String newMessage) {
        if (newMessage == null) {
            throw new NullPointerException("message");
        }

        synchronized (stateMonitor) {
            ensureRevisionCanAdvance();

            mask = (mask & ~OUTCOME_BITS) | outcomeBit;
            message = newMessage;
            label = outcomeLabel;
            revision++;
        }
    }

    public void log() {
        synchronized (stateMonitor) {
            ensureRevisionCanAdvance();

            long nextRevision = revision + 1;
            int nextMask = mask | LOGGED;
            QueueNode node = new QueueNode(nextMask, message, label, nextRevision);

            mask = nextMask;
            revision = nextRevision;

            if (queueTail == null) {
                queueHead = node;
                queueTail = node;
            } else {
                queueTail.next = node;
                queueTail = node;
            }
        }
    }

    public boolean dispatchNext() {
        QueueNode claimed;

        synchronized (stateMonitor) {
            if (dispatchActive || queueHead == null) {
                return false;
            }

            dispatchActive = true;
            claimed = queueHead;
            queueHead = claimed.next;
            if (queueHead == null) {
                queueTail = null;
            }
        }

        try {
            timeline.report(claimed.copyAsEvent());
            return true;
        } finally {
            synchronized (stateMonitor) {
                dispatchActive = false;
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (stateMonitor) {
            int count = 0;
            QueueNode current = queueHead;
            while (current != null) {
                count++;
                current = current.next;
            }

            Event[] pending = new Event[count];
            current = queueHead;
            for (int i = 0; i < count; i++) {
                pending[i] = current.copyAsEvent();
                current = current.next;
            }

            return new Snapshot(mask, message, label, revision, pending, dispatchActive);
        }
    }

    private void ensureRevisionCanAdvance() {
        if (revision == Long.MAX_VALUE) {
            throw new IllegalStateException("revision overflow");
        }
    }
}
