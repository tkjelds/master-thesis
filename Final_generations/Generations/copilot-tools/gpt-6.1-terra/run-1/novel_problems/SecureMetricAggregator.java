@SecureMetricAggregator.ThreadSafe
public final class SecureMetricAggregator {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public record Statistics(long observationTime, long count, double mean,
                             double median, double variance) {}

    private static final int STRIPE_COUNT = 16;
    private static final double MAX_DOUBLE = 0x1.fffffffffffffp1023;

    private static final class Batch {
        final double[] values;
        final long expiration;
        Batch next;

        Batch(double[] values, long expiration, Batch next) {
            this.values = values;
            this.expiration = expiration;
            this.next = next;
        }
    }

    private static final class Stripe {
        Batch head;
    }

    private static final class Copy {
        double[] values;
        int position;
        Copy next;
        Copy parent;
        Copy left;
        Copy right;

        Copy(double[] values, Copy next) {
            this.values = values;
            this.next = next;
        }
    }

    private static final class Snapshot {
        long time;
        long count;
        Copy copies;
    }

    private final Clock clock;
    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];
    private final Object selectionLock = new Object();
    private int nextStripe;

    public SecureMetricAggregator(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public void put(double[] measurements, long ttl) {
        if (measurements == null || measurements.length == 0 || ttl <= 0) {
            throw new IllegalArgumentException("invalid measurements or ttl");
        }
        double[] values = new double[measurements.length];
        for (int i = 0; i < values.length; i++) {
            double value = measurements[i];
            if (value - value != 0.0) {
                throw new IllegalArgumentException("measurements must be finite");
            }
            values[i] = value;
        }

        int index;
        synchronized (selectionLock) {
            index = nextStripe;
            nextStripe = (nextStripe + 1) % STRIPE_COUNT;
        }
        Stripe stripe = stripes[index];
        synchronized (stripe) {
            long now = clock.now();
            if (now > 9223372036854775807L - ttl) {
                throw new IllegalArgumentException("expiration timestamp overflow");
            }
            stripe.head = new Batch(values, now + ttl, stripe.head);
        }
    }

    public long removeExpired() {
        return removeWithLocks(0);
    }

    private long removeWithLocks(int index) {
        if (index == stripes.length) {
            return purge(clock.now());
        }
        synchronized (stripes[index]) {
            return removeWithLocks(index + 1);
        }
    }

    private long purge(long now) {
        long removed = 0;
        for (int i = 0; i < stripes.length; i++) {
            Batch previous = null;
            Batch batch = stripes[i].head;
            while (batch != null) {
                if (batch.expiration <= now) {
                    removed += batch.values.length;
                    if (previous == null) {
                        stripes[i].head = batch.next;
                    } else {
                        previous.next = batch.next;
                    }
                } else {
                    previous = batch;
                }
                batch = batch.next;
            }
        }
        return removed;
    }

    public Statistics statistics() {
        Snapshot snapshot = new Snapshot();
        captureWithLocks(0, snapshot);
        if (snapshot.count == 0) {
            double nan = 0.0 / 0.0;
            return new Statistics(snapshot.time, 0, nan, nan, nan);
        }

        double scale = 0.0;
        for (Copy copy = snapshot.copies; copy != null; copy = copy.next) {
            for (double value : copy.values) {
                double magnitude = value < 0.0 ? -value : value;
                if (magnitude > scale) {
                    scale = magnitude;
                }
            }
        }

        double mean = 0.0;
        double variance = 0.0;
        if (scale != 0.0) {
            double sum = 0.0;
            double correction = 0.0;
            for (Copy copy = snapshot.copies; copy != null; copy = copy.next) {
                for (double value : copy.values) {
                    double term = value / scale;
                    double next = sum + term;
                    if (abs(sum) >= abs(term)) {
                        correction += (sum - next) + term;
                    } else {
                        correction += (term - next) + sum;
                    }
                    sum = next;
                }
            }
            double normalizedMean = (sum + correction) / snapshot.count;
            if (normalizedMean > 1.0) {
                normalizedMean = 1.0;
            } else if (normalizedMean < -1.0) {
                normalizedMean = -1.0;
            }
            mean = normalizedMean * scale;
            if (scale / snapshot.count >= 0x1.0p-1022) {
                sum = 0.0;
                correction = 0.0;
                boolean finite = true;
                outer:
                for (Copy copy = snapshot.copies; copy != null; copy = copy.next) {
                    for (double value : copy.values) {
                        double term = value / snapshot.count;
                        double next = sum + term;
                        if (next - next != 0.0) {
                            finite = false;
                            break outer;
                        }
                        if (abs(sum) >= abs(term)) {
                            correction += (sum - next) + term;
                        } else {
                            correction += (term - next) + sum;
                        }
                        sum = next;
                    }
                }
                double directMean = sum + correction;
                if (finite && directMean - directMean == 0.0) {
                    mean = directMean;
                }
            }

            double center = snapshot.copies.values[0];
            sum = 0.0;
            correction = 0.0;
            for (Copy copy = snapshot.copies; copy != null; copy = copy.next) {
                for (double value : copy.values) {
                    double term = normalizedDifference(value, center, scale);
                    double next = sum + term;
                    if (abs(sum) >= abs(term)) {
                        correction += (sum - next) + term;
                    } else {
                        correction += (term - next) + sum;
                    }
                    sum = next;
                }
            }
            double centeredMean = (sum + correction) / snapshot.count;
            sum = 0.0;
            correction = 0.0;
            for (Copy copy = snapshot.copies; copy != null; copy = copy.next) {
                for (double value : copy.values) {
                    double difference = normalizedDifference(value, center, scale) - centeredMean;
                    double term = difference * difference;
                    double next = sum + term;
                    if (abs(sum) >= abs(term)) {
                        correction += (sum - next) + term;
                    } else {
                        correction += (term - next) + sum;
                    }
                    sum = next;
                }
            }
            variance = ((sum + correction) / snapshot.count * scale) * scale;
        }

        double median = median(snapshot.copies, snapshot.count);
        return new Statistics(snapshot.time, snapshot.count, mean, median, variance);
    }

    private void captureWithLocks(int index, Snapshot snapshot) {
        if (index == stripes.length) {
            snapshot.time = clock.now();
            purge(snapshot.time);
            for (Stripe stripe : stripes) {
                for (Batch batch = stripe.head; batch != null; batch = batch.next) {
                    double[] values = new double[batch.values.length];
                    for (int i = 0; i < values.length; i++) {
                        values[i] = batch.values[i];
                    }
                    snapshot.copies = new Copy(values, snapshot.copies);
                    snapshot.count += values.length;
                }
            }
            return;
        }
        synchronized (stripes[index]) {
            captureWithLocks(index + 1, snapshot);
        }
    }

    private static double abs(double value) {
        return value < 0.0 ? -value : value;
    }

    private static double normalizedDifference(double value, double center, double scale) {
        double difference = value - center;
        if (difference - difference != 0.0) {
            return value / scale - center / scale;
        }
        return difference / scale;
    }

    private static void sort(double[] values) {
        int length = values.length;
        for (int i = length / 2; i > 0; i--) {
            siftDown(values, i - 1, length);
        }
        for (int end = length - 1; end > 0; end--) {
            double value = values[0];
            values[0] = values[end];
            values[end] = value;
            siftDown(values, 0, end);
        }
    }

    private static void siftDown(double[] values, int root, int length) {
        while (root < length / 2) {
            int child = root * 2 + 1;
            if (child + 1 < length && values[child] < values[child + 1]) {
                child++;
            }
            if (values[root] >= values[child]) {
                return;
            }
            double value = values[root];
            values[root] = values[child];
            values[child] = value;
            root = child;
        }
    }

    private static Copy nodeAt(Copy root, long index) {
        long bit = 1;
        while (bit <= index / 2) {
            bit *= 2;
        }
        for (bit /= 2; bit != 0; bit /= 2) {
            root = (index & bit) == 0 ? root.left : root.right;
        }
        return root;
    }

    private static void swapPayload(Copy a, Copy b) {
        double[] values = a.values;
        int position = a.position;
        a.values = b.values;
        a.position = b.position;
        b.values = values;
        b.position = position;
    }

    private static double median(Copy copies, long count) {
        Copy root = null;
        long size = 0;
        for (Copy copy = copies; copy != null;) {
            Copy next = copy.next;
            sort(copy.values);
            size++;
            if (root == null) {
                root = copy;
            } else {
                Copy parent = nodeAt(root, size / 2);
                copy.parent = parent;
                if ((size & 1) == 0) {
                    parent.left = copy;
                } else {
                    parent.right = copy;
                }
                Copy current = copy;
                while (current.parent != null
                        && current.values[current.position]
                        < current.parent.values[current.parent.position]) {
                    swapPayload(current, current.parent);
                    current = current.parent;
                }
            }
            copy = next;
        }

        long middle = count / 2;
        double lower = 0.0;
        double upper = 0.0;
        for (long i = 0; i <= middle; i++) {
            double value = root.values[root.position++];
            if (i == (count - 1) / 2) {
                lower = value;
            }
            if (i == middle) {
                upper = value;
                break;
            }
            if (root.position == root.values.length) {
                if (size == 1) {
                    root = null;
                } else {
                    Copy last = nodeAt(root, size);
                    root.values = last.values;
                    root.position = last.position;
                    if (last.parent.left == last) {
                        last.parent.left = null;
                    } else {
                        last.parent.right = null;
                    }
                }
                size--;
            }
            if (root != null) {
                Copy current = root;
                while (current.left != null) {
                    Copy child = current.left;
                    if (current.right != null
                            && current.right.values[current.right.position]
                            < child.values[child.position]) {
                        child = current.right;
                    }
                    if (current.values[current.position] <= child.values[child.position]) {
                        break;
                    }
                    swapPayload(current, child);
                    current = child;
                }
            }
        }
        if ((count & 1) != 0) {
            return upper;
        }
        if ((lower < 0.0 && upper < 0.0 || lower > 0.0 && upper > 0.0)
                && (abs(lower) > MAX_DOUBLE / 2.0 || abs(upper) > MAX_DOUBLE / 2.0)) {
            return lower / 2.0 + upper / 2.0;
        }
        return (lower + upper) / 2.0;
    }
}
