package com.intuit.tank.conversation;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import jakarta.xml.bind.annotation.XmlAccessType;
import jakarta.xml.bind.annotation.XmlAccessorType;
import jakarta.xml.bind.annotation.XmlAttribute;
import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlElements;
import jakarta.xml.bind.annotation.XmlRootElement;

@XmlRootElement(name = "session", namespace = Namespace.NAMESPACE_V1)
@XmlAccessorType(XmlAccessType.FIELD)
public class Session {

    @XmlAttribute(name = "collapseRedirects")
    private boolean collapseRedirects = true;

    /** Transactions and WebSocket messages, in the order they were recorded. */
    @XmlElements({
            @XmlElement(name = "transaction", type = Transaction.class, namespace = Namespace.NAMESPACE_V1),
            @XmlElement(name = "webSocketMessage", type = WebSocketMessage.class, namespace = Namespace.NAMESPACE_V1) })
    private List<Object> entries = new ArrayList<Object>();

    /**
     * 
     */
    public Session() {
        super();
    }

    /**
     * @param transactions
     */
    public Session(List<Transaction> transactions, boolean collapseRedirects) {
        super();
        this.collapseRedirects = collapseRedirects;
        this.entries = new ArrayList<Object>(transactions);
    }

    /**
     * @param entries
     *            transactions and WebSocket messages in recorded order
     */
    public static Session ofEntries(List<?> entries, boolean collapseRedirects) {
        Session session = new Session();
        session.collapseRedirects = collapseRedirects;
        session.entries = new ArrayList<Object>(entries);
        return session;
    }

    /**
     * @return the transactions, without the WebSocket messages
     */
    public List<Transaction> getTransactions() {
        return entries.stream().filter(Transaction.class::isInstance).map(Transaction.class::cast)
                .collect(Collectors.toList());
    }

    /**
     * @return transactions and WebSocket messages in recorded order
     */
    public List<Object> getEntries() {
        return entries;
    }

    /**
     * @return the collapseRedirects
     */
    public boolean isCollapseRedirects() {
        return collapseRedirects;
    }

}
