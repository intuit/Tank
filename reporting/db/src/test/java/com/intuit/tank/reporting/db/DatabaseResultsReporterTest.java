package com.intuit.tank.reporting.db;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import com.intuit.tank.persistence.databases.DataBaseFactory;
import com.intuit.tank.reporting.databases.IDatabase;
import com.intuit.tank.reporting.databases.TankDatabaseType;
import com.intuit.tank.results.TankResult;

/**
 * Timing results are sent from the user threads of an agent, many at once.
 */
public class DatabaseResultsReporterTest {

    @Test
    public void sendTimingResults_Uses_The_Database_Made_At_Construction_For_Every_Send() {
        IDatabase db = database();
        try (MockedStatic<DataBaseFactory> factory = Mockito.mockStatic(DataBaseFactory.class)) {
            factory.when(DataBaseFactory::getDatabase).thenReturn(db);
            DatabaseResultsReporter reporter = new DatabaseResultsReporter();

            for (int i = 0; i < 5; i++) {
                reporter.sendTimingResults("1", "i-1", results(), false);
            }

            // a new database per send builds new AWS clients each time, which failed under load
            factory.verify(DataBaseFactory::getDatabase, times(1));
            verify(db, times(5)).addTimingResults(eq("table"), any(), anyBoolean());
        }
    }

    @Test
    public void sendTimingResults_Given_Database_Failure_Does_Not_Throw() {
        IDatabase db = database();
        doThrow(new IllegalStateException("Unable to load region")).when(db)
                .addTimingResults(anyString(), any(), anyBoolean());
        try (MockedStatic<DataBaseFactory> factory = Mockito.mockStatic(DataBaseFactory.class)) {
            factory.when(DataBaseFactory::getDatabase).thenReturn(db);
            DatabaseResultsReporter reporter = new DatabaseResultsReporter();

            // the caller is a user's request thread, which must not see a reporting failure
            assertDoesNotThrow(() -> reporter.sendTimingResults("1", "i-1", results(), false));
        }
    }

    private static IDatabase database() {
        IDatabase db = mock(IDatabase.class);
        when(db.getDatabaseName(any(TankDatabaseType.class), anyString())).thenReturn("table");
        return db;
    }

    private static List<TankResult> results() {
        List<TankResult> list = new ArrayList<>();
        list.add(new TankResult());
        return list;
    }
}
