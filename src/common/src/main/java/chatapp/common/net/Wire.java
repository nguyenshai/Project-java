package chatapp.common.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

/** Rules both ends of the socket share, so client and server cannot drift apart. */
public final class Wire {

    /** Only our own classes and java.base are allowed to be deserialized. */
    public static final String FILTER_PATTERN =
            "maxdepth=20;maxrefs=100000;maxarray=100000;maxbytes=4194304;chatapp.**;java.base/*;!*";

    private Wire() {
    }

    public static ObjectInputFilter filter() {
        return ObjectInputFilter.Config.createFilter(FILTER_PATTERN);
    }

    /** Writes one object, drops the stream's back-reference cache (so later changes are sent), flushes. */
    public static void write(ObjectOutputStream out, Object message) throws IOException {
        out.writeObject(message);
        out.reset();
        out.flush();
    }

    /** Opens an input stream with the shared filter already set. */
    public static ObjectInputStream input(InputStream in) throws IOException {
        ObjectInputStream ois = new ObjectInputStream(in);
        ois.setObjectInputFilter(filter());
        return ois;
    }
}
