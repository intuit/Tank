package com.intuit.tank.vmManager.environment;

import com.intuit.tank.vm.api.enumerated.VMProvider;
import com.intuit.tank.vm.api.enumerated.VMRegion;
import com.intuit.tank.vmManager.environment.amazon.AmazonInstance;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mockConstruction;

public class EnvironmentFactoryTest {

    private static final List<VMRegion> ALL = List.of(VMRegion.US_EAST, VMRegion.US_WEST_2, VMRegion.EUROPE);

    @Test
    public void providerFor_awsRegion_isAmazon() {
        for (VMRegion region : VMRegion.values()) {
            assertEquals(VMProvider.Amazon, EnvironmentFactory.providerFor(region), region.name());
        }
    }

    @Test
    public void forRegion_awsRegion_buildsAmazonInstanceForThatRegion() {
        try (MockedConstruction<AmazonInstance> amazon = mockConstruction(AmazonInstance.class,
                (mock, context) -> assertEquals(VMRegion.US_WEST_2, context.arguments().get(0)))) {
            IEnvironmentInstance environment = EnvironmentFactory.forRegion(VMRegion.US_WEST_2);

            assertSame(amazon.constructed().get(0), environment);
        }
    }

    @Test
    public void groupByRegion_knownRegions_groupedInInputOrder() {
        Map<VMRegion, List<String>> grouped = EnvironmentFactory.groupByRegion(
                List.of("a", "b", "c"),
                Map.of("a", VMRegion.EUROPE, "b", VMRegion.US_EAST, "c", VMRegion.EUROPE)::get,
                ALL);

        assertEquals(List.of(VMRegion.EUROPE, VMRegion.US_EAST), List.copyOf(grouped.keySet()));
        assertEquals(List.of("a", "c"), grouped.get(VMRegion.EUROPE));
        assertEquals(List.of("b"), grouped.get(VMRegion.US_EAST));
    }

    @Test
    public void groupByRegion_unknownRegion_sentToEveryRegion() {
        Map<VMRegion, List<String>> grouped = EnvironmentFactory.groupByRegion(
                List.of("known", "unknown"), Map.of("known", VMRegion.US_WEST_2)::get, ALL);

        assertEquals(List.of("unknown"), grouped.get(VMRegion.US_EAST));
        assertEquals(List.of("known", "unknown"), grouped.get(VMRegion.US_WEST_2));
        assertEquals(List.of("unknown"), grouped.get(VMRegion.EUROPE));
    }

    @Test
    public void groupByRegion_standaloneOrFailedLookup_treatedAsUnknown() {
        Map<VMRegion, List<String>> grouped = EnvironmentFactory.groupByRegion(
                List.of("standalone", "broken"),
                id -> {
                    if ("broken".equals(id)) {
                        throw new IllegalStateException("db down");
                    }
                    return VMRegion.STANDALONE;
                },
                List.of(VMRegion.US_EAST));

        assertEquals(Map.of(VMRegion.US_EAST, List.of("standalone", "broken")), grouped);
    }

    @Test
    public void groupByRegion_noIds_isEmpty() {
        assertTrue(EnvironmentFactory.groupByRegion(List.of(), id -> VMRegion.US_EAST, ALL).isEmpty());
    }
}
