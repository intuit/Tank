package com.intuit.tank.harness.functions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DataFileLocatorTest {

    @TempDir
    Path dir;

    @Test
    void namesInsideTheDirectoryResolve() {
        File f = DataFileLocator.resolve(dir.toString(), "data.csv");
        assertEquals(dir.resolve("data.csv").toFile(), f);
        assertEquals(dir.resolve("sub/data.csv").toFile(), DataFileLocator.resolve(dir.toString(), "sub/data.csv"));
        assertEquals(dir.resolve("a/c.csv").toFile(), DataFileLocator.resolve(dir.toString(), "a/b/../c.csv"));
    }

    @Test
    void aLeadingSeparatorStillMeansInsideTheDirectory() {
        assertEquals(dir.resolve("data.csv").toFile(), DataFileLocator.resolve(dir.toString(), "/data.csv"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"../secret.txt", "a/../../secret.txt", "../../../../etc/passwd", "sub/../../x", "..",
            "a\0b"})
    void namesThatLeaveTheDirectoryAreRefused(String name) {
        assertNull(DataFileLocator.resolve(dir.toString(), name));
    }

    @Test
    void aNullNameIsRefused() {
        assertNull(DataFileLocator.resolve(dir.toString(), null));
    }

    @Test
    void aSiblingDirectoryWithTheSamePrefixIsNotInside() throws Exception {
        Path sibling = Files.createDirectory(dir.resolveSibling(dir.getFileName() + "-other"));
        try {
            assertNull(DataFileLocator.resolve(dir.toString(), "../" + sibling.getFileName() + "/x.csv"));
        } finally {
            Files.deleteIfExists(sibling);
        }
    }

    @Test
    void theDirectoryItselfResolves() {
        assertNotNull(DataFileLocator.resolve(dir.toString(), "."));
    }
}
