package com.intuit.tank.vmManager.environment;

import com.intuit.tank.vm.api.enumerated.VMProvider;
import com.intuit.tank.vm.api.enumerated.VMRegion;
import com.intuit.tank.vm.settings.TankConfig;
import com.intuit.tank.vm.settings.VmManagerConfig;
import com.intuit.tank.vm.vmManager.VMKillRequest;
import com.intuit.tank.vmManager.environment.amazon.AmazonInstance;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class KillInstanceTest {

    private static MockedConstruction<TankConfig> configuredRegions(Set<VMRegion> regions) {
        VmManagerConfig vmManagerConfig = mock(VmManagerConfig.class);
        when(vmManagerConfig.getRegions()).thenReturn(regions);
        return mockConstruction(TankConfig.class,
                (config, context) -> when(config.getVmManagerConfig()).thenReturn(vmManagerConfig));
    }

    @Test
    public void run_killsInRecordedRegion() {
        VMKillRequest request = new VMKillRequest(VMProvider.Amazon, "i-1");
        List<VMRegion> constructedFor = new ArrayList<>();

        try (MockedConstruction<TankConfig> ignored = configuredRegions(Set.of(VMRegion.US_EAST, VMRegion.US_WEST_2));
             MockedConstruction<AmazonInstance> amazon = mockConstruction(AmazonInstance.class,
                     (mock, context) -> constructedFor.add((VMRegion) context.arguments().get(0)))) {
            new KillInstance(request, Map.of("i-1", VMRegion.US_WEST_2)::get).run();

            assertEquals(List.of(VMRegion.US_WEST_2), constructedFor);
            verify(amazon.constructed().get(0)).killInstances(List.of("i-1"));
        }
    }

    @Test
    public void run_unrecordedRegion_killsInEveryRegion() {
        try (MockedConstruction<TankConfig> ignored = configuredRegions(Set.of(VMRegion.US_EAST, VMRegion.US_WEST_2));
             MockedConstruction<AmazonInstance> amazon = mockConstruction(AmazonInstance.class)) {
            new KillInstance(new VMKillRequest(null, "i-1"), id -> null).run();

            assertEquals(2, amazon.constructed().size());
            amazon.constructed().forEach(instance -> verify(instance).killInstances(List.of("i-1")));
        }
    }

    @Test
    public void run_noInstances_doesNothing() {
        try (MockedConstruction<AmazonInstance> amazon = mockConstruction(AmazonInstance.class)) {
            new KillInstance(new VMKillRequest(VMProvider.Amazon, List.of()), id -> null).run();

            assertTrue(amazon.constructed().isEmpty());
        }
    }

    @Test
    public void run_cloudError_isLoggedNotThrown() {
        try (MockedConstruction<TankConfig> ignored = configuredRegions(Set.of(VMRegion.US_EAST));
             MockedConstruction<AmazonInstance> amazon = mockConstruction(AmazonInstance.class,
                     (mock, context) -> doThrow(new RuntimeException("boom")).when(mock).killInstances(anyList()))) {
            assertDoesNotThrow(() -> new KillInstance(new VMKillRequest(VMProvider.Amazon, "i-1"), id -> null).run());
        }
    }
}
