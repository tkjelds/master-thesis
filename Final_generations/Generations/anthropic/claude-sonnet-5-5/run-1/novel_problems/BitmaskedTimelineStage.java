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

        public int mask() { return mask; }
        public String message() { return message; }
        public String label() { return label; }
        public long revision() { return revision; }

        public int getMask() { return mask; }
        public String getMessage() { return message; }
        public String getLabel() { return label; }
        public long getRevision() { return revision; }

        @Override
        public String toString() {
            return "Event[mask=" + mask + ", message=" + message + ", label=" + label
                    + ", revision=" + revision + "]";
        }
    }

    public static final class Snapshot {
        private final int mask;
        private final String message;
        private final String label;
        private final long revision;
        private final Event[] pending;
        private final boolean dispatchActive;

        public Snapshot(int mask, String message, String label, long revision,
                        Event[] pending, boolean dispatchActive) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
            this.pending = pending.clone();
            this.dispatchActive = dispatchActive;
        }

        public int mask() { return mask; }
        public String message() { return message; }
        public String label() { return label; }
        public long revision() { return revision; }
        public Event[] pending() { return pending.clone(); }
        public boolean dispatchActive() { return dispatchActive; }

        public int getMask() { return mask; }
        public String getMessage() { return message; }
        public String getLabel() { return label; }
        public long getRevision() { return revision; }
        public Event[] getPending() { return pending.clone(); }
        public boolean isDispatchActive() { return dispatchActive; }
    }

    private final Timeline timeline;
    private final Object lock = new Object();

    private int mask = INITIAL;
    private String message = "";
    private String label = "INITIAL";
    private long revision = 0;

    private Event[] queue = new Event[8];
    private int head = 0;
    private int size = 0;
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

    private void outcome(int bit, String newLabel, String newMessage) {
        if (newMessage == null) {
            throw new NullPointerException("message");
        }
        synchronized (lock) {
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            mask = (mask & LOGGED) | bit;
            message = newMessage;
            label = newLabel;
            revision++;
        }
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

    // must hold lock
    private void enqueue(Event e) {
        if (size == queue.length) {
            Event[] bigger = new Event[queue.length * 2];
            for (int i = 0; i < size; i++) {
                bigger[i] = queue[(head + i) % queue.length];
            }
            queue = bigger;
            head = 0;
        }
        queue[(head + size) % queue.length] = e;
        size++;
    }

    public boolean dispatchNext() {
        Event event;
        synchronized (lock) {
            if (dispatchActive || size == 0) {
                return false;
            }
            event = queue[head];
            queue[head] = null;
            head = (head + 1) % queue.length;
            size--;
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
            Event[] pending = new Event[size];
            for (int i = 0; i < size; i++) {
                pending[i] = queue[(head + i) % queue.length];
            }
            return new Snapshot(mask, message, label, revision, pending, dispatchActive);
        }
    }
}
