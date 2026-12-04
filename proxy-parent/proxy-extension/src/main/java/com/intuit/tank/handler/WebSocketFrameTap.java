package com.intuit.tank.handler;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Reads WebSocket frames (RFC 6455) out of one direction of a relayed connection and reports each complete message.
 * <p>
 * It only watches: the bytes are relayed unchanged whatever it makes of them. Fragmented messages are joined, client
 * frames are unmasked, and pings and pongs are ignored. If the bytes stop making sense as frames, or a frame is
 * compressed (the recorder asks servers not to compress, but one may anyway), it stops reporting for the rest of the
 * connection rather than record garbage.
 */
class WebSocketFrameTap {

    /** Receives the messages one direction of a connection carried. */
    interface Listener {
        /**
         * @param binary
         *            false for a text message
         */
        void onMessage(boolean binary, byte[] payload);

        /**
         * @param statusCode
         *            the close frame's status code, or null if it had none
         */
        void onClose(Integer statusCode);
    }

    private static final int OP_CONTINUATION = 0x0;
    private static final int OP_TEXT = 0x1;
    private static final int OP_BINARY = 0x2;
    private static final int OP_CLOSE = 0x8;

    private final Listener listener;
    private final int maxMessageSize;

    // the frame being read
    private final byte[] header = new byte[14];
    private int headerLength;
    private int headerNeeded = 2;
    private boolean fin;
    private int opcode;
    private boolean masked;
    private long payloadRemaining;
    private int maskOffset;
    private final byte[] mask = new byte[4];

    // payload of the current control frame (close), which may arrive between the fragments of a message
    private final ByteArrayOutputStream control = new ByteArrayOutputStream();
    // the message being put together from its fragments
    private final ByteArrayOutputStream message = new ByteArrayOutputStream();
    private boolean messageBinary;
    private boolean messageOpen;
    private boolean messageTooLarge;

    private boolean stopped;

    /**
     * @param maxMessageSize
     *            messages larger than this many bytes are relayed but not reported
     */
    WebSocketFrameTap(Listener listener, int maxMessageSize) {
        this.listener = listener;
        this.maxMessageSize = maxMessageSize;
    }

    /** @return true once the tap has given up on this direction */
    boolean isStopped() {
        return stopped;
    }

    /** Feeds the next bytes of the stream, in order. */
    void accept(byte[] buffer, int offset, int length) {
        try {
            int end = offset + length;
            while (offset < end && !stopped) {
                if (headerLength < headerNeeded) {
                    header[headerLength++] = buffer[offset++];
                    if (headerLength == headerNeeded) {
                        parseHeader();
                    }
                } else {
                    int take = (int) Math.min(payloadRemaining, end - offset);
                    payload(buffer, offset, take);
                    offset += take;
                    payloadRemaining -= take;
                }
                if (!stopped && headerLength == headerNeeded && payloadRemaining == 0 && frameHeaderComplete()) {
                    endOfFrame();
                }
            }
        } catch (RuntimeException e) {
            stopped = true;
        }
    }

    /** True when the whole header is in, so payloadRemaining is the real remaining payload. */
    private boolean frameHeaderComplete() {
        return headerNeeded == fullHeaderLength();
    }

    private int fullHeaderLength() {
        int length7 = header[1] & 0x7f;
        int extended = length7 == 126 ? 2 : length7 == 127 ? 8 : 0;
        return 2 + extended + ((header[1] & 0x80) != 0 ? 4 : 0);
    }

    private void parseHeader() {
        if (headerLength == 2) {
            fin = (header[0] & 0x80) != 0;
            opcode = header[0] & 0x0f;
            masked = (header[1] & 0x80) != 0;
            if ((header[0] & 0x70) != 0) {
                // a reserved bit means an extension such as permessage-deflate is in use: the payload is not readable
                stopped = true;
                return;
            }
            headerNeeded = fullHeaderLength();
            if (headerNeeded > 2) {
                return;
            }
        }
        // the whole header is in
        int length7 = header[1] & 0x7f;
        int at = 2;
        long length = length7;
        if (length7 == 126) {
            length = ((header[2] & 0xff) << 8) | (header[3] & 0xff);
            at = 4;
        } else if (length7 == 127) {
            length = 0;
            for (int i = 2; i < 10; i++) {
                length = (length << 8) | (header[i] & 0xff);
            }
            at = 10;
            if (length < 0) {
                stopped = true;
                return;
            }
        }
        if (masked) {
            System.arraycopy(header, at, mask, 0, 4);
        }
        maskOffset = 0;
        payloadRemaining = length;

        boolean controlFrame = opcode >= 0x8;
        if (controlFrame) {
            if (!fin || length > 125) {
                stopped = true; // not a legal control frame
                return;
            }
            control.reset();
        } else if (opcode == OP_TEXT || opcode == OP_BINARY) {
            if (messageOpen) {
                stopped = true; // a new message before the last one finished
                return;
            }
            messageOpen = true;
            messageBinary = opcode == OP_BINARY;
            messageTooLarge = false;
            message.reset();
        } else if (opcode == OP_CONTINUATION) {
            if (!messageOpen) {
                stopped = true; // a continuation of nothing
            }
        } else {
            stopped = true; // an opcode RFC 6455 does not define
        }
    }

    private void payload(byte[] buffer, int offset, int length) {
        boolean controlFrame = opcode >= 0x8;
        if (!controlFrame && (messageTooLarge || message.size() + (long) length > maxMessageSize)) {
            messageTooLarge = true;
            message.reset();
            maskOffset += length;
            return;
        }
        ByteArrayOutputStream target = controlFrame ? control : message;
        if (masked) {
            for (int i = 0; i < length; i++) {
                target.write(buffer[offset + i] ^ mask[maskOffset++ & 3]);
            }
        } else {
            target.write(buffer, offset, length);
        }
    }

    private void endOfFrame() {
        if (opcode == OP_CLOSE) {
            byte[] body = control.toByteArray();
            listener.onClose(body.length >= 2 ? ((body[0] & 0xff) << 8) | (body[1] & 0xff) : null);
        } else if (opcode < 0x8 && fin) {
            if (!messageTooLarge) {
                listener.onMessage(messageBinary, message.toByteArray());
            }
            messageOpen = false;
            message.reset();
        }
        headerLength = 0;
        headerNeeded = 2;
    }

    /** @return a stream that reads from the given one and shows this tap everything read */
    InputStream watch(InputStream in) {
        return new FilterInputStream(in) {
            @Override
            public int read() throws IOException {
                int b = super.read();
                if (b > -1) {
                    accept(new byte[] { (byte) b }, 0, 1);
                }
                return b;
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                int got = super.read(buffer, offset, length);
                if (got > 0) {
                    accept(buffer, offset, got);
                }
                return got;
            }
        };
    }

    /** @return a stream that writes to the given one and shows this tap everything written */
    OutputStream watch(OutputStream out) {
        return new FilterOutputStream(out) {
            @Override
            public void write(int b) throws IOException {
                out.write(b);
                accept(new byte[] { (byte) b }, 0, 1);
            }

            @Override
            public void write(byte[] buffer, int offset, int length) throws IOException {
                // FilterOutputStream would write this a byte at a time
                out.write(buffer, offset, length);
                accept(buffer, offset, length);
            }
        };
    }
}
