package chatapp.common.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InvalidClassException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The size limits count each message on its own, never the whole connection. */
class WireTest {

    /** Writes the messages on one stream, as one connection would, and opens it for reading. */
    private static ObjectInputStream connection(List<?> messages) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = new ObjectOutputStream(bytes);
        for (Object m : messages) {
            Wire.write(out, m);
        }
        return Wire.input(new ByteArrayInputStream(bytes.toByteArray()));
    }

    private static ArrayList<String> rows(int count, int length) {
        ArrayList<String> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(String.valueOf(i % 10).repeat(length - 7) + String.format("%07d", i));
        }
        return rows;
    }

    @Test
    void manyMessagesAddingUpToMoreThanTheLimitsStillArrive() throws Exception {
        // 40 replies of about 120 KB and 2,000 objects each: 4.8 MB and 80,000 objects on one connection
        List<ArrayList<String>> sent = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            sent.add(rows(2_000, 60));
        }
        // and 60 replies of 2,000 small objects: well past 100,000 objects in all
        List<ArrayList<Integer>> small = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            ArrayList<Integer> numbers = new ArrayList<>();
            for (int j = 0; j < 2_000; j++) {
                numbers.add(1_000 + j);
            }
            small.add(numbers);
        }
        List<Object> all = new ArrayList<>(sent);
        all.addAll(small);
        try (ObjectInputStream in = connection(all)) {
            for (Object expected : all) {
                assertEquals(expected, Wire.read(in));
            }
        }
    }

    @Test
    void oneMessageOverTheByteLimitIsRefused() throws Exception {
        // 40,000 pairs of a 125-character text and a number: about 5 MB but only 80,000 objects
        ArrayList<Object> big = new ArrayList<>();
        List<String> texts = rows(40_000, 125);
        for (int i = 0; i < texts.size(); i++) {
            big.add(texts.get(i));
            big.add(1_000 + i);
        }
        try (ObjectInputStream in = connection(List.of(big))) {
            assertThrows(InvalidClassException.class, () -> Wire.read(in));
        }
    }

    @Test
    void oneMessageOverTheObjectLimitIsRefused() throws Exception {
        ArrayList<Integer> many = new ArrayList<>();
        for (int i = 0; i < 120_000; i++) {
            many.add(1_000 + i);
        }
        try (ObjectInputStream in = connection(List.of(many))) {
            assertThrows(InvalidClassException.class, () -> Wire.read(in));
        }
    }

    @Test
    void aClassOutsideTheProjectIsRefused() throws Exception {
        try (ObjectInputStream in = connection(List.of(new java.awt.Point(1, 2)))) {
            assertThrows(InvalidClassException.class, () -> Wire.read(in));
        }
    }
}
