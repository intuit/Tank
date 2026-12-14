package com.intuit.tank.vm.perfManager;

/**
 * What one agent answered when asked to reload its script.
 *
 * @param instanceId the agent
 * @param ok whether the agent now starts new users on the new script
 * @param message why it does not, when {@code ok} is false; otherwise null
 */
public record AgentReloadResult(String instanceId, boolean ok, String message) {

    public static AgentReloadResult reloaded(String instanceId) {
        return new AgentReloadResult(instanceId, true, null);
    }

    public static AgentReloadResult failed(String instanceId, String message) {
        return new AgentReloadResult(instanceId, false, message);
    }
}
