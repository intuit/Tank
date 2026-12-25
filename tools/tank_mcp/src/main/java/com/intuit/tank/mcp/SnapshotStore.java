/**
 *  Copyright 2015-2026 Intuit Inc.
 *  All rights reserved. This program and the accompanying materials
 *  are made available under the terms of the Eclipse Public License v1.0
 *  which accompanies this distribution, and is available at
 *  http://www.eclipse.org/legal/epl-v10.html
 */
package com.intuit.tank.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicInteger;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps a copy of a script, as GET /v2/scripts/{id}/steps returns it, before every write, so any change the AI makes
 * can be undone with restore_script_snapshot.
 */
public class SnapshotStore {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    private final Path root;
    private final JsonMapper mapper;

    public SnapshotStore(Path root, JsonMapper mapper) {
        this.root = root.toAbsolutePath().normalize();
        this.mapper = mapper;
    }

    public Path root() {
        return root;
    }

    /** @return the file the script was saved to */
    public Path save(int scriptId, JsonNode scriptDocument, String reason) throws IOException {
        Path dir = root.resolve(Integer.toString(scriptId));
        Files.createDirectories(dir);
        String name = LocalDateTime.now().format(STAMP) + "-" + SEQUENCE.incrementAndGet() + "-"
                + reason.replaceAll("[^A-Za-z0-9_-]", "_") + ".json";
        Path file = dir.resolve(name);
        Files.writeString(file, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(scriptDocument));
        return file;
    }

    /** Reads a snapshot this store wrote; any other path is refused */
    public JsonNode load(Path file) throws IOException {
        Path normalized = file.toAbsolutePath().normalize();
        if (!normalized.startsWith(root) || !Files.isRegularFile(normalized)) {
            throw new IllegalArgumentException("Not a snapshot under " + root + ": " + file);
        }
        return mapper.readTree(Files.readString(normalized));
    }
}
