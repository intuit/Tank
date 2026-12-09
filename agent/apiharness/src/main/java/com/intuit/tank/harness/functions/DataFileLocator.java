package com.intuit.tank.harness.functions;

import java.io.File;
import java.nio.file.Path;

/**
 * Finds a data file by the name a script gives it, and refuses names that point outside the data file storage
 * directory. Without this a script could read any file the agent can, for example with
 * {@code ioFunctions.getFileData('../../etc/passwd')}.
 */
final class DataFileLocator {

    private DataFileLocator() {
    }

    /**
     * @param dataFileDir
     *            the data file storage directory
     * @param fileName
     *            the name the script gave, relative to that directory. A leading separator is ignored, as it always
     *            was, so '/data.csv' means 'data.csv' in the directory.
     * @return the file, or null if the name leads outside the directory
     */
    static File resolve(String dataFileDir, String fileName) {
        if (fileName == null || fileName.indexOf('\0') >= 0) {
            return null;
        }
        Path base = Path.of(dataFileDir).toAbsolutePath().normalize();
        Path target = new File(base.toFile(), fileName).toPath().toAbsolutePath().normalize();
        return target.startsWith(base) ? target.toFile() : null;
    }
}
