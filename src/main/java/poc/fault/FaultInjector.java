package poc.fault;

import java.util.List;

/**
 * Injects failures into nodes. Every injection first records how to undo it, so that
 * {@link #recover()} can return the deployment to a clean state even after the CLI itself crashed
 * in the middle of a scenario.
 */
public interface FaultInjector {

    /** Abrupt process death (SIGKILL of the container's init). */
    void kill(String node);

    /** Orderly shutdown with the container's stop timeout. */
    void stop(String node);

    void start(String node);

    /** Freezes every process of the node; network peers see a silent, unresponsive host. */
    void pause(String node);

    void unpause(String node);

    /** Removes the node from one network; it stays reachable over its other networks. */
    void disconnect(String node, String network);

    void reconnect(String node, String network);

    /**
     * Drops every packet the node sends to the given peers, on all networks, while all other paths
     * keep working. Implemented with packet filtering inside the node's network namespace.
     */
    void isolate(String node, List<String> peers);

    /** Removes the packet filtering installed by {@link #isolate}. */
    void heal(String node);

    /** Undoes every fault whose undo has not yet been applied; returns a description of each action. */
    List<String> recover();
}
