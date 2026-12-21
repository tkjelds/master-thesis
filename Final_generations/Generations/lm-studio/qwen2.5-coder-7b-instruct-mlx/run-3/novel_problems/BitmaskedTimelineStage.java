@BitmaskedTimelineStage.ThreadSafe
public class BitmaskedTimelineStage {
    @interface ThreadSafe {}

    private static final int INITIAL = 2;
    private static final int SUCCESS = 4;
    private static final int WARNING = 8;
    private static final int FAILURE = 16;
    private static final int SKIPPED = 32;
    private static final int LOGGED = 64;

    private volatile int mask = INITIAL;
    private String message = "";
    private String label = "INITIAL";
    private int revision = 0;
    private final Object lock = new Object();
    private Event[] queue = new Event[10];
    private int head = 0;
    private int tail = 0;

    public void report(Event event) {
        synchronized (lock) {
            int newMask = mask;
            switch (event.type) {
                case SUCCESS:
                    newMask |= SUCCESS;
                    message = event.message;
                    label = "SUCCESS";
                    break;
                case WARNING:
                    newMask |= WARNING;
                    message = event.message;
                    label = "WARNING";
                    break;
                case FAILURE:
                    newMask |= FAILURE;
                    message = event.message;
                    label = "FAILURE";
                    break;
                case SKIPPED:
                    newMask |= SKIPPED;
                    message = event.message;
                    label = "SKIPPED";
                    break;
                case LOG:
                    newMask |= LOGGED;
                    Event logEvent = new Event(mask, message, label, revision);
                    newMask |= LOGGED;
                    enqueue(logEvent);
                    break;
            }
            mask = newMask;
        }
    }

    public void enqueue(Event event) {
        while (true) {
            int newHead = (head + 1) % queue.length;
            if (newHead == tail) {
                synchronized (lock) {
                    int newTail = tail;
                    if (newHead == newTail) {
                        Event[] newQueue = new Event[queue.length * 2];
                        System.arraycopy(queue, head, newQueue, 0, queue.length - head);
                        System.arraycopy(queue, 0, newQueue, queue.length - head, tail);
                        queue = newQueue;
                        head = 0;
                        tail = queue.length - 1;
                    }
                }
            } else {
                break;
            }
        }
        queue[head] = event;
        head = newHead;
    }

    public int dispatchNext() {
        Event event = null;
        synchronized (lock) {
            if (head == tail || dispatching) return false;
            dispatching = true;
            event = queue[tail];
        }
        try {
            report(event);
            synchronized (lock) {
                tail = (tail + 1) % queue.length;
                dispatching = false;
            }
        } catch (RuntimeException e) {
            synchronized (lock) {
                dispatching = false;
            }
            throw e;
        }
        return true;
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            Event[] pendingEvents = new Event[head - tail];
            System.arraycopy(queue, tail, pendingEvents, 0, head - tail);
            return new Snapshot(mask, message, label, revision, pendingEvents, dispatching);
        }
    }

    private static class Event {
        final int type;
        final String message;

        Event(int type, String message) {
            this.type = type;
            this.message = message;
        }

        static final int SUCCESS = 1;
        static final int WARNING = 2;
        static final int FAILURE = 3;
        static final int SKIPPED = 4;
        static final int LOG = 5;
    }

    private static class Snapshot {
        final int mask;
        final String message;
        final String label;
        final int revision;
        final Event[] pendingEvents;
        final boolean dispatching;

        Snapshot(int mask, String message, String label, int revision, Event[] pendingEvents, boolean dispatching) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
            this.pendingEvents = pendingEvents;
            this.dispatching = dispatching;
        }
    }

    private boolean dispatching = false;
}
