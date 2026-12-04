package com.intuit.tank.handler;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class WebSocketFrameTapTest {

    private static final byte[] MASK = { 0x11, 0x22, 0x33, 0x44 };

    private final List<String> events = new ArrayList<>();
    private final List<byte[]> payloads = new ArrayList<>();
    private WebSocketFrameTap tap;

    @BeforeEach
    public void init() {
        tap = new WebSocketFrameTap(new WebSocketFrameTap.Listener() {
            @Override
            public void onMessage(boolean binary, byte[] payload) {
                events.add(binary ? "binary" : "text:" + new String(payload, StandardCharsets.UTF_8));
                payloads.add(payload);
            }

            @Override
            public void onClose(Integer statusCode) {
                events.add("close:" + statusCode);
            }
        }, 100_000);
    }

    /** Builds one frame as it would appear on the wire. */
    private static byte[] frame(boolean fin, int opcode, boolean masked, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write((fin ? 0x80 : 0) | opcode);
        int maskBit = masked ? 0x80 : 0;
        if (payload.length < 126) {
            out.write(maskBit | payload.length);
        } else if (payload.length < 65536) {
            out.write(maskBit | 126);
            out.write(payload.length >> 8);
            out.write(payload.length);
        } else {
            out.write(maskBit | 127);
            for (int shift = 56; shift >= 0; shift -= 8) {
                out.write((int) ((long) payload.length >> shift));
            }
        }
        if (masked) {
            out.writeBytes(MASK);
            for (int i = 0; i < payload.length; i++) {
                out.write(payload[i] ^ MASK[i & 3]);
            }
        } else {
            out.writeBytes(payload);
        }
        return out.toByteArray();
    }

    private static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private void feed(byte[]... frames) {
        for (byte[] frame : frames) {
            tap.accept(frame, 0, frame.length);
        }
    }

    @Test
    public void readsUnmaskedServerFramesAndMaskedClientFrames() {
        feed(frame(true, 0x1, false, text("from server")), frame(true, 0x1, true, text("from client")));

        assertEquals(List.of("text:from server", "text:from client"), events);
    }

    @Test
    public void readsFramesWith16And64BitLengths() {
        byte[] medium = new byte[300];
        Arrays.fill(medium, (byte) 7);
        byte[] large = new byte[70_000];
        Arrays.fill(large, (byte) 9);

        feed(frame(true, 0x2, true, medium), frame(true, 0x2, false, large), frame(true, 0x1, false, new byte[0]));

        assertEquals(List.of("binary", "binary", "text:"), events);
        assertArrayEquals(medium, payloads.get(0));
        assertArrayEquals(large, payloads.get(1));
    }

    @Test
    public void joinsFragmentsAndIgnoresAPingBetweenThem() {
        feed(frame(false, 0x1, true, text("one ")),
                frame(true, 0x9, true, text("ping")),
                frame(false, 0x0, true, text("two ")),
                frame(true, 0x0, true, text("three")));

        assertEquals(List.of("text:one two three"), events);
    }

    @Test
    public void reportsCloseWithAndWithoutAStatusCode() {
        feed(frame(true, 0x8, true, new byte[] { 0x03, (byte) 0xe8 }), frame(true, 0x8, false, new byte[0]));

        assertEquals(List.of("close:1000", "close:null"), events);
    }

    @Test
    public void framesMayArriveInAnyChunking() {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        wire.writeBytes(frame(true, 0x1, true, text("first")));
        wire.writeBytes(frame(true, 0x2, false, new byte[200]));
        wire.writeBytes(frame(true, 0x1, true, text("last")));
        byte[] bytes = wire.toByteArray();

        // a byte at a time: every header and payload is split
        for (byte b : bytes) {
            tap.accept(new byte[] { b }, 0, 1);
        }
        assertEquals(List.of("text:first", "binary", "text:last"), events);

        // all at once: several frames in one read
        events.clear();
        tap.accept(bytes, 0, bytes.length);
        assertEquals(List.of("text:first", "binary", "text:last"), events);
    }

    @Test
    public void aMessageOverTheLimitIsSkippedAndTheNextOneIsStillRead() {
        feed(frame(false, 0x2, false, new byte[60_000]), frame(true, 0x0, false, new byte[60_000]),
                frame(true, 0x1, false, text("still here")));

        assertEquals(List.of("text:still here"), events);
        assertFalse(tap.isStopped());
    }

    @Test
    public void stopsAtACompressedFrameRatherThanReportGarbage() {
        byte[] compressed = frame(true, 0x1, false, text("deflated"));
        compressed[0] |= 0x40; // RSV1, set by permessage-deflate

        feed(frame(true, 0x1, false, text("plain")), compressed, frame(true, 0x1, false, text("after")));

        assertEquals(List.of("text:plain"), events);
        assertTrue(tap.isStopped());
    }

    @Test
    public void watchedStreamsPassBytesThroughUnchanged() throws Exception {
        byte[] wire = frame(true, 0x1, true, text("hello"));

        InputStream in = tap.watch(new ByteArrayInputStream(wire));
        assertArrayEquals(wire, in.readAllBytes());
        assertEquals(List.of("text:hello"), events);

        events.clear();
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        OutputStream out = tap.watch(sink);
        out.write(wire, 0, 3);
        out.write(wire[3]);
        out.write(wire, 4, wire.length - 4);
        assertArrayEquals(wire, sink.toByteArray());
        assertEquals(List.of("text:hello"), events);
    }
}
