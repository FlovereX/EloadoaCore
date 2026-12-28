package dev.eloadoa.core.api;

import java.util.*;

/**
 * Read-only, cached Paper service, discover via Bukkit ServicesManager.
 * Empty means not yet loaded, stale, opted out or not connected to Core.
 * Callers must depend on EloadoaCore on Paper; do not shade/duplicate this interface.
 */
public interface EloadoaCoreApi {
    Optional<NetworkProfile> cachedProfile(UUID player);
    /** Stable version of this interface and its profile contract. */
    default int apiVersion(){return 1;}
}
