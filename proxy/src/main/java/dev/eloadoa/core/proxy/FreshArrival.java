package dev.eloadoa.core.proxy;

import dev.eloadoa.core.protocol.MaintenanceSignal.Status;

/** Live backend readiness must establish maintenance/outage, and cached UUID membership
 * is necessary but not sufficient for a real server connection. */
final class FreshArrival {
    private FreshArrival(){}
    static boolean mayQueue(boolean lastListed,Status status){
        return lastListed&&(status==Status.LOCKED||status==Status.UNREACHABLE);
    }
}
