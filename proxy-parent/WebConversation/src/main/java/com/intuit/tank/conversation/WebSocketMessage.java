package com.intuit.tank.conversation;

import java.nio.charset.StandardCharsets;

import jakarta.xml.bind.annotation.XmlAccessType;
import jakarta.xml.bind.annotation.XmlAccessorType;
import jakarta.xml.bind.annotation.XmlAttribute;
import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlEnum;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlTransient;
import jakarta.xml.bind.annotation.XmlType;

/**
 * One complete WebSocket message recorded on an upgraded connection, with fragments already joined. It sits in a
 * recording beside the transactions, in the order things happened, and names its connection by the
 * {@link Transaction#getConnectionId() connectionId} of the handshake transaction that opened it.
 */
@XmlRootElement(name = "webSocketMessage", namespace = Namespace.NAMESPACE_V1)
@XmlType(name = "webSocketMessage", namespace = Namespace.NAMESPACE_V1)
@XmlAccessorType(XmlAccessType.FIELD)
public class WebSocketMessage {

    @XmlEnum
    public enum Direction {
        /** sent by the browser */
        client,
        /** sent by the server */
        server
    }

    @XmlEnum
    public enum Type {
        text, binary,
        /** the close frame; its status code, if it carried one, is in closeCode */
        close
    }

    @XmlAttribute
    private String connectionId;
    @XmlAttribute
    private Direction direction;
    @XmlAttribute
    private Type type;
    /** When the message was seen, in epoch milliseconds; 0 if unknown. */
    @XmlAttribute
    private long timestamp;
    @XmlAttribute
    private Integer closeCode;
    @XmlElement(name = "body", namespace = Namespace.NAMESPACE_V1)
    private byte[] body;

    public WebSocketMessage() {
    }

    public WebSocketMessage(String connectionId, Direction direction, Type type, byte[] body, long timestamp) {
        this.connectionId = connectionId;
        this.direction = direction;
        this.type = type;
        this.body = body;
        this.timestamp = timestamp;
    }

    public String getConnectionId() {
        return connectionId;
    }

    public void setConnectionId(String connectionId) {
        this.connectionId = connectionId;
    }

    public Direction getDirection() {
        return direction;
    }

    public void setDirection(Direction direction) {
        this.direction = direction;
    }

    public Type getType() {
        return type;
    }

    public void setType(Type type) {
        this.type = type;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    public Integer getCloseCode() {
        return closeCode;
    }

    public void setCloseCode(Integer closeCode) {
        this.closeCode = closeCode;
    }

    public byte[] getBody() {
        return body;
    }

    public void setBody(byte[] body) {
        this.body = body;
    }

    @XmlTransient
    public String getBodyAsString() {
        return body != null ? new String(body, StandardCharsets.UTF_8) : "";
    }

    @Override
    public String toString() {
        return "WebSocket " + direction + " " + type + " [" + connectionId + "] "
                + (type == Type.text ? getBodyAsString() : (body != null ? body.length : 0) + " bytes");
    }
}
