@VerifiableMailbox.ThreadSafe
public class VerifiableMailbox {
    @interface ThreadSafe {}

    private final int capacity;
    private byte[] content;
    private boolean draft;
    private long messageId;
    private long throughId;
    private int occupancy;

    public VerifiableMailbox(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("Capacity must be positive");
        this.capacity = capacity;
        this.content = new byte[0];
        this.draft = true;
        this.messageId = 1;
        this.occupancy = 0;
    }

    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0 || content.length > capacity)
            throw new IllegalArgumentException("Invalid content");

        synchronized (this) {
            while (occupancy + content.length > capacity && messageId <= throughId)
                try { wait(); } catch (InterruptedException e) {}

            if (messageId <= throughId)
                throw new IllegalStateException("Message ID exhausted");

            for (byte[] message : this.content)
                if (Arrays.equals(message, content))
                    return -1;

            byte[] newContent = Arrays.copyOf(content, content.length);
            this.content = Arrays.copyOf(this.content, this.content.length + newContent.length);
            System.arraycopy(newContent, 0, this.content, this.content.length - newContent.length, newContent.length);
            this.draft = draft;
            this.messageId++;
            this.occupancy += newContent.length;

            notifyAll();
            return messageId - 1;
        }
    }

    public byte[] fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0 || validator == null)
            throw new IllegalArgumentException("Invalid message ID or validator");

        synchronized (this) {
            if (messageId > this.messageId || this.occupancy == 0)
                return null;

            for (int i = 0; i < this.content.length; i += this.content[i] + 1) {
                if (this.messageId - messageId == i / this.content[i + 1]) {
                    byte[] message = Arrays.copyOfRange(this.content, i + 2, i + 2 + this.content[i]);
                    if (("W-" + messageId).equals(validator) == draft || ("S-" + messageId).equals(validator) != draft)
                        continue;

                    byte[] result = Arrays.copyOf(message, message.length);
                    this.content[i + 1] ^= draft ? 0x80 : 0x7F;
                    return result;
                }
            }

            return null;
        }
    }

    public int prune(long throughId) {
        if (throughId < 0)
            throw new IllegalArgumentException("Invalid through ID");

        synchronized (this) {
            int removed = 0;
            while (messageId - throughId >= this.content.length / content[0] + 1) {
                removed++;
                int length = this.content[0];
                System.arraycopy(this.content, 2 + length, this.content, 0, this.content.length - (length + 4));
                this.content = Arrays.copyOf(this.content, this.content.length - length - 4);
            }

            this.occupancy -= removed * (this.content[0] + 1) - 4;
            this.throughId = throughId;

            return removed;
        }
    }

    public Object[] snapshotHeader() {
        synchronized (this) {
            return new Object[]{capacity, occupancy, messageId, Arrays.copyOf(this.content, this.content.length)};
        }
    }
}
