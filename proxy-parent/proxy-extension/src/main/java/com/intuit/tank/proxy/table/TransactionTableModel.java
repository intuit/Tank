/**
 * Copyright 2011 Intuit Inc. All Rights Reserved
 */
package com.intuit.tank.proxy.table;

/*
 * #%L
 * proxy-extension
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.Vector;
import java.util.stream.Collectors;

import javax.swing.table.DefaultTableModel;

import com.intuit.tank.conversation.Transaction;
import com.intuit.tank.conversation.WebSocketMessage;
import com.intuit.tank.entity.Application;
import com.intuit.tank.util.HeaderParser;

/**
 * TransactionTableModel
 * 
 * @author dangleton
 * 
 */
public class TransactionTableModel extends DefaultTableModel {

    private static final long serialVersionUID = 1L;

    private static final int STATUS_INDEX = 5;
    private static final int FILTERED_INDEX = 6;
    private static final int REDIRECTED_INDEX = 7;

    private static final int WS_MESSAGES_INDEX = 8;
    private List<Transaction> dataList = new ArrayList<Transaction>();
    /** Every transaction and WebSocket message added, in the order they were recorded. */
    private List<Object> recorded = new ArrayList<Object>();
    /** dataList index of the handshake transaction of each WebSocket connection, by connection id */
    private Map<String, Integer> webSocketRows = new HashMap<String, Integer>();
    private static Transaction NULL_TRANSACTION = new Transaction();
    private Set<String> hostSet = new TreeSet<String>();

    private static final String[] COLUMN_NAMES = new String[] {
            "#",
            "Method",
            "Path",
            "Url",
            "Content-Type",
            "Status Code",
            "Filtered",
            "wasRedirect",
            "WS Messages"
    };

    public TransactionTableModel() {
        this.setColumnCount(COLUMN_NAMES.length);
        this.setColumnIdentifiers(COLUMN_NAMES);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Class<?> getColumnClass(int columnIndex) {
        if (columnIndex == 0 || columnIndex == STATUS_INDEX || columnIndex == WS_MESSAGES_INDEX) {
            return Integer.class;
        } else if (columnIndex == FILTERED_INDEX || columnIndex == REDIRECTED_INDEX) {
            return Boolean.class;
        }
        return String.class;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean isCellEditable(int arg0, int arg1) {
        return false;
    }

    public void addTransaction(Transaction t, boolean filtered) {
        HeaderParser req = new HeaderParser(t.getRequest());
        HeaderParser res = new HeaderParser(t.getResponse());
        Vector<Object> rowData = new Vector<Object>(COLUMN_NAMES.length + 1);
        rowData.add(dataList.size() + 1);
        rowData.add(req.getMethod());
        rowData.add(req.getPath());
        rowData.add(req.getUrl(t.getRequest().getProtocol()));
        rowData.add(res.getContentType());
        rowData.add(res.getStatusCode());
        rowData.add(filtered ? Boolean.TRUE : Boolean.FALSE);
        rowData.add(t.getRequest().getHeaders().contains(Application.REDIRECT_MARKER));
        rowData.add(t.getConnectionId() != null ? Integer.valueOf(0) : null);
        if (t.getConnectionId() != null) {
            webSocketRows.put(t.getConnectionId(), dataList.size());
        }
        recorded.add(t);
        dataList.add(t);
        hostSet.add(req.getHost());
        this.addRow(rowData);
    }

    /**
     * @return the hostSet
     */
    public Set<String> getHostSet() {
        return hostSet;
    }

    /**
     * @param hostSet
     *            the hostSet to set
     */
    public void setHostSet(Set<String> hostSet) {
        this.hostSet = hostSet;
    }

    public void setTransactions(List<Transaction> transactions) {
        clear();
        for (Transaction t : transactions) {
            addTransaction(t, false);
        }
    }

    public Transaction getTransactionForIndex(int index) {
        Transaction ret = null;
        if (index >= 0 && index < dataList.size()) {
            ret = dataList.get(index);
        }
        return ret;
    }

    public void removeTransaction(Transaction t, int rowIndex) {
        if (dataList.remove(t)) {
            dataList.add(rowIndex, NULL_TRANSACTION);
            for (int i = getRowCount(); --i >= 0;) {
                if ((Integer) getValueAt(i, 0) - 1 == rowIndex) {
                    this.removeRow(i);
                    break;
                }
            }
        }
    }

    /**
     * 
     */
    /**
     * Adds a message recorded on a WebSocket connection. Messages have no row of their own: the row of the
     * connection's handshake counts them.
     */
    public void addWebSocketMessage(WebSocketMessage message) {
        recorded.add(message);
        Integer dataIndex = webSocketRows.get(message.getConnectionId());
        if (dataIndex != null) {
            for (int i = getRowCount(); --i >= 0;) {
                if ((Integer) getValueAt(i, 0) - 1 == dataIndex) {
                    Integer count = (Integer) getValueAt(i, WS_MESSAGES_INDEX);
                    setValueAt(count == null ? 1 : count + 1, i, WS_MESSAGES_INDEX);
                    break;
                }
            }
        }
    }

    /**
     * Replaces the contents with a recording.
     *
     * @param entries
     *            transactions and WebSocket messages in recorded order
     */
    public void setEntries(List<?> entries) {
        clear();
        for (Object entry : entries) {
            if (entry instanceof Transaction) {
                addTransaction((Transaction) entry, false);
            } else if (entry instanceof WebSocketMessage) {
                addWebSocketMessage((WebSocketMessage) entry);
            }
        }
    }

    /**
     * @return everything that was recorded, in order, including transactions that are filtered
     */
    public List<Object> getAllEntries() {
        List<Object> ret = new ArrayList<Object>(recorded.size());
        for (Object entry : recorded) {
            if (entry instanceof WebSocketMessage || dataList.contains(entry)) {
                ret.add(entry);
            }
        }
        return ret;
    }

    /**
     * @return what a saved recording should hold, in recorded order: the transactions that are neither removed nor
     *         filtered, and the WebSocket messages of the connections whose handshake is among them
     */
    public List<Object> getEntries() {
        Set<Transaction> kept = Collections.newSetFromMap(new IdentityHashMap<Transaction, Boolean>());
        kept.addAll(getTransactions());
        Set<String> keptConnections = new HashSet<String>();
        for (Transaction t : kept) {
            if (t.getConnectionId() != null) {
                keptConnections.add(t.getConnectionId());
            }
        }
        List<Object> ret = new ArrayList<Object>(recorded.size());
        for (Object entry : recorded) {
            if (entry instanceof WebSocketMessage
                    ? keptConnections.contains(((WebSocketMessage) entry).getConnectionId())
                    : kept.contains(entry)) {
                ret.add(entry);
            }
        }
        return ret;
    }

    public void clear() {
        recorded.clear();
        webSocketRows.clear();
        dataList.clear();
        hostSet.clear();
        this.getDataVector().clear();
        this.fireTableDataChanged();
    }

    /**
     * @return
     */
    public List<Transaction> getTransactions() {
        List<Transaction> ret = new ArrayList<Transaction>(dataList.size());
        int index = 0;
        for (Transaction t : dataList) {
            if (t != NULL_TRANSACTION && !isRowFiltered(index++)) {
                ret.add(t);
            }
        }
        return ret;
    }

    /**
     * @return
     */
    public List<Transaction> getAllTransactions() {
        return dataList.stream().filter(t -> t != NULL_TRANSACTION).collect(Collectors.toCollection(() -> new ArrayList<>(dataList.size())));
    }

    /**
     * @return
     */
    @SuppressWarnings("rawtypes")
    public boolean isRowFiltered(int row) {
        Vector v = (Vector) getDataVector().get(row);
        return (Boolean) v.get(TransactionTableModel.FILTERED_INDEX);
    }

    /**
     * @return
     */
    @SuppressWarnings("rawtypes")
    public boolean isRedirected(int row) {
        Vector v = (Vector) getDataVector().get(row);
        return (Boolean) v.get(TransactionTableModel.REDIRECTED_INDEX);
    }

    /**
     * @return
     */
    @SuppressWarnings("rawtypes")
    public int getStatus(int row) {
        Vector v = (Vector) getDataVector().get(row);
        return (Integer) v.get(TransactionTableModel.STATUS_INDEX);
    }

}
