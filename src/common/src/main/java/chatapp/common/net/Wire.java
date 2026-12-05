package chatapp.common.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

/** Rules both ends of the socket share, so client and server cannot drift apart. */
public final class Wire {

    /** Only our own classes and java.base are allowed to be deserialized; nesting and arrays are limited. */
    public static final String FILTER_PATTERN = "maxdepth=20;maxarray=100000;chatapp.**;java.base/*;!*";
    /** Largest single message, in bytes. Counted per message by {@link #read}, not over the whole connection. */
    public static final long MAX_MESSAGE_BYTES = 4L * 1024 * 1024;
    /** Most objects in a single message. Counted per message by {@link #read}. */
    public static final long MAX_MESSAGE_OBJECTS = 100_000;

    private Wire() {
    }

    /** The class, depth and array rules alone (no size limits), for a stream that holds one message. */
    public static ObjectInputFilter filter() {
        return ObjectInputFilter.Config.createFilter(FILTER_PATTERN);
    }

    /** Writes one object, drops the stream's back-reference cache (so later changes are sent), flushes. */
    public static void write(ObjectOutputStream out, Object message) throws IOException {
        out.writeObject(message);
        out.reset();
        out.flush();
    }

    /** Opens an input stream with the shared filter already set. Read from it with {@link #read}. */
    public static ObjectInputStream input(InputStream in) throws IOException {
        ObjectInputStream ois = new ObjectInputStream(in);
        ois.setObjectInputFilter(new MessageFilter());
        return ois;
    }

    /**
     * Reads the next message. The size limits start again from zero for each message: the stream's own counters
     * never reset, so a limit written in the filter pattern would add up over a long connection and end it.
     */
    public static Object read(ObjectInputStream in) throws IOException, ClassNotFoundException {
        if (in.getObjectInputFilter() instanceof MessageFilter f) {
            f.nextMessage();
        }
        return in.readObject();
    }

    /** The shared rules plus the size limits, measured from the start of the current message. */
    private static final class MessageFilter implements ObjectInputFilter {
        private final ObjectInputFilter rules = filter();
        private boolean newMessage = true;
        private long startBytes;
        private long startObjects;

        void nextMessage() {
            newMessage = true;
        }

        @Override
        public Status checkInput(FilterInfo info) {
            if (newMessage) { // the first check of a message: what the stream counted before it belongs to older ones
                newMessage = false;
                startBytes = info.streamBytes();
                startObjects = info.references();
            }
            if (info.streamBytes() - startBytes > MAX_MESSAGE_BYTES
                    || info.references() - startObjects > MAX_MESSAGE_OBJECTS) {
                return Status.REJECTED;
            }
            return rules.checkInput(info);
        }
    }
}
