package io.github.bartal.cards.net;

import static org.junit.jupiter.api.Assertions.*;

import io.github.bartal.cards.net.IsoMessage.BadMessage;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.junit.jupiter.api.Test;

class IsoMessageTest {
    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    @Test
    void writesTheExactBytes() {
        // Fields 2, 4 and 11: bits 2, 4 and 11 of the bitmap, so 0101 0000 0010 0000...
        IsoMessage message = new IsoMessage("0100").set(2, "9999990000000014").set(4, 12_345).set(11, 7);
        assertEquals("0100" + "5020000000000000" + "16" + "9999990000000014" + "000000012345" + "000007", new String(message.toBytes(), StandardCharsets.US_ASCII));
    }

    @Test
    void fieldsAbove64NeedASecondBitmap() {
        byte[] bytes = new IsoMessage("0800").set(11, 1).set(70, "301").toBytes();
        assertEquals("0800" + "8020000000000000" + "0400000000000000" + "000001" + "301", new String(bytes, StandardCharsets.US_ASCII));
        assertEquals("301", IsoMessage.fromBytes(bytes).get(70));
    }

    @Test
    void refusesWhatItCannotRead() {
        for (String bad : new String[]{"", "01", "0100", "0100ZZZZZZZZZZZZZZZZ", "01005020000000000000", "0100400000000000000099123", "01000000000000000001", "0100002000000000000000000A", "01000020000000000000000001X"}) {
            assertThrows(BadMessage.class, () -> IsoMessage.fromBytes(ascii(bad)), bad);
        }
    }

    @Test
    void nothingStrangeCanCrashIt() {
        Random random = new Random(3);
        byte[] good = new IsoMessage("0100").set(2, "9999990000000014").set(4, 500).set(11, 7).set(41, "T0000001").toBytes();
        for (int i = 0; i < 50_000; i++) {
            byte[] bytes = good.clone();
            for (int k = random.nextInt(4); k >= 0; k--) bytes[random.nextInt(bytes.length)] = (byte) random.nextInt(256);
            try {
                IsoMessage message = IsoMessage.fromBytes(bytes);
                assertArrayEquals(message.toBytes(), IsoMessage.fromBytes(message.toBytes()).toBytes());
            } catch (BadMessage expected) {
                // the only way it may fail
            }
        }
    }

    @Test
    void neverShowsTheCardNumber() {
        String shown = new IsoMessage("0100").set(2, "9999990000000014").toString();
        assertFalse(shown.contains("9999990000000014"));
        assertTrue(shown.contains("999999******0014"));
    }
}
